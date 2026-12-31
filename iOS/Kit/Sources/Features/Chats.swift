import SwiftUI

/// Something that came in while the app is open, for the windows to tell.
struct ChatNews: Sendable {
    enum Kind: String, Sendable {
        case message = "New message", flash = "New flash", reaction = "New reaction", testimonial = "New testimonial", videoComment = "New video comment", visit = "New visit"

        var title: String { rawValue }
        var chat: Bool { self == .message || self == .flash || self == .reaction }

        var symbol: String {
            switch self {
            case .message: "bubble.left.fill"
            case .flash: "bolt.fill"
            case .reaction: "face.smiling"
            case .testimonial: "quote.bubble.fill"
            case .videoComment: "text.bubble.fill"
            case .visit: "eye.fill"
            }
        }
    }

    let kind: Kind
    /// The chat, or the place, it is about.
    let tag: String
    let userUid: String
    let name: String
    let text: String
    let avatar: String
    var count = 1
}

extension ChatNews {
    /// A chat's new messages.
    init(_ c: Conversation, count: Int) {
        self.init(kind: c.flash ? .flash : .message, tag: c.uid, userUid: c.userUid, name: c.name, text: c.preview.smileysAsText, avatar: c.avatar, count: count)
    }
}

/// Every chat, as cached: the list, the marks elsewhere, and what keeps them true. The connection tells what changed, whatever is on
/// screen; each changed chat is read again, that one alone.
@MainActor @Observable
final class Chats {
    private static let listEvents: Set<ChatEvent.Kind> = [.message, .flash, .deleted, .read]

    /// nil until the cache has answered.
    private(set) var all: [Conversation]?
    private(set) var unread = 0
    /// By member: when exactly they were last online, and how many messages of theirs are unread.
    private(set) var seen: [String: Int] = [:]
    private(set) var unreadFrom: [String: Int] = [:]
    /// Each partner's city, else distance, by member.
    private(set) var places: [String: String] = [:]
    /// The last text on its way in each chat that has one.
    private(set) var unsent: [String: String] = [:]
    private(set) var error: String?
    /// The list has been read at least once.
    private(set) var read = false
    /// Counts what may have been missed: the connection was down, or something went without saying what. An open thread reads its newest page
    /// again then, else only what is new.
    private(set) var gaps = 0

    @ObservationIgnored let news = Flow<ChatNews>()
    /// What was typed and not sent, by chat.
    @ObservationIgnored var drafts: [String: String] = [:]
    /// What is on screen, in any window: chats, and "chats" for the list.
    @ObservationIgnored private var open: [String] = []
    private var inView: [String] { app.front ? open : [] }

    private unowned let app: AppModel
    private var site: SiteChat { app.site.chat }
    private var db: ChatDb { app.db }
    @ObservationIgnored private var outboxes: [String: Outbox] = [:]
    @ObservationIgnored private var due: [String: Task<Void, Never>] = [:]
    /// Members whose new message was announced, not read yet.
    @ObservationIgnored private var announced: Set<String> = []
    @ObservationIgnored private var running: Task<Void, Never>?
    /// The chats with nothing unread, as last seen.
    @ObservationIgnored private var readBefore: Set<String> = []
    @ObservationIgnored private let spotlight = Spotlight()
    @ObservationIgnored private var again = false
    @ObservationIgnored private var readAt = 0
    /// The gaps there were as the list was last read.
    @ObservationIgnored private var readGaps = -1
    /// The first look at what is unread tells nothing new.
    @ObservationIgnored private var compared = false

    init(_ app: AppModel) { self.app = app }

    /// Once, for as long as the app lives.
    func start() {
        Task {
            for await chats in await db.conversations() {
                // What is kept of their cities comes with the first rows, not after.
                if places.isEmpty { await findPlaces(ask: false) }
                all = chats
                unread = chats.reduce(0) { $0 + $1.unread }
                let seen = Dictionary(chats.lazy.filter { $0.lastSeen > 0 }.map { ($0.userUid, $0.lastSeen) }) { a, _ in a }
                if seen != self.seen { self.seen = seen }
                let new = Dictionary(chats.lazy.filter { $0.unread > 0 }.map { ($0.userUid, $0.unread) }) { a, _ in a }
                let first = readBefore
                readBefore = Set(chats.lazy.filter { $0.unread == 0 }.map(\.uid))
                if new != unreadFrom { unreadFrom = new }
                app.notifier.mark(unread, read: Array(readBefore.subtracting(first)))
                index()
            }
        }
        Task { for await rows in await db.unsent() { unsent = Dictionary(rows.map { ($0.uid, $0.text) }) { _, b in b } } }
        Task { for await up in app.site.socket.connected.stream where !up { gaps += 1 } }
        Task { for await user in app.site.socket.touched.stream { changed(user, new: false) } }
        Task { for await event in app.site.socket.events.stream { await heard(event) } }
    }

    /// For the system's search.
    func index() { if let all { spotlight.show(all, hidden: app.prefs.discreet || app.lock.on) } }

    // MARK: Events

    /// Into the cache whichever chat is open: coming back to one needs only its new messages.
    private func heard(_ e: ChatEvent) async {
        if Self.listEvents.contains(e.kind) { changed(e.userUid, new: e.kind == .message || e.kind == .flash) }
        switch e.kind {
        case .read:
            // At once; the card read again then has the last word.
            await db.markListRead(e.userUid)
            if let c = await db.conversation(with: e.userUid) { await db.markRead(c.uid, by: app.uid, upTo: e.lastMessageId == 0 ? .max : e.lastMessageId, at: now) }
        case .shortRead: await db.markViewed(e.postId)
        case .deleted: if e.postId.isEmpty { gaps += 1 } else { await db.setDeleted(e.postId) }
        case .react where !e.postId.isEmpty:
            await db.setReacts(e.postId, e.reacts == "0,0" ? "" : e.reacts)
            await reacted(e.postId)
        case .blocked, .unblocked:
            if e.kind == .blocked, let c = await db.conversation(with: e.userUid) { await forget(c.uid) }
            try? await site.refreshBlocked()
        case .comment, .videoComment:
            guard let m = try? await app.site.members.card(e.userUid) else { return }
            let video = e.kind == .videoComment
            news.send(ChatNews(kind: video ? .videoComment : .testimonial, tag: e.kind.rawValue, userUid: m.uid, name: m.name, text: video ? "Commented on your video" : "Wrote you a testimonial", avatar: m.avatar))
        default: break
        }
    }

    /// Several in a row make one; the site also needs a moment to list what it announced.
    private func changed(_ user: String, new: Bool) {
        if running != nil { again = true }
        if new { announced.insert(user) }
        due[user]?.cancel()
        due[user] = Task {
            for wait in [300, 1500, 5000, 30_000] {
                guard (try? await Task.sleep(for: .milliseconds(wait))) != nil else { return }
                if await reread(user) { break }
            }
        }
    }

    /// False when it has to be tried again.
    private func reread(_ user: String) async -> Bool {
        let before = await db.conversation(with: user)?.lastDate
        let found: Conversation?
        do { found = try await latest(userUid: user) } catch { return false }
        guard let c = found else { return !announced.contains(user) }
        // Announced, but not listed yet.
        if announced.contains(user), c.unread == 0, c.lastDate == before { return false }
        if inView.contains(c.uid) { await db.clearUnread(c.uid) }
        if announced.remove(user) != nil, c.unread > 0, !inView.contains(c.uid) {
            news.send(ChatNews(c, count: c.unread))
        }
        if places[user] == nil { await findPlaces(ask: true) }
        return true
    }

    /// The other member's reaction to one of the user's messages.
    private func reacted(_ postId: String) async {
        guard let m = await db.message(postId), m.senderUid == app.uid, let c = await db.conversation(m.conversationUid), !inView.contains(c.uid) else { return }
        let theirs = m.reaction(own: false)
        guard reactions.indices.contains(theirs - 1) else { return }
        news.send(ChatNews(kind: .reaction, tag: c.uid, userUid: c.userUid, name: c.name, text: "Reacted \(reactions[theirs - 1]) to “\(m.summary.prefix(40))”", avatar: c.avatar))
    }

    /// What the site's status says is unread, against the cache: events come from the sender's device, which may send none.
    func compare(_ found: [UnreadChat]) {
        guard let all else { return }
        let first = !compared
        compared = true
        let known = Dictionary(all.map { ($0.uid, $0) }) { a, _ in a }
        for u in found {
            let before = known[u.uid]
            if before?.unread != u.n || before!.lastDate < u.lastDate { changed(u.userUid, new: !first && u.n > (before?.unread ?? 0)) }
        }
        // Read elsewhere.
        let still = Set(found.map(\.uid))
        for c in all where c.unread > 0 && !still.contains(c.uid) { changed(c.userUid, new: false) }
    }

    // MARK: The list

    /// Runs while the list is in sight: read again after a gap in the connection, a while unseen, and now and then.
    func live() async {
        let connected = app.site.socket.connected
        // Back in the app the connection is a moment away: one fetch once it stands, not one before and one after.
        _ = await connected.first(within: .milliseconds(1500)) { $0 }
        if Task.isCancelled { return }
        if readGaps != gaps || now - readAt > 120_000 { await refresh() }
        while !Task.isCancelled {
            _ = await connected.first(within: .seconds(300), skipping: 1) { $0 }
            if !Task.isCancelled { await refresh() }
        }
    }

    /// One at a time; asked for during one, it is followed by another.
    func refresh() async {
        if let running {
            again = true
            return await running.value
        }
        let task = Task {
            repeat {
                again = false
                await fetch()
            } while again
            running = nil
            await findPlaces(ask: true)
        }
        running = task
        await task.value
    }

    private func fetch() async {
        let gapsBefore = gaps
        error = nil
        await attempt({ error = $0 }) {
            let cached = Dictionary(await db.all().map { ($0.uid, $0) }) { a, _ in a }
            let heads = try await site.heads()
            // Those the site no longer lists; a chat begun meanwhile is not one of them.
            let gone = Set(cached.keys).subtracting(heads.map(\.uid))
            if !gone.isEmpty { await db.delete(Array(gone)) }
            var (same, changed): ([ConversationHead], [ConversationHead]) = ([], [])
            for h in heads { if let c = cached[h.uid], unchanged(c, h) { same.append(h) } else { changed.append(h) } }
            await db.update(same)
            if !changed.isEmpty { await db.keep(try await site.cards(changed)) }
            (readAt, readGaps) = (now, gapsBefore)
            if !read { read = true }
        }
    }

    /// Whether `c`'s card still says what `h` does. Only cards tell a read receipt: with one due, whoever has been online since the last look
    /// may have given it. One without a preview is read again, and one with a censored picture as soon as discreet mode is off.
    private func unchanged(_ c: Conversation, _ h: ConversationHead) -> Bool {
        c.lastDate == h.lastDate && (!c.preview.isEmpty || h.lastMessageUid.isEmpty) && (app.prefs.discreet || !c.avatar.contains("/censored."))
            && (!c.lastFromMe || c.lastRead || !h.online && h.lastSeen <= c.lastSeen)
    }

    /// As the list shows them: pinned first, then as on the site the moderators' and the boosted; each group the newest first.
    func listed(_ chats: [Conversation]) -> [Conversation] {
        let prefs = app.prefs
        func group(_ c: Conversation) -> Int {
            if prefs.pinned.contains(c.uid) { return 3 }
            return c.rank == .moderator && prefs.moderatorsFirst || c.rank == .boosted && prefs.boostedFirst ? c.rank.rawValue : 0
        }
        return chats.map { ($0, group($0)) }.sorted { ($0.1, $0.0.lastDate) > ($1.1, $1.0.lastDate) }.map(\.0)
    }

    /// Partners' cities, kept and, with `ask`, read again from their cards when they were active since (a move comes with activity; at most
    /// every 15 min), else daily; the list's first rows first. Without a city, the distance where already known.
    func findPlaces(ask: Bool) async {
        // From the cache: `all` may not have a refresh's chats yet.
        let all = await db.all()
        if all.isEmpty { return }
        let active = Dictionary(all.map { ($0.userUid, $0.online ? now : $0.lastSeen) }) { a, _ in a }
        var known = Dictionary(await db.places().map { ($0.userUid, $0) }) { a, _ in a }
        // One request a pass: a first open with many partners catches up over the next refreshes, not in a burst.
        let due = !ask ? [] : listed(all).map(\.userUid).filter { uid in
            let at = known[uid]?.at ?? 0
            return now - at > dayMs || active[uid] ?? 0 > at && now - at > 900_000
        }.prefix(40)
        if !due.isEmpty, let cards = try? await app.site.members.cards(Array(due), keep: false) {
            let found = Dictionary(cards.map { ($0.uid, $0.city) }) { a, _ in a }
            let fresh = due.map { PlaceRow(userUid: $0, city: found[$0] ?? "", at: now) }
            await db.keep(fresh)
            for row in fresh { known[row.userUid] = row }
        }
        let map = app.site.map
        let far = ask && app.site.members.knownCenter != nil ? (try? await map.distances()) ?? [:] : [:]
        let new = active.keys.reduce(into: [String: String]()) { new, uid in
            if let city = known[uid]?.city.nonEmpty { new[uid] = city } else if let km = far[uid] ?? map.knownDistance(uid) { new[uid] = distanceLabel(km) }
        }
        if new != places { places = new }
    }

    // MARK: One chat

    /// As the site has it now, by its member or its own uid, into the cache; nil when it has no messages.
    @discardableResult
    func latest(userUid: String = "", uid: String = "") async throws -> Conversation? {
        guard var c = try await site.card(userUid: userUid, uid: uid) else { return nil }
        c.rank = await db.conversation(c.uid)?.rank ?? .none
        await db.keep([c])
        return c
    }

    /// The chat with a member: from the cache, else opened on the site and cached.
    func open(with userUid: String) async throws -> Conversation {
        if let known = await db.conversation(with: userUid), !known.name.isEmpty { return known }
        let uid = try await site.open(with: userUid)
        // Name and picture from the member's own card, not the whole list for one row; its last message comes with the list or the next one.
        let head = ConversationHead(uid: uid, userUid: userUid, lastMessageUid: "", lastSenderUid: "", lastDate: now, unread: 0, online: false, lastSeen: 0, rank: .none)
        let c = try await site.cards([head]).first ?? Conversation(uid: uid, userUid: userUid, lastDate: head.lastDate)
        await db.keep([c])
        return c
    }

    func archive(_ uid: String) async throws {
        try await site.archive(uid)
        await forget(uid)
    }

    /// Gone, here or on the site: nothing of it stays.
    func forget(_ uid: String) async {
        app.prefs.pinned.remove(uid)
        drafts[uid] = nil
        outboxes[uid] = nil
        await db.delete([uid])
    }

    func outbox(_ uid: String) -> Outbox {
        if let known = outboxes[uid] { return known }
        let new = Outbox(app, uid)
        outboxes[uid] = new
        return new
    }

    func shown(_ tag: String, _ on: Bool) {
        if on {
            open.append(tag)
            app.notifier.clear([tag])
        } else if let i = open.firstIndex(of: tag) { open.remove(at: i) }
    }

    func isShown(_ tag: String) -> Bool { inView.contains(tag) }

    /// Discreet mode ended: threads and rows kept with censored pictures are read again.
    func plain() async {
        await db.deleteCensored()
        gaps += 1
        await refresh()
    }

    /// Signed out.
    func clear() {
        due.values.forEach { $0.cancel() }
        outboxes.values.forEach { $0.clear() }
        running?.cancel()
        (due, outboxes, drafts, announced, running) = ([:], [:], [:], [], nil)
        (places, error, read, readAt, readGaps, compared) = ([:], nil, false, 0, -1, false)
    }
}

extension View {
    /// What this shows is being read: nothing about `tag` is announced meanwhile.
    func inView(_ tag: String) -> some View { modifier(InView(tag: tag)) }
}

private struct InView: ViewModifier {
    let tag: String
    @Environment(AppModel.self) private var app

    func body(content: Content) -> some View { content.onAppear { app.chats.shown(tag, true) }.onDisappear { app.chats.shown(tag, false) } }
}
