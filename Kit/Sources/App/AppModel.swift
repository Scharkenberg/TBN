import Network
import SwiftUI

/// The app itself: the site, what is kept of it here, and what runs while the app is in front.
@MainActor @Observable
final class AppModel {
    enum Start: Equatable {
        case loading
        /// Why, when the user did not sign out themself.
        case login(String?)
        case failed(String)
        case ready
    }

    static let shared = AppModel()

    let site: Site
    let db: ChatDb
    let pictures: Pictures
    let prefs = Preferences()
    let lock = AppLock()
    let locator: Locator

    private(set) var start: Start
    private(set) var online = true
    /// Unread messages, from the chat cache, and new visits, from the site's status.
    private(set) var unread = 0
    private(set) var visits = 0
    /// Counts changes of the own position: what is sorted by distance searches again.
    private(set) var moves = 0
    private(set) var uid = ""
    /// From the chat cache, by member: the exact last connection and unread messages; from profiles opened the linked accounts.
    private(set) var seenInChat: [String: Int] = [:]
    private(set) var unreadFrom: [String: Int] = [:]
    private(set) var socials: [String: [Social]] = [:]
    /// Changed since the lists were read: every list, tile and card goes by these.
    private(set) var favorites: [String: Bool] = [:]
    private(set) var blocked: Set<String> = []
    private var front = false
    private var verified = false
    /// What runs while the app is in front, online and signed in.
    private var running: Task<Void, Never>?

    private init() {
        let db = try! ChatDb()
        self.db = db
        site = Site(cookies: .shared, defaults: .standard) { await db.keepSocials($0, $1) }
        pictures = Pictures(site.session)
        locator = Locator(site)
        // A stored session: the cached screens from the first frame.
        start = site.cachedUid() ? .ready : .loading
        Task {
            for await path in NWPathMonitor() where (path.status == .satisfied) != online {
                online.toggle()
                run()
            }
        }
        Task {
            for await uid in site.session.uid.stream {
                self.uid = uid
                run()
            }
        }
        Task { for await gone in site.session.expired.stream where gone { signOut(SiteError.expired.friendly) } }
        Task {
            for await chats in await db.conversations() {
                unread = chats.reduce(0) { $0 + $1.unread }
                let seen = Dictionary(chats.lazy.filter { $0.lastSeen > 0 }.map { ($0.userUid, $0.lastSeen) }) { a, _ in a }
                if seen != seenInChat { seenInChat = seen }
                let new = Dictionary(chats.lazy.filter { $0.unread > 0 }.map { ($0.userUid, $0.unread) }) { a, _ in a }
                if new != unreadFrom { unreadFrom = new }
            }
        }
        Task { for await n in site.moves.stream { moves = n } }
        Task { for await all in await db.socials() { socials = all } }
        Task { for await event in site.socket.events.stream where event.kind == .visit { await look() } }
    }

    // MARK: Session

    /// Whether the stored session is still good: asked at the first look at the app, behind the cached screens if there are any.
    func verify() async {
        let known = start == .ready
        if !known { start = .loading }
        do {
            if try await site.resume() { start = .ready } else if known { signOut(SiteError.expired.friendly) } else { start = .login(nil) }
        } catch {
            if !known { start = .failed(error.friendly) }
        }
    }

    func signedIn() { start = .ready }

    /// Nothing of the account stays, and it is gone before the login shows: a wipe still running would take the next session with it.
    func signOut(_ message: String? = nil) {
        guard start == .ready else { return }
        start = .loading
        Task {
            await site.logout()
            try? await db.clear()
            pictures.clear()
            locator.clear()
            (visits, favorites, blocked) = (0, [:], [])
            start = .login(message)
        }
    }

    // MARK: In front

    func phase(_ phase: ScenePhase) {
        switch phase {
        case .active where !front:
            front = true
            if !verified {
                verified = true
                Task { await verify() }
            }
            run()
        case .background where front:
            front = false
            lock.left()
            site.save()
            run()
        default: break
        }
    }

    /// Anew at each change of what it depends on; the connection stays up through those that leave it possible.
    private func run() {
        let before = running
        before?.cancel()
        let possible = front && online && !uid.isEmpty
        running = Task {
            await before?.value
            guard possible else { return await site.socket.stop() }
            // Goes on by itself: a new start does not wait for it.
            Task { await sendPosition() }
            async let connection: Void = connect()
            async let discreet: Void = readDiscreet()
            await watch()
            _ = await (connection, discreet)
        }
    }

    /// Again at once when it drops; while that fails after 5 s, doubling to 2 min. One still being set up on a slow network is left its time.
    private func connect() async {
        let socket = site.socket
        while !Task.isCancelled {
            var wait = Duration.seconds(5)
            await socket.start()
            while !(await socket.connected.first(within: wait) { $0 }) {
                if Task.isCancelled { return }
                if wait > .seconds(15) { await socket.stop() }
                await socket.start()
                wait = min(wait * 2, .seconds(120))
            }
            for await up in socket.connected.stream where !up { break }
        }
    }

    /// Once the connection stands, a moment away, then at every reconnect and as the site's own page does every 2 min, 35 s without the
    /// connection: events come from the sender's device, which may send none, and the site shows the user online only while it is asked.
    private func watch() async {
        let connected = site.socket.connected
        _ = await connected.first(within: .milliseconds(1500)) { $0 }
        while !Task.isCancelled {
            await look()
            _ = await connected.first(within: .seconds(connected.value ? 120 : 35), skipping: 1) { $0 }
        }
    }

    /// The site's setting, changed here or in a browser.
    private func readDiscreet() async {
        await attempt { prefs.discreet = try await site.discreet() }
    }

    /// One sent less than a minute ago holds: a glance at another app sends none.
    private func sendPosition() async {
        if now - locator.sentAt >= 60_000 { _ = await locator.locate("open") }
    }

    private func look() async {
        await attempt { visits = try await site.chat.unread(active: true).visits }
    }

    /// Every visit counted as seen, here at once.
    func visitsSeen() async {
        await attempt {
            try await site.people.markVisitsSeen()
            visits = 0
        }
    }

    // MARK: Members

    func isFavorite(_ m: Member) -> Bool { favorites[m.uid] ?? m.favorite }

    func toggleFavorite(_ uid: String) async throws {
        let on = try await site.profiles.toggleFavorite(uid)
        favorites[uid] = on
        await db.setFavorite(uid, on)
    }

    func block(_ uid: String) async throws {
        try await site.profiles.block(uid)
        blocked.insert(uid)
        if let chat = await db.conversation(with: uid) { await db.delete([chat.uid]) }
    }

    func unblocked(_ uid: String) { blocked.remove(uid) }

    /// From the member's own position when it has one, so any member, however far, gets a distance. Only with the own location known already:
    /// a search just for a label is not worth it.
    func distance(to uid: String) async -> String? {
        if let known = site.map.knownDistance(uid) { return distanceLabel(known) }
        guard let here = site.members.knownCenter else { return nil }
        if let known = (try? await site.map.distances())?[uid] { return distanceLabel(known) }
        return ((try? await site.profiles.location(uid)) ?? nil).map { distanceLabel(here.km(to: $0)) }
    }
}
