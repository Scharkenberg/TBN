import Foundation
import Synchronization

private let settingsPage = "en/edit-profile/reglages"
private let editPage = "en/edit-profile"
private let bodyClass = Pattern(#"<body[^>]*class="([^"]*)""#)

/// The site as the signed-in member has it: the account itself here, each area in its own part.
final class Site: Sendable {
    private struct State {
        /// Invisible and discreet are body classes on every page; kept 5 min.
        var body: (at: Int, classes: Set<String>)?
        var ageShown: (at: Int, on: Bool)?
    }

    let session: Session
    let socket: Socket
    let members: SiteMembers
    let chat: SiteChat
    let videos: SiteVideos
    let profiles: SiteProfiles
    let map: SiteMap
    let people: SitePeople
    let albums: SiteAlbums
    /// Counts changes of the own position (device or fixed): lists and the map search again from the new place.
    let moves = Flow(0)

    private let moments: Moments
    /// Safe from any thread, as documented; not marked so.
    private nonisolated(unsafe) let defaults: UserDefaults
    private let state = Mutex(State())
    private let bodyTurn = Turn()

    /// `keepSocials`: takes the linked accounts of each profile opened.
    init(cookies: HTTPCookieStorage, defaults: UserDefaults, keepSocials: @escaping @Sendable (String, [Social]) async -> Void) {
        self.defaults = defaults
        // Not there at the first start.
        try? FileManager.default.createDirectory(at: .applicationSupportDirectory, withIntermediateDirectories: true)
        session = Session(cookies: cookies)
        socket = Socket(session)
        moments = Moments(.applicationSupportDirectory.appending(path: "moments.txt"))
        members = SiteMembers(session, cache: .cachesDirectory.appending(path: "members.html"))
        chat = SiteChat(session, socket, members)
        videos = SiteVideos(session, socket, moments, cache: .cachesDirectory.appending(path: "videos.json"))
        profiles = SiteProfiles(session, socket, moments, keepSocials: keepSocials)
        map = SiteMap(session, members, profiles, cache: .cachesDirectory.appending(path: "positions.json"))
        people = SitePeople(session, socket, moments)
        albums = SiteAlbums(session)
    }

    // MARK: Session

    /// Lets the UI paint from cache first.
    func cachedUid() -> Bool {
        guard let uid = defaults.string(forKey: "uid"), session.cookies.cookies(for: siteURL)?.isEmpty == false else { return false }
        session.uid.send(uid)
        return true
    }

    /// Whether the stored session is still good; offline, whether there is one.
    func resume(active: Bool = true) async throws -> Bool {
        var uid = ""
        do {
            try await session.refreshTokens()
            uid = try await session.status(first: active, active: active)["user_uid"].string
        } catch SiteError.expired {
        } catch SiteError.refused(_, code: "1") {
            // {"error":1} = not signed in.
        } catch let e as URLError {
            uid = try defaults.string(forKey: "uid") ?? { throw e }()
        }
        session.uid.send(uid)
        defaults.set(uid.nonEmpty, forKey: "uid")
        return !uid.isEmpty
    }

    func login(email: String, password: String) async throws {
        try await session.login(email: email, password: password)
        guard try await resume() else { throw SiteError.refused("Sign-in failed") }
    }

    func logout() async {
        // Best effort: the local session goes either way.
        _ = try? await session.get("disconnect?disconnect=1")
        await socket.reset()
        session.reset()
        members.reset()
        videos.reset()
        albums.reset()
        moments.reset()
        await map.reset()
        profiles.reset()
        people.shown.withLock { $0 = [:] }
        seenBefore.withLock { $0 = [:] }
        state.withLock { $0 = State() }
        defaults.removeObject(forKey: "uid")
    }

    /// t is one-time, from the confirm_delete2 popin.
    func deleteAccount(reason: String) async throws {
        let js = HTML(try await session.get("version5/popins/confirm_delete2.php")).all("script").map(\.data).joined(separator: "\n")
        func value(_ key: String) throws -> String { try Pattern(#"datas\.\#(key)\s*=\s*["']?([^"';]+)"#).need(js, "Delete").trimmed }
        let (t, deleted) = (try value("t"), try value("deleted"))
        try await session.post("actions.php", ["action": "unsubscribe", "t": t, "raison": reason, "precision": "", "deleted": deleted]).done()
    }

    /// What is kept in memory between writes; for when the app leaves the screen.
    func save() {
        moments.save()
        session.keepCookies()
    }

    // MARK: Forms

    /// Read fresh; the age switch on the same page is kept for `ageShown`.
    func profileForm() async throws -> [Field] {
        let page = HTML(try await session.get(editPage, fresh: true))
        try keepAge(page)
        return page.fields("#inscription_form")
    }

    func saveProfile(_ values: [String: String]) async throws {
        let password = try need(values["new_abango"], "Password")
        // As the site's own save: phone always empty, the mobile fields only when the form has them.
        var fields: Fields = ["action": "user_informations_update", "new_abango": password, "new_abango_confirm": password, "phone": "", "mobile": values["mobile"] ?? ""]
        if values["mobile"] != nil { fields.fields.append(("mobile_indicatif", values["mobile_indicatif"] ?? "")) }
        let keys = [
            "pseudo", "email", "city", "country", "postcode", "pumping", "mobility", "serologie", "presentation", "age", "twitter_name", "snapchat_name", "instagram_name",
        ]
        fields.fields += try keys.map { ($0, try need(values[$0], $0)) }
        try await session.post("api/users/update", fields + session.proof()).done()
    }

    /// Read fresh; without the browser push switch, which the site's save never sends.
    func settingsForm() async throws -> [Field] {
        let page = try await session.get(settingsPage, fresh: true)
        try keepBody(page)
        return HTML(page).fields("#reglages_form").filter { $0.name != "pushNotifs" }
    }

    func saveSettings(_ values: [String: String]) async throws {
        // can_mail 0: the site's own settings save always sends it so (the form has no such field).
        var fields: Fields = ["action": "user_reglages_update", "can_mail": 0]
        fields.fields += ["notify", "show_premium", "can_relance", "daltonien", "lang_id", "chat_sound", "third_party_cookies"].compactMap { k in values[k].map { (k, $0) } }
        try await session.post("actions.php", fields).done()
    }

    // MARK: Switches

    /// What the reads below last said, without waiting.
    var lastSwitches: Switches {
        let (classes, age) = state.withLock { ($0.body?.classes, $0.ageShown?.on) }
        return Switches(available: session.available, invisible: classes?.contains("invisible"), premium: classes?.contains("user_is_premium") ?? false, ageShown: age)
    }

    func availableNow() async throws -> Bool {
        if let known = session.available { return known }
        return try await session.status(first: false, active: false)["dispo_now"].string == "1"
    }

    func setAvailableNow(_ on: Bool) async throws {
        try await session.post("actions.php", ["action": "setDispoNow", "status": on ? 1 : 0]).done()
        session.available = on
    }

    private func keepBody(_ page: String) throws {
        let classes = Set(try bodyClass.need(page, "Settings").split(separator: " ").map(String.init))
        state.withLock { $0.body = (now, classes) }
    }

    private func body(fresh: Bool = false) async throws -> Set<String> {
        try await bodyTurn.run {
            if !fresh, let known = state.withLock({ $0.body }), now - known.at < 300_000 { return known.classes }
            // Only up to the <body> tag: the classes are all that is read.
            try keepBody(await session.get(settingsPage, fresh: true, until: "<body"))
            return state.withLock { $0.body?.classes ?? [] }
        }
    }

    private func setBody(_ name: String, _ on: Bool) {
        state.withLock { if on { $0.body?.classes.insert(name) } else { $0.body?.classes.remove(name) } }
    }

    func invisible() async throws -> Bool { try await body().contains("invisible") }

    func setInvisible(_ on: Bool) async throws {
        try await session.post("actions.php", ["action": on ? "set_invisible" : "set_visible"]).done()
        setBody("invisible", on)
    }

    /// Censored photo variants everywhere.
    func discreet() async throws -> Bool { try await body().contains("discretMode") }

    /// Returns once the site reads back the new state (it applies it a moment later), so pictures fetched next match.
    func setDiscreet(_ on: Bool) async throws {
        try await session.post("actions.php", ["action": "setDiscretMode", "dstatus": on ? 1 : 0]).done()
        for _ in 0..<4 {
            try await Task.sleep(for: .milliseconds(700))
            if try await body(fresh: true).contains("discretMode") == on { return }
        }
        setBody("discretMode", on)
    }

    /// The account has premium status; some options need it.
    func premium() async throws -> Bool { try await body().contains("user_is_premium") }

    private func keepAge(_ page: HTML) throws {
        let on = try need(page.first("#inscription_form .line.birthyear"), "Age").hasClass("show_age")
        state.withLock { $0.ageShown = (now, on) }
    }

    /// Whether the profile shows the age; hiding it needs premium.
    func ageShown(fresh: Bool = false) async throws -> Bool {
        if !fresh, let known = state.withLock({ $0.ageShown }), now - known.at < 300_000 { return known.on }
        try keepAge(HTML(await session.get(editPage, fresh: true)))
        return state.withLock { $0.ageShown!.on }
    }

    /// The site only flips the setting: the state is read fresh first and the answer checked.
    func setAgeShown(_ show: Bool) async throws {
        if try await ageShown(fresh: true) == show { return }
        let shown = try await session.post("actions.php", ["action": "switch_hideAge"]).done()["show_age"].string == "1"
        state.withLock { $0.ageShown = (now, shown) }
        if shown != show { throw SiteError.refused("Not accepted") }
    }

    // MARK: Location

    func locationDisplay() async throws -> LocationMode {
        let option = HTML(try await session.get("version5/popins/mapSelfDisplaySetting.php")).first(".map_display_option.selected")
        return try need(option, "Location setting").classes.lazy.compactMap { LocationMode(rawValue: String($0)) }.first ?? .real
    }

    func setLocationDisplay(_ mode: LocationMode) async throws { try await session.post("api/map/update_self_display_mode", ["mode": mode.rawValue]).done() }

    private func moved(to place: Place) {
        map.forgetOwn()
        members.moved(to: place)
        moves.send(moves.value + 1)
    }

    /// Sent always (the site learns the fix is fresh); lists and the map search again only when it is 200 m or more from the last
    /// search's centre. Answers the city.
    func updateLocation(_ place: Place, accuracy: Double) async throws -> String {
        let from = members.knownCenter
        let r = try await session.post("api/users/update_geoloc", ["action": "updateGeoloc", "lat": place.lat, "lng": place.lng, "accuracy": accuracy, "set_use_geoloc": 1]).done()
        if from.map({ $0.km(to: place) >= 0.2 }) ?? true { moved(to: place) }
        return r["displayCity"].string
    }

    func disableLocation() async throws { try await session.post("actions.php", ["action": "disableGeoloc"]).done() }

    func setFixedPosition(_ place: Place) async throws -> String {
        let r = try await session.post("actions.php", ["action": "map_record_position", "latitude": place.lat, "longitude": place.lng]).done()
        moved(to: place)
        return r["city"].string
    }
}

private extension HTML {
    func fields(_ form: String) -> [Field] {
        all("\(form) input[name], \(form) textarea[name], \(form) select[name]").filter { !["submit", "checkbox", "radio"].contains($0.attr("type")) }.map { e in
            let (name, options) = (e.attr("name"), e.all("option"))
            let value = switch e.tag {
            case "select": (options.first { $0.first("[selected]") != nil } ?? options.first)?.attr("value") ?? ""
            case "textarea": e.wholeText()
            default: e.attr("value")
            }
            return Field(
                name: name,
                label: e.closest(".line")?.first("label")?.text ?? e.attr("placeholder").nonEmpty ?? name,
                value: value,
                options: options.map { Choice(id: $0.attr("value"), label: $0.text) },
                multiline: e.tag == "textarea",
                editable: e.attr("type") != "hidden" && name != "city_search",
                secret: e.attr("type") == "password"
            )
        }
    }
}
