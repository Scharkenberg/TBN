import SwiftUI

@MainActor @Observable
final class MembersModel {
    /// Distances in km by uid; empty until known.
    private(set) var distances: [String: Double] = [:]
    @ObservationIgnored private(set) var pager: Pager<Member>!

    private let app: AppModel
    private var members: SiteMembers { app.site.members }
    /// Set by a pull: the positions are fetched again with the list.
    @ObservationIgnored private var freshPositions = false
    /// `distances` are from the place the user left.
    @ObservationIgnored private var displaced = false
    /// The members on screen.
    @ObservationIgnored var visible: Set<String> = []
    /// When the status of those shown was last read.
    @ObservationIgnored private var presenceAt = 0
    /// The search and the own place the list is for.
    @ObservationIgnored private var shown: (filter: MemberFilter, moves: Int)?
    @ObservationIgnored private var near: Task<[String: Double], any Error>?
    @ObservationIgnored private var rest: Task<Void, Never>?

    init(_ app: AppModel) {
        self.app = app
        // Online means online now; Active adds members active earlier today. Cards decide, as the site's lists can lag.
        pager = Pager(batch: 40, ids: { [unowned self] in try await ranked() }, cards: { [unowned self] uids in
            let mode = app.prefs.memberFilter.mode
            return try await members.cards(uids).filter { mode == .online ? $0.presence == .online : mode != .active || $0.presence != .offline }
        }, beforeMore: { [unowned self] in await rest?.value })
    }

    /// Nearest first, then the members without a position in the site's order, group by group: the own card and the boosted lead. New keeps its order.
    private func ranked() async throws -> [String] {
        let filter = app.prefs.memberFilter
        presenceAt = now
        rest?.cancel()
        let groups = try await members.search(filter)
        let all = groups.flatMap { $0 }
        let refresh = freshPositions
        freshPositions = false
        var far = displaced ? [:] : distances
        // The near rings first, waited for at most 1.5 s but never cut short: the rest of the map goes on from them, and re-sorts only the pages
        // not loaded yet. After a pull or a move they are waited for in full: the first page would stay in the old place's order.
        let map = app.site.map
        let near = Task { try await map.distances(refresh: refresh, wanted: all, quick: true) }
        self.near = near
        let learned: [String: Double]?
        if refresh || displaced { learned = try? await near.value } else { learned = await answer(of: near, within: .milliseconds(1500)) }
        if let learned {
            far = learned
            displaced = false
        }
        distances = far
        if filter.mode == .new { return all }
        let group = Dictionary(groups.enumerated().flatMap { i, g in g.map { ($0, i) } }) { a, _ in a }
        func order(_ ids: [String], _ far: [String: Double]) -> [String] {
            ids.enumerated().map { ($1, group[$1] ?? 0, far[$1] ?? .infinity, $0) }.sorted { ($0.1, $0.2, $0.3) < ($1.1, $1.2, $1.3) }.map(\.0)
        }
        rest = Task {
            guard let full = try? await map.distances(wanted: all), !Task.isCancelled else { return }
            distances = full
            if app.prefs.memberFilter == filter { pager.reorderPending { order($0, full) } }
        }
        return order(all, far)
    }

    /// Runs while the list is in sight: a new search when the filter or the own place changed since, then the status of those shown every 2 min.
    func run() async {
        let state = (app.prefs.memberFilter, app.site.moves.value)
        if shown.map({ $0 != state }) ?? true {
            if let shown, shown.moves != state.1 {
                displaced = true
                near?.cancel()
            }
            let same = shown?.filter == state.0
            shown = state
            // A new search's last first page shows at once; the fresh one takes its place. After a mere move the shown list stands until then.
            if !same || pager.items == nil {
                let kept = await members.cached(state.0)
                if !kept.isEmpty { pager.items = kept }
            }
            await pager.refresh()
        }
        // Out of sight the far rings wait for the next search.
        defer { rest?.cancel() }
        while !Task.isCancelled {
            try? await Task.sleep(for: .milliseconds(max(presenceAt + pace(120_000) - now, 1000)))
            if !Task.isCancelled { await refreshPresence() }
        }
    }

    /// A fresh position sent, then the list and the positions fetched again.
    func pull(_ say: @escaping @MainActor (String) -> Void) async {
        freshPositions = true
        await pager.refresh { [app] in await app.locator.locateForPull(say) }
        // It searched from there already.
        shown?.moves = app.site.moves.value
    }

    /// Presence and last seen of the 40 members around the first one on screen, merged in place: nothing moves.
    private func refreshPresence() async {
        presenceAt = now
        guard !pager.loading, let items = pager.items, !items.isEmpty else { return }
        let from = max((items.firstIndex { visible.contains($0.uid) } ?? 0) - 8, 0)
        guard let fresh = try? await members.cards(items[from...].prefix(40).map(\.uid), keep: false) else { return }
        let byUid = Dictionary(fresh.map { ($0.uid, $0) }) { a, _ in a }
        pager.items = pager.items?.map { byUid[$0.uid] ?? $0 }
    }
}

struct MembersView: View {
    @Environment(AppModel.self) private var app

    var body: some View { MembersList(model: MembersModel(app)) }
}

private struct MembersList: View {
    @State private var model: MembersModel
    @Environment(AppModel.self) private var app
    @Environment(Nav.self) private var nav
    @Environment(Notices.self) private var notices
    @Environment(\.horizontalSizeClass) private var width
    @ScaledMetric(relativeTo: .subheadline) private var textScale: CGFloat = 1
    @Environment(\.palette) private var p
    @State private var position = ScrollPosition(edge: .top)
    @State private var filters = false
    @State private var keyword = ""

    init(model: MembersModel) { self.model = model }

    private struct Search: Equatable {
        let filter: MemberFilter
        let moves: Int
        let front: Bool
    }

    /// A narrow window has one column, which cannot be wider than it.
    private var listWidth: CGFloat { width == .regular ? tileWidth(320, text: textScale) : 320 }

    var body: some View {
        @Bindable var prefs = app.prefs
        Paged(pager: model.pager, empty: prefs.memberFilter.mode == .favorites ? "No favorites" : "No members", symbol: prefs.memberFilter.mode == .favorites ? "heart" : "person.fill.questionmark") { items in
            ScrollView {
                LazyVGrid(columns: [GridItem(.adaptive(minimum: prefs.membersAsList ? listWidth : tileWidth(width == .regular ? 160 : 116, text: textScale)), spacing: prefs.membersAsList ? 0 : Space.xs)], spacing: prefs.membersAsList ? 0 : Space.xs) {
                    ForEach(items.filter { !app.blocked.contains($0.uid) }) { m in
                        CardLink(uid: m.uid, member: m) {
                            let far = model.distances[m.uid].map(distanceLabel)
                            if prefs.membersAsList { MemberRow(member: m, distance: far) } else { MemberTile(member: m, distance: far) }
                        }
                        .contextMenu { MemberMenu(member: m) }
                        .swipeActions(edge: .leading) { if prefs.membersAsList, m.uid != app.uid { FavoriteButton(member: m).tint(p.accent) } }
                        .swipeActions { if prefs.membersAsList, m.uid != app.uid { Button("Message", systemImage: "bubble.left") { nav.open(.chat(m.uid)) }.tint(p.accent) } }
                        .onAppear {
                            model.visible.insert(m.uid)
                            model.pager.shown(m)
                        }
                        .onDisappear { model.visible.remove(m.uid) }
                    }
                }
                .padding(.horizontal, prefs.membersAsList ? 0 : Space.xs)
            }
            .swipeable()
            // By its edge only: as scroll targets the tiles would pull the grid sideways, over its margin.
            .scrollPosition($position)
            .refreshable { await model.pull(notices.fail) }
        }
        .page()
        .bar(.top) {
            PillBar {
                Pills(options: MemberMode.allCases, selection: $prefs.memberFilter.mode, label: \.rawValue)
                if prefs.memberFilter.mode == .favorites {
                    Divider().frame(height: 20)
                    Pills(options: [false, true], selection: $prefs.memberFilter.favoritesOf) { $0 ? "Favorited me" : "My favorites" }
                }
            }
        }
        .navigationTitle("Members")
        .shrinkingTitle()
        .navigationBarTitleDisplayMode(.inline)
        .searchable(text: $keyword, prompt: "Search")
        .onSubmit(of: .search) { prefs.memberFilter.keyword = keyword.trimmed }
        .onChange(of: keyword) { if keyword.isEmpty { prefs.memberFilter.keyword = "" } }
        // Also set elsewhere: a hashtag.
        .onChange(of: prefs.memberFilter.keyword, initial: true) { keyword = prefs.memberFilter.keyword }
        .toolbar {
            Button("Filters", systemImage: "line.3.horizontal.decrease") { filters = true }.tint(prefs.memberFilter.narrowed ? nil : .primary)
            Button("Visits", systemImage: "eye") { nav.open(.visits) }.tint(.primary).badge(app.visits)
        }
        .sheet(isPresented: $filters) { MemberFilters(filter: prefs.memberFilter, layout: true) { prefs.memberFilter = $0 } }
        .task(id: Search(filter: prefs.memberFilter, moves: app.moves, front: app.front)) { if app.front { await model.run() } }
        .onChange(of: model.pager.resets) { position.scrollTo(edge: .top) }
        .onChange(of: nav.again[.members]) { withAnimation { position.scrollTo(edge: .top) } }
        // Only the site's own pictures were hidden: the plain ones come with new links.
        .onChange(of: prefs.discreet) { if !prefs.discreet { Task { await model.pager.refresh() } } }
    }
}

extension Member {
    /// One spoken line for a tile or a row.
    @MainActor func spoken(_ favorite: Bool, _ distance: String?) -> String {
        [name, age, rank == .none ? "" : rank.label, city, distance ?? "", availableNow ? "available now" : "", presence.label, favorite ? "favorite" : ""].filter { !$0.isEmpty }.joined(separator: ", ")
    }
}

/// Whose card is open. Its own view: opening one leaves the tiles and rows as they are.
private struct CardMark<S: InsettableShape>: View {
    let uid: String
    let shape: S
    @Environment(Nav.self) private var nav
    @Environment(\.palette) private var p

    var body: some View { Color.clear.chosen(nav.card?.uid == uid, p, in: shape).allowsHitTesting(false) }
}

private struct MemberTile: View {
    let member: Member
    let distance: String?
    @Environment(AppModel.self) private var app
    @Environment(\.palette) private var p

    var body: some View {
        Picture(url: member.avatar)
            .aspectRatio(1, contentMode: .fit)
            .background(p.surface3)
            .overlay(alignment: .bottom) { LinearGradient(colors: [.clear, .black.opacity(0.75)], startPoint: .top, endPoint: .bottom).frame(height: 56) }
            .overlay(alignment: .bottomLeading) {
                HStack(spacing: Space.xs) {
                    // A white rim makes the dot a badge on any photo.
                    if member.presence != .offline { Circle().fill(member.presence.color(p)).frame(width: 8, height: 8).padding(1.5).background(p.onMedia, in: .circle) }
                    Text(member.name).font(.subheadline.weight(.medium)).lineLimit(1)
                    Text(member.age).font(.footnote).opacity(0.75).fixedSize()
                    // A tile has room for one of them.
                    let unread = app.chats.unreadFrom[member.uid] ?? 0
                    if unread > 0 { UnreadMark(n: unread, onMedia: true).fixedSize() } else { NowNew(member: member).fixedSize() }
                }
                .foregroundStyle(p.onMedia)
                .padding(.horizontal, Space.sm).padding(.vertical, 5)
            }
            .overlay(alignment: .top) {
                HStack(alignment: .top, spacing: 3) {
                    if let distance { Tag(distance, .media).minimumScaleFactor(0.8) }
                    Spacer(minLength: 0)
                    Marks(member: member).fixedSize()
                }
                .padding(Space.xs)
            }
            .overlay { CardMark(uid: member.uid, shape: .rect(cornerRadius: Radius.md)) }
            .clipShape(.rect(cornerRadius: Radius.md))
            .accessibilityElement()
            .accessibilityLabel(member.spoken(app.isFavorite(member), distance))
    }
}

private struct MemberRow: View {
    let member: Member
    let distance: String?
    @Environment(AppModel.self) private var app
    @Environment(\.palette) private var p

    var body: some View {
        VStack(spacing: 0) {
            HStack(spacing: Space.lg) {
                Avatar(url: member.avatar, presence: member.presence)
                VStack(alignment: .leading, spacing: 2) {
                    HStack(spacing: Space.xs) {
                        NameAge(name: member.name, age: member.age)
                        NowNew(member: member)
                        Marks(member: member)
                        Spacer(minLength: Space.xs)
                        Text(seenLabel(member, inChat: app.chats.seen[member.uid], short: true)).font(.footnote).foregroundStyle(member.presence == .online ? p.online : p.textSecondary).lineLimit(1)
                    }
                    HStack(spacing: Space.sm) {
                        Text([distance ?? "", member.city, member.pumping, member.mobility].filter { !$0.isEmpty }.joined(separator: " · ")).font(.subheadline).foregroundStyle(p.textSecondary).lineLimit(1)
                        Spacer(minLength: 0)
                        UnreadMark(n: app.chats.unreadFrom[member.uid] ?? 0)
                    }
                }
            }
            .padding(.horizontal, Space.xl).padding(.vertical, Space.md)
            Divider().padding(.leading, Space.xl + AvatarSize.lg + Space.lg)
        }
        .overlay { CardMark(uid: member.uid, shape: .rect) }
        .contentShape(.rect)
        .accessibilityElement()
        .accessibilityLabel(member.spoken(app.isFavorite(member), distance))
    }
}

private let roles = [Choice(id: "pump", label: "Blower"), Choice(id: "pumped", label: "Blowee"), Choice(id: "both", label: "Blower / Blowee")]
private let mobilities = [Choice(id: "move", label: "Visits"), Choice(id: "recieve", label: "Hosts")]

/// The members' and the map's filters; `layout` adds the grid or list switch, which only the members have.
struct MemberFilters: View {
    @State private var filter: MemberFilter
    let layout: Bool
    let apply: (MemberFilter) -> Void
    @Environment(AppModel.self) private var app
    @Environment(\.dismiss) private var dismiss
    @Environment(\.palette) private var p

    init(filter: MemberFilter, layout: Bool = false, apply: @escaping (MemberFilter) -> Void) {
        self.filter = filter
        self.layout = layout
        self.apply = apply
    }

    var body: some View {
        @Bindable var prefs = app.prefs
        NavigationStack {
            Form {
                Group {
                    Section {
                        TextField("City", text: $filter.city).textContentType(.addressCity)
                        TextField("Username", text: $filter.username).textInputAutocapitalization(.never).autocorrectionDisabled()
                    }
                    Section("Age") {
                        Picker("From", selection: $filter.minAge) { ForEach(18...filter.maxAge, id: \.self) { Text("\($0)") } }
                        Picker("To", selection: $filter.maxAge) { ForEach(filter.minAge...99, id: \.self) { Text($0 == 99 ? "99+" : "\($0)") } }
                    }
                    several("Looking for", roles, $filter.pumping)
                    several("Mobility", mobilities, $filter.mobility)
                    if layout { Section("Layout") { Toggle("Show as list", isOn: $prefs.membersAsList) } }
                }
                .listRowBackground(p.surface1)
            }
            .page()
            .navigationTitle("Filters")
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .cancellationAction) { Button("Reset") { filter = MemberFilter(keyword: filter.keyword, mode: filter.mode, favoritesOf: filter.favoritesOf) } }
                ToolbarItem(placement: .confirmationAction) {
                    Button("Apply", systemImage: "checkmark") {
                        filter.city = filter.city.trimmed
                        filter.username = filter.username.trimmed
                        apply(filter)
                        dismiss()
                    }
                }
            }
        }
        .presentationDetents([.medium, .large])
    }

    /// None chosen means all: every row checked. The last one unchecked returns to all.
    private func several(_ title: String, _ options: [Choice], _ chosen: Binding<Set<String>>) -> some View {
        Section(title) {
            ForEach(options) { o in
                Toggle(o.label, isOn: Binding { chosen.wrappedValue.isEmpty || chosen.wrappedValue.contains(o.id) } set: { on in
                    var new = chosen.wrappedValue.isEmpty ? Set(options.map(\.id)) : chosen.wrappedValue
                    if on { new.insert(o.id) } else { new.remove(o.id) }
                    chosen.wrappedValue = new.count == options.count ? [] : new
                })
            }
        }
    }
}
