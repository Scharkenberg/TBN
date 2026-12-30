import Foundation
import Synchronization

private let cardBatch = 30

private let locationMarkup = Pattern(#"\[position:([\w.\-]+),([\w.\-]+)\s*\]"#)
private let mediaMarkup = Pattern(#"\[(photo|short|video|shortVideo):([\w.\-]+)\s*\|([\w.\-]+)\s*\]"#)
private let audioMarkup = Pattern(#"\[audio:[^|\]]*\|([\w.\-]+)\s*\]"#)
private let lineBreak = Pattern(#"<br\s*/?>"#)
private let quoteLabel = Pattern(#"^(respond(ing)? to|repl(y|ying) to|answer(ing)? to|répon\w* à|antwort auf)\s*:\s*"#, .caseInsensitive)

final class SiteChat: Sendable {
    private let s: Session
    private let socket: Socket
    private let members: SiteMembers
    private let name = Mutex<(uid: String, name: String)?>(nil)

    init(_ session: Session, _ socket: Socket, _ members: SiteMembers) {
        s = session
        self.socket = socket
        self.members = members
    }

    var myUid: String { s.uid.value }

    func heads() async throws -> [ConversationHead] {
        try await s.post("api/chat/get_conversations", ["action": "get_conversations", "order": "date", "keyword": ""]).need("conversations").array.map {
            ConversationHead(
                uid: $0["uid"].string, userUid: $0["other_user_uid"].string, lastMessageUid: $0["lastMessageUid"].string,
                lastSenderUid: $0["lastMessageSenderUid"].string, lastDate: serverTime($0["lastMessageDate"].string), unread: $0["notifications"].int,
                online: $0["is_online"].int == 1, lastSeen: serverTime($0["last_connection"].string),
                rank: Rank(moderator: $0["is_moderator"].int == 1, boosted: $0["is_boosted"].int == 1)
            )
        }
    }

    /// Batches fetched side by side; the results keep the heads' order.
    func cards(_ heads: [ConversationHead]) async throws -> [Conversation] {
        let batches = heads.filter { !$0.lastMessageUid.isEmpty }.chunked(cardBatch).map { ($0, true) } + heads.filter(\.lastMessageUid.isEmpty).chunked(cardBatch).map { ($0, false) }
        return try await batches.concurrently { batch, begun in try await begun ? self.cardsOf(batch) : self.withoutMessages(batch) }.flatMap { $0 }
    }

    /// A chat without messages has no card on the site: who it is with comes from the member's own.
    private func withoutMessages(_ batch: [ConversationHead]) async throws -> [Conversation] {
        let people = try await members.cards(batch.map(\.userUid), keep: false)
        return batch.compactMap { h in
            people.first { $0.uid == h.userUid }.map {
                Conversation(uid: h.uid, userUid: h.userUid, name: $0.name, age: $0.age, avatar: $0.avatar, lastDate: h.lastDate, unread: h.unread, online: h.online, lastSeen: h.lastSeen, rank: h.rank)
            }
        }
    }

    private func cardsOf(_ batch: [ConversationHead]) async throws -> [Conversation] {
        let byUid = Dictionary(batch.map { ($0.uid, $0) }) { a, _ in a }
        return try await s.post("api/chat/get_conversations_cards", [
            "action": "get_conversations_cards", "uids": batch.map(\.uid), "users_uids": batch.map(\.userUid), "messages_uids": batch.map(\.lastMessageUid),
            "notifications": batch.map(\.unread), "sender_uids": batch.map(\.lastSenderUid),
        ]).need("cards").array.compactMap { card in
            guard let h = byUid[card["uid"].string], var c = Self.card(card["html"].string) else { return nil }
            c.lastMessageUid = h.lastMessageUid
            c.rank = h.rank
            return c
        }
    }

    /// One chat as it is now, by its member or its own uid; nil without messages. Under 1 KB, where `heads` is the whole list.
    func card(userUid: String = "", uid: String = "") async throws -> Conversation? {
        Self.card(try await s.post("api/chat/get_conversations_card", ["action": "chat_get_discutions_card", "uid": uid, "user_uid": userUid])["card_html"].string)
    }

    /// The card names the last message by its date only, which here stands for its uid: all that asks is whether there is one.
    private static func card(_ html: String) -> Conversation? {
        guard let e = HTML(html).first(".di_card") else { return nil }
        let receipt = e.first(".dic_read_infos")
        let date = e.attr("data-lastMessageDate")
        return Conversation(
            uid: e.attr("data-uid"),
            userUid: e.attr("data-user-uid"),
            name: e.all(".pseudo").label,
            age: e.all(".age").text,
            avatar: backgroundURL(e.all(".dic_avatar").attr("style")),
            preview: (e.first(".dic_message")?.text { $0.hasClass("dic_read_infos") ? "" : $0.smileyCode } ?? "").unescaped,
            lastMessageUid: date,
            lastDate: serverTime(date),
            unread: Int(e.all(".dic_notifs").text) ?? 0,
            online: e.hasClass("online"),
            lastFromMe: e.hasClass("self"),
            lastRead: receipt.map { !$0.hasClass("not_read") } ?? false,
            flash: e.first(".dic_message .m_type_flash") != nil,
            lastSeen: serverTime(e.attr("data-lastConnection")),
            favorite: e.hasClass("is_favorite")
        )
    }

    private static func message(_ m: JSON, _ conversationUid: String) -> Message {
        let raw = m["message"].string
        // Most messages carry no markup of the site's at all.
        let marked = raw.contains("[")
        let media = marked ? mediaMarkup.first(in: raw) : nil
        let location = marked ? locationMarkup.first(in: raw) : nil
        let audio = marked ? audioMarkup.first(in: raw) : nil
        let bare = marked ? audioMarkup.replace(in: locationMarkup.replace(in: mediaMarkup.replace(in: raw))) : raw
        let body = HTML(lineBreak.replace(in: bare, with: "\n"))
        // The site writes its own label into the quote ("Respond to :"); the app shows who is quoted instead.
        let quote = quoteLabel.replace(in: (body.first("q")?.wholeText() ?? "").trimmed).trimmed
        let kind = media?[1] ?? ""
        let (reacts, readDate, read) = (m["reacts"].string, m["read_date"].string, m["read"].int == 1)
        return Message(
            id: m["id"].int, conversationUid: conversationUid, senderUid: m["user_uid"].string, date: serverTime(m["date"].string),
            text: body.wholeText { $0.tag == "q" ? "" : nil }.trimmed, type: m["type"].string, read: read, postId: m["post_id"].string,
            photoUrl: m["photo_url"].string, quote: quote, deleted: m["deleted"].int == 1,
            mediaRef: media.map { "\($0[2])|\($0[3])" } ?? "",
            video: kind == "video" || kind == "shortVideo",
            expiring: kind == "short" || kind == "shortVideo",
            viewed: m["status"].string == "read",
            audio: audio.map { "\(site)/files/chat_audio_messages/\($0[1]).mp3" } ?? "",
            reacts: reacts == "0,0" ? "" : reacts,
            location: location.map { "\($0[1]),\($0[2])" } ?? "",
            readAt: read ? serverTime(readDate) : 0,
            live: m["is_live"].int == 1,
            suspicious: m["suspicious"].int == 1
        )
    }

    private func page(_ path: String, _ uid: String, _ fields: Fields) async throws -> MessagePage {
        let r = try await s.way.first { try await s.post(path, fields) }
        let presence: Presence = switch r["other_user_status"].string {
        case "online": .online
        case "24h_online": .recent
        default: .offline
        }
        return MessagePage(messages: try r.need("messages_list").array.map { Self.message($0, uid) }, hasMore: r["haveMoreMessage"].int == 1, presence: presence)
    }

    func base(_ uid: String) async throws -> MessagePage { try await page("api/chat/load_base_messages", uid, ["uid": uid, "base": 1]) }

    func previous(_ uid: String, _ oldest: Message) async throws -> MessagePage {
        try await page("api/chat/load_previous_messages", uid, ["uid": uid, "previous": 1, "last_message_id": oldest.id, "last_message_post_id": oldest.postId])
    }

    func newer(_ uid: String, _ newest: Message) async throws -> [Message] {
        try await page("api/chat/load_new_messages", uid, ["uid": uid, "new": 1, "last_message_id": newest.id]).messages
    }

    func send(_ uid: String, to userUid: String, _ text: String, replyTo: String? = nil) async throws {
        let message = replyTo.map { "[q=\($0)]\(text)" } ?? text
        do {
            try await s.way.first { try await s.post("api/chat/send_message", ["uid": uid, "message": message, "type": "text", "post_id": 0]) }.done()
        } catch let e as URLError {
            // The site may have taken it all the same: the list looks.
            socket.touched.send(userUid)
            throw e
        }
        await socket.notify(userUid, .message)
    }

    func sendMedia(_ uid: String, to userUid: String, _ mediaUids: [String], expiring: Bool) async throws {
        try await s.post("api/chat/send_medias", ["uid": uid, "isShorts": expiring ? 1 : 0, "medias": mediaUids]).done()
        await socket.notify(userUid, .message)
    }

    func mediaURL(_ m: Message) async throws -> String {
        let id = m.mediaRef.after("|")
        if m.video { return try await s.videoSource(id) }
        let file = id.hasPrefix("9kojin7-") ? id.afterLast("-") : id.hasPrefix("mdm55555mdm") ? id.afterLast("_") : id
        let html = try await s.get(
            "version5/popins/user_galerie.php?conversation_uid=\(m.conversationUid)&file_id=\(m.postId)&files_uids=\(file)"
                + "&shorts=\(m.expiring ? 1 : 0)&ids=\(m.postId)&self=\(m.senderUid == myUid ? 1 : 0)"
        )
        return try need(HTML(html).first("[data-post_id=\(m.postId)][data-filePath]"), "Photo").attr("data-filePath")
    }

    /// Tells the sender a view-once item was opened.
    func markViewed(_ userUid: String, _ m: Message) async throws {
        // Kept by the site first: told of it, the sender's page reads the message again.
        try await s.post("api/chat/set_short_read", ["conversation_uid": m.conversationUid, "post_id": m.postId])
        await socket.notify(userUid, .shortRead, .object(["post_id": .string(m.postId)]))
    }

    func delete(_ userUid: String, _ m: Message) async throws {
        let folder = m.photoUrl.after("chat-photo/").before("/")
        let uri = folder.before("_") + (folder.contains("_") ? "/" + folder.after("_") : "")
        try await s.post("api/chat/delete_message", ["post_id": m.postId, "uid": m.conversationUid, "uri": uri]).done()
        await socket.notify(userUid, .deleted)
    }

    func archive(_ uid: String) async throws {
        try await s.post("actions.php", ["action": "conversation_archive", "uid": uid]).done()
    }

    /// The uid of the chat with a member, new or not.
    func open(with userUid: String) async throws -> String {
        let html = try await s.way.first { try await s.get("version5/chat_conversation.php?overlay&vars=0|\(userUid)") }
        return try need(HTML(html).first("form.chat_conversation_form"), "Chat").attr("data-uid")
    }

    /// Whether the site counts the member as new here.
    func isNew(_ userUid: String) async throws -> Bool {
        HTML(try await s.get("version5/chat_conversation.php?overlay&vars=0|\(userUid)", until: "other_user_new")).all(".other_user_new").text == "1"
    }

    /// `active` false: a background check, not counted as activity.
    func unread(active: Bool) async throws -> Unread {
        let r = try await s.status(first: false, active: active)
        return Unread(
            visits: r["visits_notify"].int,
            chats: r["conversations"].array.map { UnreadChat(uid: $0["uid"].string, userUid: $0["other_user_uid"].string, n: $0["notifications"].int, lastDate: serverTime($0["lastMessage_date"].string)) },
            comments: r["comments_notify"].int, videoComments: r["videos_comments_notify"].int
        )
    }

    /// `id` 0 takes the reaction back; answers the new reacts.
    func react(_ userUid: String, _ m: Message, _ id: Int) async throws -> String {
        let me = try await myName()
        let reacts = try await s.post("actions.php", ["action": "chat_sendReact", "post_id": m.postId, "react_id": id, "conv_uid": m.conversationUid]).done()["newReacts"].string
        await socket.notify(userUid, .react, .object([
            "post_id": .string(m.postId), "react_id": .int(id), "conv_uid": .string(m.conversationUid), "newReacts": .string(reacts), "other_user_pseudo": .string(me),
            "destination": .string(m.senderUid == myUid ? "self" : "other"), "type": .string(m.mediaRef.isEmpty ? "message" : m.video ? "video" : "photo"),
        ]))
        return reacts
    }

    /// The other member's page names who reacted by it; read once per account.
    private func myName() async throws -> String {
        let uid = myUid
        if let known = name.withLock({ $0 }), known.uid == uid { return known.name }
        let mine = try await members.card(uid).name
        name.withLock { $0 = (uid, mine) }
        return mine
    }

    /// Of an own message the other member is shown it too.
    func translate(_ userUid: String, _ m: Message) async throws -> String {
        let own = m.senderUid == myUid
        let text = try await s.post("actions.php", ["action": "translate", "post_id": m.postId, "uid": m.conversationUid, "mess": m.text, "self": own ? 1 : 0])["translation"].string
        if own, !text.isEmpty, text != m.text {
            await socket.notify(userUid, .translation, .object(["conv_uid": .string(m.conversationUid), "post_id": .string(m.postId), "translation": .string(text)]))
        }
        return text
    }

    /// Quick replies.
    func predefined() async throws -> [Choice] {
        try await s.post("actions.php", ["action": "getPredefMessages"]).need("messages").array.map { Choice(id: $0["id"].string, label: HTML($0["texte"].string).text) }
    }

    func usePredefined(_ id: String, _ userUid: String) async throws -> String {
        HTML(try await s.post("actions.php", ["action": "usePredefMessage", "id": id, "user_uid": userUid])["message_html"].string).text
    }

    func sendLocation(_ uid: String, to userUid: String, _ at: Place) async throws {
        try await s.post("api/chat/send_position", ["uid": uid, "lat": at.lat, "lng": at.lng]).done()
        await socket.notify(userUid, .message)
    }

    /// The MP3 is the request body; then a message names it.
    func sendAudio(_ uid: String, to userUid: String, _ file: URL) async throws {
        let r = try await s.way.first { try await s.post("api/chat/recordAudioMessage?uid=\(uid)", file: file, type: "audio/mpeg") }.done()
        try await send(uid, to: userUid, "[audio:\(uid)|\(r["file_uid"].string)]")
    }

    func typing(_ userUid: String) async { await socket.notify(userUid, .writing) }

    func markRead(_ userUid: String, _ lastMessageId: Int) async { await socket.notify(userUid, .read, .object(["last_message_id": .int(lastMessageId)])) }

    /// Someone blocked or unblocked the user: the site reads its list again.
    func refreshBlocked() async throws { try await s.post("api/users/refresh_blocked", ["action": "refreshBlockedUsers"]) }
}

private extension HTML {
    /// The site draws smileys as <span class="smiley smileyN">; back to the [e:N] the message holds.
    var smileyCode: String? { hasClass("smiley") ? classes.first { $0.count > 6 && $0.hasPrefix("smiley") }.map { "[e:\($0.dropFirst(6))]" } : nil }
}

extension String {
    var trimmed: String { trimmingCharacters(in: .whitespacesAndNewlines) }
}

extension Array {
    func chunked(_ n: Int) -> [[Element]] { stride(from: 0, to: count, by: n).map { Array(self[$0..<Swift.min($0 + n, count)]) } }
}

extension Array where Element: Sendable {
    /// `work` on all at once (or `limit` at a time), the results in this order.
    func concurrently<T: Sendable>(limit: Int = .max, _ work: @escaping @Sendable (Element) async throws -> T) async throws -> [T] {
        try await withThrowingTaskGroup(of: (Int, T).self) { group in
            var results = [T?](repeating: nil, count: count)
            var next = 0
            func add() {
                guard next < count else { return }
                let (i, element) = (next, self[next])
                group.addTask { (i, try await work(element)) }
                next += 1
            }
            for _ in 0..<Swift.min(limit, count) { add() }
            while let (i, result) = try await group.next() {
                results[i] = result
                add()
            }
            return results.map { $0! }
        }
    }
}
