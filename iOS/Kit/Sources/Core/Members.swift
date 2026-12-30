/// An account elsewhere that a member shows on their profile; `url` as the site links it.
struct Social: Sendable, Hashable, Identifiable {
    enum Network: String, Sendable { case x = "X", instagram = "Instagram", snapchat = "Snapchat" }

    let network: Network
    let name: String
    let url: String
    var id: Network { network }
}

enum Presence: Sendable { case online, recent, offline }

struct Member: Sendable, Equatable, Identifiable {
    var uid: String
    let name: String
    let age: String
    let city: String
    let avatar: String
    let presence: Presence
    let premium: Bool
    let certified: Bool
    var favorite: Bool
    let pumping: String
    let mobility: String
    let presentation: String
    let availableNow: Bool
    let isNew: Bool
    let rank: Rank
    /// Last online; nil while online or when the site does not say.
    let seen: Moment?
    var id: String { uid }
}

enum MemberMode: String, Sendable, Codable, CaseIterable, Identifiable {
    case suggested = "Suggested", online = "Online", active = "Active", new = "New", all = "All", favorites = "Favorites"

    var id: Self { self }

    /// The search's `online` parameter; nil where the app builds the list (Active) or asks elsewhere (Favorites).
    var value: Int? {
        switch self {
        case .suggested: 0
        case .online: 1
        case .new: 4
        case .all: 2
        case .active, .favorites: nil
        }
    }
}

struct MemberFilter: Sendable, Codable, Equatable {
    var keyword = ""
    var mode = MemberMode.suggested
    var pumping: Set<String> = []
    var mobility: Set<String> = []
    var minAge = 18
    var maxAge = 99
    var city = ""
    var username = ""
    /// Favorites mode: members who added me instead of mine.
    var favoritesOf = false

    /// One or two pumping roles narrow the search; none or all three mean any.
    var pumpingNarrowed: Bool { (1...2).contains(pumping.count) }
    var narrowed: Bool { pumpingNarrowed || mobility.count == 1 || minAge != 18 || maxAge != 99 || !city.isEmpty || !username.isEmpty }

    /// As the site's searches take them.
    var pumpingValue: String { pumpingNarrowed ? pumping.sorted().joined(separator: "/") : "" }
    var mobilityValue: String { mobility.count == 1 ? mobility.first! : "both" }

    /// One line that names the search, the same at every start.
    var key: String { "\(mode.rawValue)|\(pumping.sorted())|\(mobility.sorted())|\(minAge)|\(maxAge)|\(city)|\(username)|\(favoritesOf)|\(keyword)" }
}
