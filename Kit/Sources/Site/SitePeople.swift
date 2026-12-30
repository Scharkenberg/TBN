import Synchronization

final class SitePeople: Sendable {
    private let s: Session
    private let socket: Socket
    private let moments: Moments
    /// The last list of each kind this session: shown at once when the list opens again.
    let shown = Mutex<[ListKind: [Listed]]>([:])

    init(_ session: Session, _ socket: Socket, _ moments: Moments) {
        s = session
        self.socket = socket
        self.moments = moments
    }

    func ids(_ kind: ListKind) async throws -> [String] {
        switch kind {
        case .visits:
            try await s.post("api/notify/get_list", ["action": "notify_get_list", "type": "visits", "only_online": 0]).need("items_list").array.map(\.string)
        case .blocked: try await s.listIds("blacklist", "to")
        }
    }

    func cards(_ kind: ListKind, _ ids: [String]) async throws -> [Listed] {
        let r = switch kind {
        case .visits: try await s.post("api/notify/get_cards", ["action": "notify_get_cards", "type": "visits", "ids": ids])
        case .blocked: try await s.post("actions.php", ["action": "v5_favoritesDisplay_cards", "type": "blacklist", "filter": "to", "uids": ids])
        }
        return HTML(r["html"].string).all(".notify_card").map {
            Listed(
                id: $0.attr("data-id"),
                uid: $0.attr("data-user-uid"),
                name: $0.all(".uc_name .pseudo").label,
                age: $0.all(".uc_name .age").text,
                avatar: backgroundURL($0.all(".ac_avatar").attr("style")),
                city: $0.all(".uc_city").text,
                presence: $0.presence,
                at: moments.at("visit" + $0.attr("data-id"), $0.all(".ac_published_date").text),
                unread: $0.hasClass("unread")
            )
        }
    }

    func remove(_ kind: ListKind, _ item: Listed) async throws {
        switch kind {
        case .visits: try await s.post("actions.php", ["action": "notify_remove_item", "type": "visits", "id": item.id]).done()
        case .blocked:
            try await s.post("actions.php", ["action": "user_deblacklist", "uid": item.uid]).done()
            await socket.notify(item.uid, .unblocked)
        }
    }

    /// Every visit counted as seen, as the site's "read all": its unread count back to zero.
    func markVisitsSeen() async throws { try await s.post("actions.php", ["action": "notify_read_all", "type": "visits"]).done() }
}
