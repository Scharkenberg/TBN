import Foundation

/// A chat partner's city from their member card ("" without one), and when it was read.
struct PlaceRow: Sendable {
    let userUid: String
    let city: String
    let at: Int
}

/// A written message on its way, kept until the site has it: neither a closed chat nor the end of the app loses it. `since`: the newest
/// message there was as it was written, to find it again among the site's.
struct Unsent: Sendable, Equatable {
    let id: Int
    let uid: String
    let text: String
    let replyTo: String
    let since: Int
    let at: Int
}

/// The chat cache, which is also the chat list at a cold start.
actor ChatDb {
    private enum Table { case conversations, messages, socials, unsent }

    private struct Watch {
        let table: Table
        let run: (isolated ChatDb) -> Void
    }

    private let db: SQLite
    private var watches: [UUID: Watch] = [:]

    /// Beside the app's own files, not in the caches the system may empty: the list is what a cold start shows.
    static let file = URL.applicationSupportDirectory.appending(path: "chat.db")

    private static let version = 1
    private static let schema = """
        CREATE TABLE conversation (uid TEXT PRIMARY KEY, userUid TEXT, name TEXT, age TEXT, avatar TEXT, preview TEXT, lastMessageUid TEXT, lastDate INTEGER,
            unread INTEGER, online INTEGER, lastFromMe INTEGER, lastRead INTEGER, flash INTEGER, lastSeen INTEGER, favorite INTEGER, rank INTEGER) WITHOUT ROWID;
        CREATE TABLE message (id INTEGER, conversationUid TEXT, senderUid TEXT, date INTEGER, text TEXT, type TEXT, read INTEGER, postId TEXT PRIMARY KEY,
            photoUrl TEXT, quote TEXT, deleted INTEGER, mediaRef TEXT, video INTEGER, expiring INTEGER, viewed INTEGER, audio TEXT, reacts TEXT, location TEXT,
            readAt INTEGER, live INTEGER, suspicious INTEGER) WITHOUT ROWID;
        CREATE INDEX messageById ON message (conversationUid, id);
        CREATE INDEX messageByDate ON message (conversationUid, date);
        CREATE TABLE opened (uid TEXT PRIMARY KEY, at INTEGER) WITHOUT ROWID;
        CREATE TABLE place (userUid TEXT PRIMARY KEY, city TEXT, at INTEGER) WITHOUT ROWID;
        CREATE TABLE social (userUid TEXT, network TEXT, name TEXT, url TEXT, PRIMARY KEY (userUid, network)) WITHOUT ROWID;
        CREATE TABLE unsent (id INTEGER PRIMARY KEY, uid TEXT, text TEXT, replyTo TEXT, since INTEGER, at INTEGER);
        """

    init() throws {
        try? FileManager.default.createDirectory(at: .applicationSupportDirectory, withIntermediateDirectories: true)
        db = try SQLite(Self.file)
        try db.script("PRAGMA journal_mode = WAL; PRAGMA synchronous = NORMAL;")
        if db.first("PRAGMA user_version") != Self.version { try db.script("BEGIN; \(Self.schema) PRAGMA user_version = \(Self.version); COMMIT;") }
    }

    // MARK: Watching

    /// What `read` gives now and after every change to its table, when it differs.
    private func watch<T: Equatable & Sendable>(_ table: Table, _ read: @escaping @Sendable (SQLite) -> T) -> AsyncStream<T> {
        let (stream, continuation) = AsyncStream.makeStream(of: T.self, bufferingPolicy: .bufferingNewest(1))
        let id = UUID()
        var last = read(db)
        continuation.yield(last)
        watches[id] = Watch(table: table) { me in
            let new = read(me.db)
            if new == last { return }
            last = new
            continuation.yield(new)
        }
        continuation.onTermination = { [weak self] _ in Task { await self?.unwatch(id) } }
        return stream
    }

    private func unwatch(_ id: UUID) { watches[id] = nil }

    private func changed(_ tables: Table...) {
        for w in watches.values where tables.contains(w.table) { w.run(self) }
    }

    private func write(_ table: Table, _ sql: String, _ values: any Column...) {
        if db.run(sql, values) > 0 { changed(table) }
    }

    // MARK: Conversations

    private static let conversationColumns = "uid, userUid, name, age, avatar, preview, lastMessageUid, lastDate, unread, online, lastFromMe, lastRead, flash, lastSeen, favorite, rank"

    private static func conversation(_ r: inout Row) -> Conversation {
        Conversation(
            uid: r.next(), userUid: r.next(), name: r.next(), age: r.next(), avatar: r.next(), preview: r.next(), lastMessageUid: r.next(), lastDate: r.next(),
            unread: r.next(), online: r.next(), lastFromMe: r.next(), lastRead: r.next(), flash: r.next(), lastSeen: r.next(), favorite: r.next(),
            rank: Rank(rawValue: r.next()) ?? .none
        )
    }

    /// The list; a chat opened but never written in is not in it.
    func conversations() -> AsyncStream<[Conversation]> {
        watch(.conversations) {
            $0.rows("SELECT \(Self.conversationColumns) FROM conversation WHERE lastMessageUid != '' ORDER BY lastDate DESC", read: Self.conversation)
        }
    }

    func conversationStream(_ uid: String) -> AsyncStream<Conversation?> {
        watch(.conversations) { $0.rows("SELECT \(Self.conversationColumns) FROM conversation WHERE uid = ?", uid, read: Self.conversation).first }
    }

    func unreadTotal() -> AsyncStream<Int> { watch(.conversations) { $0.first("SELECT SUM(unread) FROM conversation") ?? 0 } }

    func all() -> [Conversation] { db.rows("SELECT \(Self.conversationColumns) FROM conversation", read: Self.conversation) }

    func conversation(_ uid: String) -> Conversation? {
        db.rows("SELECT \(Self.conversationColumns) FROM conversation WHERE uid = ?", uid, read: Self.conversation).first
    }

    func conversation(with userUid: String) -> Conversation? {
        db.rows("SELECT \(Self.conversationColumns) FROM conversation WHERE userUid = ?", userUid, read: Self.conversation).first
    }

    func keep(_ all: [Conversation]) {
        db.together {
            for c in all {
                db.run(
                    "INSERT OR REPLACE INTO conversation (\(Self.conversationColumns)) VALUES (?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?)",
                    c.uid, c.userUid, c.name, c.age, c.avatar, c.preview, c.lastMessageUid, c.lastDate, c.unread, c.online, c.lastFromMe, c.lastRead, c.flash, c.lastSeen,
                    c.favorite, c.rank.rawValue
                )
            }
        }
        changed(.conversations)
    }

    // Every UPDATE matches only rows it changes: an unchanged write would run every watching query again.

    func update(_ heads: [ConversationHead]) {
        var n = 0
        db.together {
            for h in heads {
                n += db.run(
                    """
                    UPDATE conversation SET unread = ?1, online = ?2, lastDate = ?3, lastSeen = ?4, rank = ?5 WHERE uid = ?6
                    AND (unread != ?1 OR online != ?2 OR lastDate != ?3 OR lastSeen != ?4 OR rank != ?5)
                    """, h.unread, h.online, h.lastDate, h.lastSeen, h.rank.rawValue, h.uid
                )
            }
        }
        if n > 0 { changed(.conversations) }
    }

    func setFavorite(_ userUid: String, _ on: Bool) { write(.conversations, "UPDATE conversation SET favorite = ?1 WHERE userUid = ?2 AND favorite != ?1", on, userUid) }

    func clearUnread(_ uid: String) { write(.conversations, "UPDATE conversation SET unread = 0 WHERE uid = ? AND unread != 0", uid) }

    func markListRead(_ userUid: String) { write(.conversations, "UPDATE conversation SET lastRead = 1 WHERE userUid = ? AND lastRead = 0", userUid) }

    func delete(_ uids: [String]) {
        db.together {
            for uid in uids {
                db.run("DELETE FROM conversation WHERE uid = ?", uid)
                db.run("DELETE FROM message WHERE conversationUid = ?", uid)
                db.run("DELETE FROM opened WHERE uid = ?", uid)
                db.run("DELETE FROM unsent WHERE uid = ?", uid)
            }
        }
        changed(.conversations, .messages, .unsent)
    }

    func opened(_ uid: String) { db.run("INSERT OR REPLACE INTO opened (uid, at) VALUES (?,?)", uid, now) }

    // MARK: Messages

    private static let messageColumns =
        "id, conversationUid, senderUid, date, text, type, read, postId, photoUrl, quote, deleted, mediaRef, video, expiring, viewed, audio, reacts, location, readAt, live, suspicious"

    /// Server copies never lower a local "viewed".
    private static let keepMessage = "INSERT INTO message (\(messageColumns)) VALUES (?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?) ON CONFLICT (postId) DO UPDATE SET "
        + messageColumns.components(separatedBy: ", ").filter { $0 != "postId" }.map { $0 == "viewed" ? "viewed = MAX(viewed, excluded.viewed)" : "\($0) = excluded.\($0)" }
        .joined(separator: ", ")

    private static func message(_ r: inout Row) -> Message {
        Message(
            id: r.next(), conversationUid: r.next(), senderUid: r.next(), date: r.next(), text: r.next(), type: r.next(), read: r.next(), postId: r.next(),
            photoUrl: r.next(), quote: r.next(), deleted: r.next(), mediaRef: r.next(), video: r.next(), expiring: r.next(), viewed: r.next(), audio: r.next(),
            reacts: r.next(), location: r.next(), readAt: r.next(), live: r.next(), suspicious: r.next()
        )
    }

    /// Shown by time: ids do not always grow with it (some threads run backwards by id), which put them upside down.
    /// `newest` and `oldest` go by id: they are what the site pages from.
    func messages(_ uid: String, limit: Int) -> AsyncStream<[Message]> {
        watch(.messages) { $0.rows("SELECT \(Self.messageColumns) FROM message WHERE conversationUid = ? ORDER BY date DESC, id DESC LIMIT ?", uid, limit, read: Self.message) }
    }

    func media(_ uid: String) -> [Message] {
        db.rows("SELECT \(Self.messageColumns) FROM message WHERE conversationUid = ? AND mediaRef != '' AND deleted = 0 ORDER BY date DESC, id DESC", uid, read: Self.message)
    }

    func count(_ uid: String) -> Int { db.first("SELECT COUNT(*) FROM message WHERE conversationUid = ?", uid) ?? 0 }

    func newestDate(_ uid: String) -> Int? { db.first("SELECT MAX(date) FROM message WHERE conversationUid = ?", uid) }

    func newest(_ uid: String) -> Message? {
        db.rows("SELECT \(Self.messageColumns) FROM message WHERE conversationUid = ? ORDER BY id DESC LIMIT 1", uid, read: Self.message).first
    }

    func newest(_ uid: String, by sender: String) -> Message? {
        db.rows("SELECT \(Self.messageColumns) FROM message WHERE conversationUid = ? AND senderUid = ? ORDER BY date DESC, id DESC LIMIT 1", uid, sender, read: Self.message).first
    }

    func oldest(_ uid: String) -> Message? {
        db.rows("SELECT \(Self.messageColumns) FROM message WHERE conversationUid = ? ORDER BY id LIMIT 1", uid, read: Self.message).first
    }

    func message(_ postId: String) -> Message? { db.rows("SELECT \(Self.messageColumns) FROM message WHERE postId = ?", postId, read: Self.message).first }

    func keep(_ all: [Message]) {
        if all.isEmpty { return }
        db.together {
            for m in all {
                db.run(
                    Self.keepMessage, m.id, m.conversationUid, m.senderUid, m.date, m.text, m.type, m.read, m.postId, m.photoUrl, m.quote, m.deleted, m.mediaRef, m.video,
                    m.expiring, m.viewed, m.audio, m.reacts, m.location, m.readAt, m.live, m.suspicious
                )
            }
        }
        changed(.messages)
    }

    func markRead(_ uid: String, by sender: String, upTo id: Int, at: Int) {
        write(.messages, "UPDATE message SET read = 1, readAt = ? WHERE conversationUid = ? AND senderUid = ? AND id <= ? AND read = 0", at, uid, sender, id)
    }

    func markViewed(_ postId: String) { write(.messages, "UPDATE message SET viewed = 1 WHERE postId = ? AND viewed = 0", postId) }

    func setDeleted(_ postId: String) { write(.messages, "UPDATE message SET deleted = 1 WHERE postId = ? AND deleted = 0", postId) }

    func setReacts(_ postId: String, _ reacts: String) { write(.messages, "UPDATE message SET reacts = ?1 WHERE postId = ?2 AND reacts != ?1", reacts, postId) }

    func deleteOlder(_ uid: String, than date: Int) { write(.messages, "DELETE FROM message WHERE conversationUid = ? AND date < ?", uid, date) }

    func deleteMessages(_ uid: String) { write(.messages, "DELETE FROM message WHERE conversationUid = ?", uid) }

    /// Threads kept with censored pictures (one to view once always is): read again whole on opening.
    func deleteCensored() {
        write(.messages, "DELETE FROM message WHERE conversationUid IN (SELECT conversationUid FROM message WHERE photoUrl LIKE '%/censored.%' AND expiring = 0)")
    }

    /// Drops cached messages of threads not opened since `date`; the conversation list stays.
    func pruneMessages(notOpenedSince date: Int) {
        write(.messages, "DELETE FROM message WHERE conversationUid NOT IN (SELECT uid FROM opened WHERE at >= ?)", date)
    }

    // MARK: On their way

    func unsent() -> AsyncStream<[Unsent]> {
        watch(.unsent) {
            $0.rows("SELECT id, uid, text, replyTo, since, at FROM unsent ORDER BY id") { Unsent(id: $0.next(), uid: $0.next(), text: $0.next(), replyTo: $0.next(), since: $0.next(), at: $0.next()) }
        }
    }

    func keep(_ u: Unsent) { write(.unsent, "INSERT OR REPLACE INTO unsent (id, uid, text, replyTo, since, at) VALUES (?,?,?,?,?,?)", u.id, u.uid, u.text, u.replyTo, u.since, u.at) }

    func forgetUnsent(_ id: Int) { write(.unsent, "DELETE FROM unsent WHERE id = ?", id) }

    // MARK: Members

    func places() -> [PlaceRow] { db.rows("SELECT userUid, city, at FROM place") { PlaceRow(userUid: $0.next(), city: $0.next(), at: $0.next()) } }

    func keep(_ places: [PlaceRow]) {
        db.together { for p in places { db.run("INSERT OR REPLACE INTO place (userUid, city, at) VALUES (?,?,?)", p.userUid, p.city, p.at) } }
    }

    /// The linked accounts of every member whose profile was opened.
    func socials() -> AsyncStream<[String: [Social]]> {
        watch(.socials) {
            let rows = $0.rows("SELECT userUid, network, name, url FROM social") { r -> (String, Social)? in
                let (uid, network, name, url): (String, String, String, String) = (r.next(), r.next(), r.next(), r.next())
                return Social.Network(rawValue: network).map { (uid, Social(network: $0, name: name, url: url)) }
            }
            return Dictionary(grouping: rows.compactMap(\.self)) { $0.0 }.mapValues { $0.map(\.1) }
        }
    }

    func keepSocials(_ userUid: String, _ socials: [Social]) {
        db.together {
            db.run("DELETE FROM social WHERE userUid = ?", userUid)
            for s in socials { db.run("INSERT INTO social (userUid, network, name, url) VALUES (?,?,?,?)", userUid, s.network.rawValue, s.name, s.url) }
        }
        changed(.socials)
    }

    /// Signed out: nothing stays.
    func clear() throws {
        try db.script("DELETE FROM conversation; DELETE FROM message; DELETE FROM opened; DELETE FROM place; DELETE FROM social; DELETE FROM unsent; PRAGMA wal_checkpoint(TRUNCATE); VACUUM;")
        changed(.conversations, .messages, .socials, .unsent)
    }
}
