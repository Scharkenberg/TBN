struct ConversationHead: Sendable, Equatable {
    let uid: String
    let userUid: String
    let lastMessageUid: String
    let lastSenderUid: String
    let lastDate: Int
    let unread: Int
    let online: Bool
    /// When the other member was last online, exact; 0 when unknown.
    let lastSeen: Int
    let rank: Rank
}

/// Also the chat cache's row.
struct Conversation: Sendable, Equatable, Identifiable {
    let uid: String
    let userUid: String
    var name = ""
    var age = ""
    var avatar = ""
    var preview = ""
    var lastMessageUid = ""
    var lastDate = 0
    var unread = 0
    var online = false
    var lastFromMe = false
    var lastRead = false
    var flash = false
    var lastSeen = 0
    var favorite = false
    /// Only the whole list tells it.
    var rank = Rank.none
    var id: String { uid }
}

enum Rank: Int, Sendable {
    case none, boosted, moderator

    init(moderator: Bool, boosted: Bool) { self = moderator ? .moderator : boosted ? .boosted : .none }
}

struct Message: Sendable, Equatable {
    /// The site's own number, which repeats between chats: `postId` is the key.
    let id: Int
    let conversationUid: String
    let senderUid: String
    let date: Int
    var text = ""
    var type = ""
    var read = false
    let postId: String
    var photoUrl = ""
    var quote = ""
    var deleted = false
    var mediaRef = ""
    var video = false
    var expiring = false
    var viewed = false
    var audio = ""
    /// "sender,receiver" reaction ids, 0 = none.
    var reacts = ""
    /// "lat,lng"
    var location = ""
    /// When the other member read it; 0 when not, or not told.
    var readAt = 0
    /// Taken with the camera as it was sent.
    var live = false
    /// The site's filter finds it dubious.
    var suspicious = false

    var webcam: Bool { text == webcamRequest || type == "webcam_request" }

    /// What it is when it is not plain text: one wording for the thread, the notifications and the preview; "" for text.
    var kind: String {
        if deleted { "Message deleted" }
        else if !audio.isEmpty { "Voice message" }
        else if !location.isEmpty { "Location" }
        else if expiring { video ? "View-once video" : "View-once photo" }
        else if !mediaRef.isEmpty { video ? "Video" : "Photo" }
        else { "" }
    }

    /// One line wherever it is not shown whole.
    var summary: String { kind.nonEmpty ?? text.smileysAsText }

    func reaction(own: Bool) -> Int {
        let ids = reacts.split(separator: ",")
        return ids.count == 2 ? Int(ids[own ? 0 : 1]) ?? 0 : 0
    }
}

/// The site's own words for it. Its webcam chat itself is switched off, so a request is a message like any other.
let webcamRequest = "I would like to discuss with you on the webcam"

/// The site's eight reactions; the id is the place, from 1.
let reactions = ["🔥", "🍆", "💦", "👅", "🤤", "😱", "🍑", "👍"]

struct MessagePage: Sendable {
    let messages: [Message]
    let hasMore: Bool
    let presence: Presence
}

/// `reacts`, `translation`: the new ones of `postId`.
struct ChatEvent: Sendable {
    /// `notificationsUpdated.type` on the socket.
    enum Kind: String, Sendable {
        case message = "chat_message_sent", flash = "flash_sent", deleted = "chat_message_deleted", read = "chat_read"
        case writing = "chat_writing", shortRead = "chat_short_read", react = "chat_new_react", translation = "chat_new_translation"
        case blocked, unblocked, visit, comment = "comment_sent", videoComment = "video_comment_sent"
    }

    let kind: Kind
    let userUid: String
    var lastMessageId = 0
    var postId = ""
    var reacts = ""
    var translation = ""
}

struct UnreadChat: Sendable {
    let uid: String
    let userUid: String
    let n: Int
    let lastDate: Int
}

/// `chats`: every one with something unread.
struct Unread: Sendable {
    let visits: Int
    let chats: [UnreadChat]
    let comments: Int
    let videoComments: Int
}

extension String {
    /// Where a picture cannot be shown: each smiley as one emoji.
    var smileysAsText: String { contains("[e:") ? replacing(/\[e:(\w+)\s*\]/, with: "🙂") : self }

    /// Shown large then, as on the site.
    var onlySmileys: Bool { contains("[e:") && replacing(/\[e:(\w+)\s*\]/, with: "").trimmed.isEmpty }
}
