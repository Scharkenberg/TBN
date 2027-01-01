import SwiftUI

enum ThreadRow: Identifiable, Equatable {
    /// `quotesSelf`: the quoted message is the user's own, the other's, or not among those loaded (nil). `key`: the row's identity, the same
    /// from sending to sent. `asks`: the other's webcam request, not answered.
    struct Msg: Equatable {
        let m: Message
        let own: Bool
        let first: Bool
        let last: Bool
        let quotesSelf: Bool?
        let key: String
        let pending: Pending?
        let asks: Bool
    }

    case msg(Msg), day(Int)

    var id: String {
        switch self {
        case .msg(let r): r.key
        case .day(let t): "day\(dayOf(t))"
        }
    }

    /// `messages` newest first; the rows in reading order, with each day's name before its first.
    static func rows(_ messages: [Message], me: String, pending: [String: Pending] = [:], keys: [String: String] = [:]) -> [ThreadRow] {
        let days = messages.map { dayOf($0.date) }
        // Who wrote a quoted text: the quote is the message's text as the site keeps it.
        let writers = Dictionary(messages.lazy.filter { !$0.text.isEmpty }.map { ($0.text.trimmed, $0.senderUid) }) { a, _ in a }
        let answered = messages.firstIndex { $0.senderUid == me } ?? messages.count
        var rows: [ThreadRow] = []
        rows.reserveCapacity(messages.count + 8)
        for i in messages.indices.reversed() {
            let m = messages[i]
            func joined(_ j: Int) -> Bool { messages.indices.contains(j) && messages[j].senderUid == m.senderUid && days[j] == days[i] && abs(messages[j].date - m.date) < 300_000 }
            if i == messages.count - 1 || days[i + 1] != days[i] { rows.append(.day(m.date)) }
            rows.append(.msg(Msg(
                m: m, own: m.senderUid == me, first: !joined(i + 1), last: !joined(i - 1), quotesSelf: m.quote.isEmpty ? nil : writers[m.quote].map { $0 == me },
                key: keys[m.postId] ?? m.postId, pending: pending[m.postId], asks: m.webcam && i < answered && !m.deleted
            )))
        }
        return rows
    }
}

/// One open chat.
@MainActor @Observable
final class ThreadModel {
    let uid: String
    let userUid: String
    let outbox: Outbox
    /// nil until the cache has answered: the thread opens on its cached messages, never on an empty frame first.
    private(set) var rows: [ThreadRow]?
    private(set) var presence: Presence
    private(set) var typing = false
    /// The first fetch is done.
    private(set) var synced = false
    /// The site finds something the other member wrote suspicious, and they are new here.
    var suspicious = false
    private(set) var busy = false
    /// Of an upload.
    private(set) var progress = 0.0
    /// Shown, not kept.
    private(set) var translations: [String: String] = [:]
    private(set) var window = 60
    /// The site holds older messages than the cache.
    private(set) var hasMore = false
    /// Counts up to bring the newest message into view.
    var toEnd = 0

    private let app: AppModel
    private let notices: Notices
    private var site: SiteChat { app.site.chat }
    private var db: ChatDb { app.db }
    @ObservationIgnored private var cached: [Message]?
    @ObservationIgnored private var asked = false
    @ObservationIgnored private var loadingOlder = false
    /// The gaps there were as the newest page was read: with none since, no receipt, reaction or removal was missed.
    @ObservationIgnored private var wholeAt: Int?
    @ObservationIgnored private var typingEnds: Task<Void, Never>?
    @ObservationIgnored private var typingSent = 0
    /// The other member's newest message read here that they have not been told of: only the connection carries that.
    @ObservationIgnored private var untold = 0
    /// One fetch at a time, whatever asked for it.
    @ObservationIgnored private var trigger: AsyncStream<Void>.Continuation?
    /// Which showing this is: one that ends late does not end the next.
    @ObservationIgnored private var showing = 0

    init(_ app: AppModel, _ c: Conversation, _ notices: Notices) {
        (self.app, self.notices) = (app, notices)
        (uid, userUid) = (c.uid, c.userUid)
        presence = c.online ? .online : .offline
        outbox = app.chats.outbox(c.uid)
    }

    private var connected: Bool { app.site.socket.connected.value }
    var newestDate: Int { cached?.first?.date ?? 0 }

    func fail(_ message: String) { notices.fail(message) }

    // MARK: While on screen

    /// Read receipts and fetches happen only while this runs.
    func live() async {
        outbox.thread = self
        showing += 1
        let mine = showing
        await db.opened(uid)
        // Back in the app the connection is a moment away: one fetch once it stands, not one before and one after.
        if synced { _ = await app.site.socket.connected.first(within: .milliseconds(1500)) { $0 } }
        let (due, trigger) = AsyncStream.makeStream(of: Void.self, bufferingPolicy: .bufferingNewest(1))
        self.trigger = trigger
        trigger.yield()
        await withDiscardingTaskGroup { group in
            group.addTask { await self.sync(due) }
            group.addTask { await self.hear() }
            group.addTask { await self.followConnection() }
            group.addTask { await self.followChat() }
            group.addTask { await self.followPresence() }
        }
        if mine == showing, outbox.thread === self { outbox.thread = nil }
    }

    /// The cache as it is and becomes, as far back as shown.
    func follow() async {
        for await messages in await db.messages(uid, limit: window) {
            cached = messages
            arrange()
        }
    }

    /// What is being sent stands where it was sent, under what came since; its sent message takes its place in one step, as the same row.
    func arrange() {
        guard let cached else { return }
        let open = outbox.open(cached)
        let all = open.isEmpty ? cached : (open.reversed().map { $0.message(uid, app.uid) } + cached).enumerated().sorted { ($1.element.date, $0.offset) < ($0.element.date, $1.offset) }.map(\.element)
        let new = ThreadRow.rows(all, me: app.uid, pending: Dictionary(open.map { ($0.key, $0) }) { a, _ in a }, keys: outbox.sentKeys)
        // What comes at the end or goes moves; the first ones and older ones above are just there.
        guard let rows, rows.last?.id != new.last?.id || new.count < rows.count else {
            self.rows = new
            return
        }
        withAnimation(.message) {
            // The dots end with the message they announced: it takes their place.
            if rows.last?.id != new.last?.id, case .msg(let r)? = new.last, !r.own { typing = false }
            self.rows = new
        }
    }

    private func sync(_ due: AsyncStream<Void>) async {
        for await _ in due {
            await attempt(fail) { if wholeAt == app.chats.gaps, connected { try await newer() } else { try await reload() } }
            synced = true
        }
    }

    private func hear() async {
        for await e in app.site.socket.events.stream where e.userUid == userUid {
            presence = .online
            switch e.kind {
            case .writing: showTyping()
            case .translation where !e.translation.isEmpty: translations[e.postId] = e.translation
            case .message, .flash: trigger?.yield()
            case .deleted where e.postId.isEmpty:
                // Which one, the newest page tells.
                wholeAt = nil
                trigger?.yield()
            default: break
            }
        }
    }

    private func followConnection() async { for await up in app.site.socket.connected.stream.dropFirst() where up { trigger?.yield() } }

    /// What the chat's row knows and no event told here: a message the thread lacks (sent without a connection, or by the user elsewhere), or a receipt.
    private func followChat() async {
        for await c in await db.conversationStream(uid).dropFirst() {
            guard let c else { continue }
            if c.lastFromMe, c.lastRead, let own = await db.newest(uid, by: app.uid), !own.read, own.date <= c.lastDate { wholeAt = nil }
            else if c.unread == 0, c.lastDate <= (await db.newestDate(uid) ?? 0) { continue }
            trigger?.yield()
        }
    }

    /// Events only ever say "online": on opening and every 2 min the chat's card says what is true now, for the dot and "Seen".
    private func followPresence() async {
        while !Task.isCancelled {
            if let c = try? await app.chats.latest(userUid: userUid) {
                if c.online { presence = .online } else if presence == .online { presence = .recent }
            }
            try? await Task.sleep(for: .milliseconds(pace(120_000)))
        }
    }

    private func showTyping() {
        typing = true
        typingEnds?.cancel()
        typingEnds = Task { if (try? await Task.sleep(for: .seconds(11))) != nil { typing = false } }
    }

    // MARK: Reading

    private func reload(_ sent: Pending? = nil) async throws {
        let (gaps, held) = (app.chats.gaps, connected)
        let unread = await db.conversation(uid)?.unread ?? 0 > 0
        let page = try await site.base(uid)
        let oldest = page.messages.min { $0.date < $1.date }
        var hole = false
        if let oldest { hole = await db.message(oldest.postId) == nil }
        await took(page.messages, sent, read: unread)
        // A gap between the cache and the newest page: the older cache goes, instead of a silent hole.
        if hole, let oldest { await db.deleteOlder(uid, than: oldest.date) }
        hasMore = page.hasMore
        presence = page.presence
        wholeAt = held ? gaps : nil
    }

    func newer(_ sent: Pending? = nil) async throws {
        guard let newest = await db.newest(uid) else { return try await reload(sent) }
        let fresh = try await site.newer(uid, newest)
        await took(fresh, sent, read: true)
        if fresh.contains(where: { $0.senderUid != app.uid }) {
            typing = false
            presence = .online
        }
    }

    /// Into the cache; `read`: those of the other member are read by this.
    private func took(_ messages: [Message], _ sent: Pending?, read: Bool) async {
        await outbox.adopt(messages, sent)
        await db.keep(messages)
        let theirs = messages.filter { $0.senderUid != app.uid }
        if theirs.contains(where: \.suspicious) { warn() }
        await db.clearUnread(uid)
        if read, let last = theirs.map(\.id).max() { untold = last }
        if untold == 0 || !connected { return }
        await site.markRead(userUid, untold)
        untold = 0
    }

    /// As on the site: asked once a visit, and only of a member new there.
    private func warn() {
        if asked { return }
        asked = true
        Task { await attempt({ _ in asked = false }) { suspicious = try await site.isNew(userUid) } }
    }

    func older() {
        if loadingOlder || cached == nil { return }
        loadingOlder = true
        Task {
            defer { loadingOlder = false }
            await attempt(fail) {
                if await db.count(uid) <= window {
                    guard hasMore else { return }
                    _ = try await fetchOlder()
                }
                window += 60
            }
        }
    }

    private func fetchOlder() async throws -> [Message] {
        guard let oldest = await db.oldest(uid) else { return [] }
        let page = try await site.previous(uid, oldest)
        hasMore = page.hasMore
        await db.keep(page.messages)
        return page.messages
    }

    /// Further back until there is some, three pages at a time: a chat may hold thousands of messages without any.
    func olderMedia() async throws {
        for _ in 0..<3 where hasMore {
            if try await fetchOlder().contains(where: { !$0.mediaRef.isEmpty && !$0.deleted }) { return }
        }
    }

    /// The chat's photos and videos, swiped as they stand in it. Those to view once stay out: they open by a tap only.
    func gallery(from m: Message) async -> Viewing? {
        for await all in await db.media(uid) {
            let shown = Array(all.filter { !$0.expiring }.reversed())
            let pages = shown.map { one in MediaPage(preview: one.photoUrl, video: one.video) { [site] in try await site.mediaURL(one) } }
            return Viewing(pages: pages, start: shown.firstIndex { $0.postId == m.postId } ?? 0)
        }
        return nil
    }

    // MARK: Doing

    private func act(_ work: @escaping @MainActor () async throws -> Void) { Task { await attempt(fail, work) } }

    func typed() {
        if presence != .online || now - typingSent < 4000 { return }
        typingSent = now
        Task { await site.typing(userUid) }
    }

    func delete(_ m: Message) {
        act { [self] in
            try await site.delete(userUid, m)
            await db.setDeleted(m.postId)
        }
    }

    /// 0 takes the own one back.
    func react(_ m: Message, _ id: Int) {
        act { [self] in
            let reacts = try await site.react(userUid, m, id)
            await db.setReacts(m.postId, reacts == "0,0" ? "" : reacts)
        }
    }

    func translate(_ m: Message) { act { [self] in translations[m.postId] = try await site.translate(userUid, m) } }

    /// One to view once counts as viewed only when it is on screen.
    func viewed(_ m: Message) {
        guard m.expiring, m.senderUid != app.uid, !m.viewed else { return }
        act { [self] in
            await db.markViewed(m.postId)
            try await site.markViewed(userUid, m)
        }
    }

    func send(_ place: Place) { working { [self] in try await site.sendLocation(uid, to: userUid, place) } }

    func send(album uids: [String], once: Bool) { working { [self] in try await site.sendMedia(uid, to: userUid, uids, expiring: once) } }

    func send(_ file: Upload, once: Bool) {
        working { [self] in
            defer {
                progress = 0
                try? FileManager.default.removeItem(at: file.file)
            }
            let added = try await app.site.albums.add(file) { done in Task { @MainActor in if self.busy { self.progress = done } } }
            try await site.sendMedia(uid, to: userUid, added, expiring: once)
        }
    }

    /// Goes on when the chat is left, and for a while when the app is.
    private func working(_ work: @escaping @MainActor () async throws -> Void) {
        busy = true
        let time = BackgroundTime()
        Task {
            await attempt(fail, work)
            busy = false
            time.end()
            trigger?.yield()
        }
    }
}
