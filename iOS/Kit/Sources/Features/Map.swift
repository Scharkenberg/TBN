import MapKit
import SwiftUI

private extension Place {
    var coordinate: CLLocationCoordinate2D { CLLocationCoordinate2D(latitude: lat, longitude: lng) }
    init(_ c: CLLocationCoordinate2D) { self.init(lat: c.latitude, lng: c.longitude) }
}

/// A member on the map.
private final class Pin: NSObject, MKAnnotation {
    var user: MapUser
    @objc dynamic var coordinate: CLLocationCoordinate2D

    init(_ user: MapUser) { (self.user, coordinate) = (user, user.place.coordinate) }
}

/// What the markers go by, besides the member.
private struct Look: Equatable {
    var palette = Palette.lightColorful
    var discreet = false
    /// Never folded into a cluster: favorites, when the setting is on.
    var first: Set<String> = []
}

/// The members of the area in view, asked for as it moves, and the map itself, which draws them.
@MainActor @Observable
private final class MapModel: NSObject, MKMapViewDelegate {
    /// The site cuts an answer at about 570 an area: one this large is taken as cut.
    private static let cut = 540
    /// At most this many markers held; the farthest from the newest area go first.
    private static let held = 4000

    private(set) var error: String?
    /// The own place is known, or known to be missing.
    private(set) var centered = false
    private(set) var center: Place?
    /// Members on one spot, which no zoom takes apart.
    var crowd: [MapUser]?

    @ObservationIgnored let view = MKMapView()
    @ObservationIgnored var open: (MapUser) -> Void = { _ in }
    private let app: AppModel
    @ObservationIgnored private var pins: [String: Pin] = [:]
    @ObservationIgnored private var look = Look()
    @ObservationIgnored private var filter = MemberFilter()
    /// What was last asked for, how close, and when; 0 after a failure, so that the next move asks again.
    @ObservationIgnored private var asked: (area: MapArea, zoom: Int)?
    @ObservationIgnored private var askedAt = 0
    @ObservationIgnored private var wasCut = false
    /// The filter changed and its first answer is still to come: what is shown belongs to the old one.
    @ObservationIgnored private var stale = false
    @ObservationIgnored private var loading: Task<Void, Never>?
    @ObservationIgnored private var moves = 0
    @ObservationIgnored private var aimed = false

    init(_ app: AppModel) {
        self.app = app
        super.init()
        filter = app.prefs.memberFilter
        moves = app.moves
        view.delegate = self
        view.showsCompass = true
        view.pointOfInterestFilter = .excludingAll
        view.cameraZoomRange = MKMapView.CameraZoomRange(maxCenterCoordinateDistance: 4_000_000)
        view.register(MemberMarker.self, forAnnotationViewWithReuseIdentifier: "member")
        view.register(ClusterMarker.self, forAnnotationViewWithReuseIdentifier: MKMapViewDefaultClusterAnnotationViewReuseIdentifier)
        // The whole country, until the own place is known.
        view.setRegion(MKCoordinateRegion(center: CLLocationCoordinate2D(latitude: 46.6, longitude: 2.4), latitudinalMeters: 1_100_000, longitudinalMeters: 1_100_000), animated: false)
    }

    // MARK: Where it looks

    private var own: Place? { pins[app.uid]?.user.place ?? center }

    /// `meters` across; nil: as close as now.
    func fly(to place: Place, meters: Double? = nil) {
        let animated = app.prefs.effects && !UIAccessibility.isReduceMotionEnabled
        if let meters { view.setRegion(MKCoordinateRegion(center: place.coordinate, latitudinalMeters: meters, longitudinalMeters: meters), animated: animated) }
        else { view.setCenter(place.coordinate, animated: animated) }
    }

    func home() { if let own { fly(to: own, meters: 12_000) } }

    /// At once to the known place, then to the fresh fix if it moved.
    func findMe() async -> String? {
        let was = own
        if let was { fly(to: was, meters: 4000) }
        let found = await app.locator.locate("map")
        if let note = found.note { return note }
        return nil
    }

    /// To a member's place.
    func show(_ place: Place) {
        aimed = true
        fly(to: place, meters: 2000)
    }

    private func readCenter() async {
        await attempt({ error = $0 }) {
            center = try await app.site.map.center()
            error = nil
            if !centered {
                centered = true
                // Not when a member's place was asked for meanwhile.
                if let center, !aimed { fly(to: center, meters: 12_000) }
            }
        }
    }

    /// The own position changed: followed only where the own marker was in view, and only to a new place (none when the site did not answer).
    func recenter() async {
        moves = app.moves
        let (was, before) = (own, center)
        let inView = was.map { view.visibleMapRect.contains(MKMapPoint($0.coordinate)) } ?? true
        askedAt = 0
        await readCenter()
        if inView, let center, center != before { fly(to: center) } else { load(again: true) }
    }

    // MARK: Who is there

    /// While shown: the area again each minute, and at once on return when older. A first load that failed is tried again with it.
    func run() async {
        if !centered { await readCenter() }
        if app.moves != moves { await recenter() }
        if now - askedAt > 60_000 { load(again: true) }
        while (try? await Task.sleep(for: .milliseconds(pace(60_000)))) != nil {
            if !centered { await readCenter() }
            load(again: true)
        }
    }

    func use(_ filter: MemberFilter) {
        if filter == self.filter { return }
        self.filter = filter
        load(force: true)
    }

    func plain() { load(force: true) }

    /// Asks for 1.5 times what is in view. A move inside that asks for nothing; closer only where the last answer was cut.
    func load(force: Bool = false, again: Bool = false) {
        if view.bounds.width == 0 { return }
        let r = view.region
        let (s, w) = (r.center.latitude - r.span.latitudeDelta / 2, r.center.longitude - r.span.longitudeDelta / 2)
        let (n, e) = (s + r.span.latitudeDelta, w + r.span.longitudeDelta)
        let zoom = Int(log2(360 * view.bounds.width / 256 / r.span.longitudeDelta))
        if !force, !again, askedAt > 0, let (a, before) = asked, s >= a.south, w >= a.west, n <= a.north, e <= a.east, zoom <= before || !wasCut { return }
        let (dLat, dLng) = (r.span.latitudeDelta / 4, r.span.longitudeDelta / 4)
        let area = MapArea(south: s - dLat, west: w - dLng, north: n + dLat, east: e + dLng)
        (asked, askedAt) = ((area, zoom), now)
        if force { stale = true }
        loading?.cancel()
        let filter = filter
        loading = Task {
            await attempt({
                askedAt = 0
                error = $0
            }) {
                var fresh = try await app.site.map.users(area, filter)
                try Task.checkCancellation()
                wasCut = fresh.count >= Self.cut
                if filter.mode == .favorites {
                    let keep = try await app.site.map.favorites(of: filter.favoritesOf)
                    try Task.checkCancellation()
                    fresh = fresh.filter { keep.contains($0.uid) || $0.status == .own }
                }
                error = nil
                merge(fresh, area)
            }
        }
    }

    /// The answer for `area` takes the place of what was there; markers elsewhere stay.
    private func merge(_ fresh: [MapUser], _ area: MapArea) {
        let ids = Set(fresh.map(\.uid))
        let blocked = app.blocked
        func inside(_ p: Place) -> Bool { p.lat >= area.south && p.lat <= area.north && p.lng >= area.west && p.lng <= area.east }
        var gone = pins.values.filter { !ids.contains($0.user.uid) && (stale || inside($0.user.place)) || blocked.contains($0.user.uid) }
        stale = false
        let over = pins.count - gone.count + fresh.count - Self.held
        if over > 0 {
            let middle = Place(lat: (area.south + area.north) / 2, lng: (area.west + area.east) / 2)
            gone += pins.values.filter { !ids.contains($0.user.uid) && !inside($0.user.place) }.sorted { $0.user.place.km(to: middle) > $1.user.place.km(to: middle) }.prefix(over)
        }
        for pin in gone { pins[pin.user.uid] = nil }
        view.removeAnnotations(gone)
        var new: [Pin] = []
        for user in fresh where !blocked.contains(user.uid) {
            if let pin = pins[user.uid] {
                let before = pin.user
                pin.user = user
                if before.place != user.place { pin.coordinate = user.place.coordinate }
                if before.status != user.status || Pictures.path(before.avatar) != Pictures.path(user.avatar) { (view.view(for: pin) as? MemberMarker)?.show(pin, look, app.pictures) }
            } else {
                let pin = Pin(user)
                pins[user.uid] = pin
                new.append(pin)
            }
        }
        view.addAnnotations(new)
    }

    func use(_ look: Look) {
        if look == self.look { return }
        let regroup = look.first != self.look.first
        self.look = look
        if regroup {
            // Which cluster a marker belongs to is settled as it is added.
            let all = Array(pins.values)
            view.removeAnnotations(all)
            view.addAnnotations(all)
        } else {
            for a in view.annotations {
                if let pin = a as? Pin { (view.view(for: pin) as? MemberMarker)?.show(pin, look, app.pictures) } else if let c = a as? MKClusterAnnotation { (view.view(for: c) as? ClusterMarker)?.show(c, look) }
            }
        }
    }

    // MARK: The map's own calls

    func mapView(_ map: MKMapView, viewFor annotation: any MKAnnotation) -> MKAnnotationView? {
        if let pin = annotation as? Pin {
            let marker = map.dequeueReusableAnnotationView(withIdentifier: "member", for: pin) as! MemberMarker
            marker.show(pin, look, app.pictures)
            return marker
        }
        guard let cluster = annotation as? MKClusterAnnotation else { return nil }
        let marker = map.dequeueReusableAnnotationView(withIdentifier: MKMapViewDefaultClusterAnnotationViewReuseIdentifier, for: cluster) as! ClusterMarker
        marker.show(cluster, look)
        return marker
    }

    func mapView(_ map: MKMapView, regionDidChangeAnimated animated: Bool) { load() }

    func mapView(_ map: MKMapView, didSelect annotation: any MKAnnotation) {
        map.deselectAnnotation(annotation, animated: false)
        if let pin = annotation as? Pin { return open(pin.user) }
        guard let cluster = annotation as? MKClusterAnnotation else { return }
        let members = cluster.memberAnnotations.compactMap { $0 as? Pin }
        let first = members[0].user.place
        if members.allSatisfy({ $0.user.place.km(to: first) < 0.03 }) { crowd = members.map(\.user) } else { map.showAnnotations(members, animated: app.prefs.effects) }
    }
}

/// A member's picture in a ring of their status; in discreet mode, and until it is in, a dot. Drawn as on Android: the sizes are MapMarkers.kt's.
private final class MemberMarker: MKAnnotationView {
    private let picture = UIImageView()
    private var loading: Task<Void, Never>?

    override init(annotation: (any MKAnnotation)?, reuseIdentifier: String?) {
        super.init(annotation: annotation, reuseIdentifier: reuseIdentifier)
        collisionMode = .circle
        picture.clipsToBounds = true
        picture.contentMode = .scaleAspectFill
        addSubview(picture)
        isAccessibilityElement = true
    }

    @available(*, unavailable) required init?(coder: NSCoder) { fatalError() }

    override func prepareForReuse() {
        super.prepareForReuse()
        loading?.cancel()
        picture.image = nil
    }

    /// Who keeps the space where markers meet: the user, those in front, then by status.
    func show(_ pin: Pin, _ look: Look, _ pictures: Pictures) {
        let (user, p) = (pin.user, look.palette)
        let own = user.status == .own
        let first = own || look.first.contains(user.uid)
        clusteringIdentifier = first ? nil : "members"
        displayPriority = .required
        zPriority = own ? .max : first || user.status == .boosted ? .init(rawValue: 900) : user.status == .online ? .init(rawValue: 800) : .defaultUnselected
        let ring = switch user.status {
        case .online: p.online
        case .today: p.recent
        case .own, .boosted: p.accent
        case .offline: p.offline
        }
        backgroundColor = UIColor(ring)
        layer.borderColor = UIColor(p.background).cgColor
        accessibilityLabel = own ? "You" : "Member, \(user.status == .online ? "online" : user.status == .today ? "active today" : "offline")"
        loading?.cancel()
        let face = !look.discreet && !user.avatar.isEmpty
        let held = face ? pictures.held(user.avatar, hazy: false)?.image : nil
        set(held)
        guard face, held == nil else { return }
        loading = Task { [weak self] in
            guard let image = try? await pictures.load(user.avatar, pixels: 96, hazy: false).image, !Task.isCancelled else { return }
            self?.set(image)
        }
    }

    private func set(_ image: UIImage?) {
        let side: CGFloat = image == nil ? 12 : 32
        bounds = CGRect(x: 0, y: 0, width: side, height: side)
        layer.cornerRadius = side / 2
        layer.borderWidth = image == nil ? 1.5 : 0
        picture.image = image
        picture.frame = bounds.insetBy(dx: 2.5, dy: 2.5)
        picture.layer.cornerRadius = picture.frame.width / 2
    }
}

private final class ClusterMarker: MKAnnotationView {
    private let count = UILabel()

    override init(annotation: (any MKAnnotation)?, reuseIdentifier: String?) {
        super.init(annotation: annotation, reuseIdentifier: reuseIdentifier)
        collisionMode = .circle
        displayPriority = .required
        count.textAlignment = .center
        count.font = .systemFont(ofSize: 13, weight: .bold)
        addSubview(count)
        isAccessibilityElement = true
    }

    @available(*, unavailable) required init?(coder: NSCoder) { fatalError() }

    func show(_ cluster: MKClusterAnnotation, _ look: Look) {
        let n = cluster.memberAnnotations.count
        let side: CGFloat = n < 20 ? 28 : n < 100 ? 34 : n < 500 ? 40 : 46
        bounds = CGRect(x: 0, y: 0, width: side, height: side)
        (layer.cornerRadius, layer.borderWidth) = (side / 2, 2)
        layer.borderColor = UIColor(look.palette.background).cgColor
        backgroundColor = UIColor(look.palette.accent)
        count.frame = bounds
        count.textColor = UIColor(look.palette.onAccent)
        count.text = countLabel(n)
        accessibilityLabel = "\(n) members"
    }
}

private struct MapSurface: UIViewRepresentable {
    let model: MapModel
    let look: Look
    let onHold: (Place) -> Void

    @MainActor final class Coordinator: NSObject {
        var onHold: (Place) -> Void = { _ in }

        @objc func held(_ press: UILongPressGestureRecognizer) {
            guard press.state == .began, let map = press.view as? MKMapView else { return }
            onHold(Place(map.convert(press.location(in: map), toCoordinateFrom: map)))
        }
    }

    func makeCoordinator() -> Coordinator { Coordinator() }

    func makeUIView(context: Context) -> MKMapView {
        model.view.addGestureRecognizer(UILongPressGestureRecognizer(target: context.coordinator, action: #selector(Coordinator.held)))
        return model.view
    }

    func updateUIView(_ view: MKMapView, context: Context) {
        context.coordinator.onHold = onHold
        model.use(look)
    }
}

struct MapTab: View {
    @Environment(AppModel.self) private var app
    @State private var model: MapModel?

    var body: some View {
        ZStack { if let model { MemberMapView(model: model) } }.onAppear { if model == nil { model = MapModel(app) } }
    }
}

private struct MemberMapView: View {
    let model: MapModel
    @Environment(AppModel.self) private var app
    @Environment(Nav.self) private var nav
    @Environment(Notices.self) private var notices
    @Environment(\.palette) private var p
    @State private var favorites: Set<String> = []
    @State private var filters = false
    @State private var locating = false
    @State private var placing: Place?
    @State private var keyword = ""

    var body: some View {
        @Bindable var prefs = app.prefs
        @Bindable var model = model
        let first = prefs.mapFavoritesFirst ? app.favorites.reduce(into: favorites) { all, change in if change.value { all.insert(change.key) } else { all.remove(change.key) } } : []
        MapSurface(model: model, look: Look(palette: p, discreet: prefs.discreet, first: first)) { if !app.locator.device { placing = $0 } }
            .ignoresSafeArea()
            .bar(.top, clear: true) {
                VStack(spacing: Space.md) {
                    PillBar { Pills(options: MemberMode.allCases, selection: $prefs.memberFilter.mode, label: \.rawValue) }
                    if let hint = model.error ?? (model.centered && model.center == nil ? app.locator.device ? "No location yet" : "Long press the map to set your location" : nil) {
                        Text(hint).font(.footnote).foregroundStyle(model.error == nil ? p.text : p.error).padding(.horizontal, Space.lg).padding(.vertical, Space.sm).glass(interactive: false)
                    }
                }
            }
            .overlay(alignment: .bottomTrailing) {
                Button(locating ? "Locating" : "My location", systemImage: locating ? "location.magnifyingglass" : "location.fill", action: findMe)
                    .labelStyle(.iconOnly).font(.title3).glassButton().buttonBorderShape(.circle).controlSize(.large).symbolEffect(.pulse, isActive: locating).padding(Space.xl)
            }
            .navigationTitle("Map")
            .navigationBarTitleDisplayMode(.inline)
            // The map itself knows no names: a search is the members'.
            .searchable(text: $keyword, prompt: "Search")
            .onSubmit(of: .search) {
                nav.search(keyword.trimmed, prefs)
                keyword = ""
            }
            .toolbar {
                Button("Filters", systemImage: "line.3.horizontal.decrease") { filters = true }.tint(prefs.memberFilter.narrowed ? nil : .primary)
                Button("Visits", systemImage: "eye") { nav.open(.visits) }.tint(.primary).badge(app.visits)
            }
            .sheet(isPresented: $filters) { MemberFilters(filter: prefs.memberFilter) { prefs.memberFilter = $0 } }
            .sheet(isPresented: Binding { model.crowd != nil } set: { if !$0 { model.crowd = nil } }) {
                TileSheet(title: "\(model.crowd?.count ?? 0) members here", items: model.crowd, id: \.uid, empty: "No members") { user in
                    Button {
                        model.crowd = nil
                        show(user)
                    } label: { Picture(url: user.avatar).background(p.surface3) }
                        .buttonStyle(.plain).accessibilityLabel("Member")
                } action: { EmptyView() }
            }
            .alert("Set your location here?", item: $placing) { at in
                Button("Set") {
                    Task {
                        await attempt(notices.fail) {
                            app.locator.city = try await app.site.setFixedPosition(at)
                            notices.say(app.locator.city.nonEmpty ?? "Location set")
                        }
                    }
                }
                Button("Cancel", role: .cancel) {}
            }
            .onAppear {
                model.open = show
                model.use(prefs.memberFilter)
            }
            .task(id: app.front) { if app.front { await model.run() } }
            .task(id: prefs.mapFavoritesFirst) { if prefs.mapFavoritesFirst { await attempt { favorites = try await app.site.map.favorites() } } }
            .onChange(of: prefs.memberFilter) { model.use(prefs.memberFilter) }
            .onChange(of: app.moves) { Task { await model.recenter() } }
            .onChange(of: app.blocked) { model.load(again: true) }
            .onChange(of: app.online) { if app.online { model.load(again: true) } }
            .onChange(of: prefs.discreet) { if !prefs.discreet { model.plain() } }
            .onChange(of: nav.again[.map]) { model.home() }
            .onChange(of: nav.mapTarget, initial: true) {
                guard let target = nav.mapTarget else { return }
                nav.mapTarget = nil
                model.show(target)
            }
    }

    private func show(_ user: MapUser) { nav.card = OpenCard(uid: user.uid, member: nil) }

    private func findMe() {
        if locating { return }
        locating = true
        Task {
            if let note = await model.findMe() { notices.fail(note) }
            locating = false
        }
    }
}
