enum ListKind: String, Sendable, Hashable { case visits = "Visits", blocked = "Blocklist" }

struct Listed: Sendable, Equatable, Identifiable {
    let id: String
    let uid: String
    let name: String
    let age: String
    let avatar: String
    let city: String
    let presence: Presence
    let at: Moment?
    let unread: Bool
}
