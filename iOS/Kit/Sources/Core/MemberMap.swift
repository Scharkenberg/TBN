/// A marker's status: the ring and dot colours, and who keeps the space where avatars collide.
enum MapStatus: Sendable { case online, today, offline, own, boosted }

struct MapUser: Sendable, Hashable, Identifiable {
    var uid: String
    var status: MapStatus
    let place: Place
    var avatar: String
    var id: String { uid }
}

/// What the map's window shows.
struct MapArea: Sendable, Equatable {
    let south: Double
    let west: Double
    let north: Double
    let east: Double
}
