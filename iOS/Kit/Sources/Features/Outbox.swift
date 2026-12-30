import SwiftUI

/// A text, or the voice message file, on its way. `accepted`: the site has it. `postId`: the message it became there, not yet read back from
/// the cache. `since`: the chat's newest message when it was written; what it became is no older.
struct Pending: Equatable, Identifiable {
    let id: Int
    let text: String
    var replyTo: Message?
    var audio: URL?
    var failed = false
    var accepted = false
    var postId: String?
    var at = 0
    var since = 0

    var key: String { "p\(id)" }

    func became(_ m: Message) -> Bool { audio != nil ? !m.audio.isEmpty : m.text == text }

    func message(_ uid: String, _ me: String) -> Message {
        Message(
            id: 0, conversationUid: uid, senderUid: me, date: at, text: audio == nil ? text : "Voice message", type: "text", postId: key,
            quote: replyTo.map { $0.text.nonEmpty ?? $0.kind } ?? ""
        )
    }
}

/// One chat's sending, from the tap to the message the site has: one at a time, on with its thread closed, and there again when reopened.
@MainActor @Observable
final class Outbox {
    /// How often a message is sent again by itself once the connection is back; then it waits for a tap.
    private static let resends = 3

    private(set) var pending: [Pending] = []
    /// Messages sent from here, by post id: the row keys they had while sending.
    @ObservationIgnored private(set) var sentKeys: [String: String] = [:]
    /// The open thread. Without one, nothing here may read messages: that would mark the other's as read.
    @ObservationIgnored weak var thread: ThreadModel?

    private let app: AppModel
    private let uid: String
    private let turn = Turn()
    private var site: SiteChat { app.site.chat }
    private var db: ChatDb { app.db }

    init(_ app: AppModel, _ uid: String) {
        (self.app, self.uid) = (app, uid)
        // What an ended app left behind waits here for a tap.
        Task {
            for await all in await db.unsent() {
                var left: [Pending] = []
                for u in all where u.uid == uid && !pending.contains(where: { $0.id == u.id }) {
                    left.append(Pending(id: u.id, text: u.text, replyTo: await db.message(u.replyTo), failed: true, at: u.at, since: u.since))
                }
                pending = left + pending
                break
            }
        }
    }

    /// Those not among the `cached` messages yet; the others are done, and leave their row's key to their message.
    func open(_ cached: [Message]) -> [Pending] {
        let known = Set(cached.map(\.postId))
        let sent = pending.filter { $0.postId.map(known.contains) ?? false }
        for p in sent { sentKeys[p.postId!] = p.key }
        if !sent.isEmpty { pending.removeAll { p in sent.contains { $0.id == p.id } } }
        return pending
    }

    func send(_ text: String, replyTo: Message?) { deliver(Pending(id: Self.id(), text: text, replyTo: replyTo)) }

    /// From a notification, waited for; false when it stays here, failed.
    func reply(_ text: String) async -> Bool {
        let p = begin(Pending(id: Self.id(), text: text))
        _ = await first(p, look: false)
        return !pending.contains { $0.id == p.id && $0.failed }
    }

    func send(audio file: URL) { deliver(Pending(id: Self.id(), text: "", audio: file)) }

    /// Signed out: nothing goes on.
    func clear() { pending = [] }

    private static func id() -> Int { Int(Date.now.timeIntervalSince1970 * 1_000_000) }

    func retry(_ p: Pending) {
        guard p.failed else { return }
        var p = p
        p.failed = false
        deliver(p, look: true)
    }

    func discard(_ p: Pending) {
        pending.removeAll { $0.id == p.id }
        Task { await settled(p) }
    }

    /// `look`: it was sent before, and may have got there.
    private func deliver(_ new: Pending, look: Bool = false) {
        let begun = begin(new)
        Task {
            guard let p = await first(begun, look: look) else { return }
            // The connection was lost on the way: with the next one it goes by itself, unless sent by a tap or discarded meanwhile.
            for n in 0..<Self.resends {
                try? await Task.sleep(for: .seconds(5 << n))
                for await up in app.site.socket.connected.stream where up { break }
                guard pending.contains(where: { $0.id == p.id && $0.failed }) else { return }
                update(p.id) { $0.failed = false }
                if await turn.run({ await pass(p, look: true) }) { return }
            }
        }
    }

    private func begin(_ new: Pending) -> Pending {
        var p = new
        // Never under what it follows, should this device's clock run behind the site's.
        p.at = max(now, thread?.newestDate ?? 0)
        pending.removeAll { $0.id == p.id }
        pending.append(p)
        return p
    }

    /// Kept on the device, then tried once; what is left to send when the connection failed it.
    private func first(_ new: Pending, look: Bool) async -> Pending? {
        var p = new
        if !look { p.since = max(await db.newestDate(uid) ?? 0, await db.conversation(uid)?.lastDate ?? 0) }
        let kept = p
        update(p.id) { $0.since = kept.since }
        if p.audio == nil { await db.keep(Unsent(id: p.id, uid: uid, text: p.text, replyTo: p.replyTo?.postId ?? "", since: p.since, at: p.at)) }
        return await turn.run { await pass(kept, look: look) } ? nil : p
    }

    /// One try; false when the connection failed it. The site knows no message twice, so one that was sent before is looked for first.
    private func pass(_ p: Pending, look: Bool) async -> Bool {
        // Left at once after the tap, it still goes out.
        let time = BackgroundTime()
        defer { time.end() }
        let alone = !pending.contains(where: \.accepted)
        var failure: String?
        var lost = false
        do {
            var due = true
            if look { due = try await missing(p) }
            if due {
                if let audio = p.audio { try await site.sendAudio(uid, to: partner(), audio) } else { try await site.send(uid, to: partner(), p.text, replyTo: p.replyTo?.postId) }
                update(p.id) { $0.accepted = true }
                await settled(p)
            }
        } catch {
            lost = error is URLError
            failure = error.friendly
        }
        // Read back also after a failure: a timeout can come after the server accepted the message.
        try? await thread?.newer(p)
        await listed(p, any: failure == nil && alone)
        if let failure, unlisted(p) {
            update(p.id) { $0.failed = true }
            thread?.fail(failure)
            return !lost
        }
        // Accepted but not listed yet: it stays as sending, asked for twice more, then found by whatever fetch comes next.
        if thread != nil {
            Task {
                for wait in [1, 4] where unlisted(p) {
                    try? await Task.sleep(for: .seconds(wait))
                    try? await thread?.newer()
                }
            }
        }
        return true
    }

    private func partner() async throws -> String { try must(await db.conversation(uid), "Chat").userUid }

    /// Another fetch may have brought `p` in: `any`, whatever its words are now.
    private func listed(_ p: Pending, any: Bool) async {
        guard unlisted(p), let own = await db.newest(uid, by: app.uid), own.date > p.since, sentKeys[own.postId] == nil, p.became(own) || any else { return }
        became(p, own)
    }

    /// Whether the site surely does not have `p`. In a closed thread the chat's card tells, as long as nothing came in the chat since.
    private func missing(_ p: Pending) async throws -> Bool {
        if let thread {
            try await thread.newer(p)
            await listed(p, any: false)
            return unlisted(p)
        }
        if try await app.chats.latest(uid: uid)?.lastDate ?? 0 > p.since { throw SiteError.refused("Not sent") }
        return true
    }

    /// What the site accepted, and what failed or is `sent` now, which may have got through all the same, learn which of `messages` they became,
    /// before the cache has those: each goes on as the same row. The site may list a message a moment late, so every fetch asks.
    func adopt(_ messages: [Message], _ sent: Pending?) async {
        let waiting = pending.filter { $0.postId == nil && ($0.accepted || $0.failed || $0.id == sent?.id) }
        if waiting.isEmpty { return }
        // The newest first, the accepted before the others.
        let open = waiting.reversed().filter(\.accepted) + waiting.reversed().filter { !$0.accepted }
        var fresh: Set<String> = []
        for m in messages {
            let known = await db.message(m.postId) != nil
            if !known { fresh.insert(m.postId) }
        }
        var own = messages.filter { $0.senderUid == app.uid && sentKeys[$0.postId] == nil }.sorted { $0.date > $1.date }
        func take(_ p: Pending, _ fits: (Message) -> Bool) -> Bool {
            guard let i = own.firstIndex(where: { ($0.date > p.since || $0.date == p.since && fresh.contains($0.postId)) && fits($0) }) else { return false }
            became(p, own.remove(at: i))
            return true
        }
        // By their words first; the site may have changed those, so what is left goes by order.
        for p in open.filter({ !take($0, $0.became) }) where p.accepted { _ = take(p) { _ in true } }
    }

    private func became(_ p: Pending, _ m: Message) {
        update(p.id) { $0.postId = m.postId }
        Task { await settled(p) }
    }

    /// Off this device: the site has it, or it was given up.
    private func settled(_ p: Pending) async {
        await db.forgetUnsent(p.id)
        if let audio = p.audio { try? FileManager.default.removeItem(at: audio) }
    }

    private func update(_ id: Int, _ change: (inout Pending) -> Void) { if let i = pending.firstIndex(where: { $0.id == id }) { change(&pending[i]) } }

    /// Not known yet as a message of the site.
    private func unlisted(_ p: Pending) -> Bool { pending.contains { $0.id == p.id && $0.postId == nil } }
}

/// The time the system still gives what the user began, once the app has left the screen.
@MainActor
final class BackgroundTime {
    private var id = UIBackgroundTaskIdentifier.invalid

    init() { id = UIApplication.shared.beginBackgroundTask { [weak self] in self?.end() } }

    func end() {
        if id == .invalid { return }
        UIApplication.shared.endBackgroundTask(id)
        id = .invalid
    }
}
