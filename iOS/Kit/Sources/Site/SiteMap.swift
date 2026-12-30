import Foundation
import Synchronization

// Positions are learned in rings around the own location, doubling from ±0.5° to ±2°; an area answered at the site's
// cap is split in four. A first page gets 8 map requests, the background 32; the last few members are asked one by one.
private let cap = 540
private let maxHalf = 2.0
private let quickHalf = 0.5
private let keepMs = 12 * 3_600_000
private let oneByOne = 24
private let quickBoxes = 8
private let allBoxes = 32

final class SiteMap: Sendable {
    private struct State {
        /// The own marker as last learned; forgotten when the own position changes.
        var own: MapUser?
        var positions: [String: Place] = [:]
        /// Asked one by one and found hidden: not asked again.
        var unplaced: Set<String> = []
        /// Half the size in degrees of the square around the own location known completely.
        var covered = 0.0
        var around: Place?
        /// Learned or dropped something since the last save: the chat list and every card ask often, mostly for nothing new.
        var dirty = false
        /// The last answer, while nothing it came from has changed: thousands of distances for a card that asks for one.
        var answer: [String: Double]?

        mutating func learned() {
            dirty = true
            answer = nil
        }
    }

    /// The requests left for one round of learning, shared by those under way.
    private final class Budget: Sendable {
        private let boxes: Mutex<Int>

        init(_ n: Int) { boxes = Mutex(n) }

        var left: Int { boxes.withLock { $0 } }

        /// Whether there was one left to take.
        func take() -> Bool {
            boxes.withLock {
                $0 -= 1
                return $0 >= 0
            }
        }
    }

    private let s: Session
    private let members: SiteMembers
    private let profiles: SiteProfiles
    /// Positions kept on disk for `keepMs`: a cold start sorts at once and only adds what is missing.
    private let saved: URL
    private let state = Mutex(State())
    private let learning = Turn()

    init(_ session: Session, _ members: SiteMembers, _ profiles: SiteProfiles, cache: URL) {
        s = session
        self.members = members
        self.profiles = profiles
        saved = cache
    }

    /// Own location from the last member search; nil when not set.
    func center() async throws -> Place? { try await members.center() }

    /// How far a member is in km, from what `distances` learned so far; never waits or asks.
    func knownDistance(_ uid: String) -> Double? {
        guard let from = members.knownCenter else { return nil }
        return uid == s.uid.value ? 0 : state.withLock { $0.positions[uid] }.map(from.km)
    }

    /// Online/active/new mode, age, role and mobility of `filter` apply; favorites, keyword, username and city do not.
    func users(_ area: MapArea, _ filter: MemberFilter) async throws -> [MapUser] {
        let online = switch filter.mode {
        case .online: 1
        case .new: 4
        default: 0
        }
        let uid = s.uid.value
        let all = try await s.post("api/map/bound_users", [
            "action": "map_bound_users2", "south_lat": area.south, "south_lng": area.west, "north_lat": area.north, "north_lng": area.east,
            "online": online, "minAge": filter.minAge, "maxAge": filter.maxAge, "pumping": filter.pumpingValue, "mobility": filter.mobilityValue,
        ]).need("users_list").array.compactMap { u -> MapUser? in
            guard let lat = u["lat"].double, let lng = u["lng"].double else { return nil }
            return MapUser(uid: u["uid"].string, status: MapStatus(icon: u["icon"].string), place: Place(lat: lat, lng: lng), avatar: u["avatar"].string)
        }
        let own = try await self.own(all.first { $0.status == .own || $0.uid == uid })
        // Active: everyone but the plainly offline (online now, boosted, active in the last 24 h).
        return all.filter { $0.uid != uid && $0.status != .own && !(filter.mode == .active && $0.status == .offline) } + (own.map { [$0] } ?? [])
    }

    func forgetOwn() { state.withLock { $0.own = nil } }

    /// The own marker in every answer: the site leaves it out under some filters (Online, New, age, mobility) and may send
    /// it without a picture. Its place is the site's own (an approximate position set off on purpose), else the popin's,
    /// else the search centre; its picture the own member card's, asked once.
    private func own(_ seen: MapUser?) async throws -> MapUser? {
        let uid = s.uid.value
        if uid.isEmpty { return nil }
        let known = state.withLock { $0.own }
        var own: MapUser
        if let base = seen ?? known {
            own = base
        } else {
            var place = await location(uid)
            if place == nil { place = try await center() }
            guard let place else { return nil }
            own = MapUser(uid: uid, status: .own, place: place, avatar: "")
        }
        own.uid = uid
        own.status = .own
        if own.avatar.isEmpty {
            if let known { own.avatar = known.avatar } else { own.avatar = (try? await members.cards([uid], keep: false).first?.avatar) ?? "" }
        }
        let new = own
        state.withLock { $0.own = new }
        return new
    }

    /// Distances in km by uid; rings are learned while members of `wanted` are unplaced, kept until the own location moves 5 km.
    /// `quick`: the nearest ring only.
    func distances(refresh: Bool = false, wanted: [String] = [], quick: Bool = false) async throws -> [String: Double] {
        try await learning.run {
            guard let here = try await center() else { return [:] }
            state.withLock {
                if $0.around != here { $0.answer = nil }
                if $0.around == nil, !refresh { restore(&$0, here) }
                if refresh || $0.around.map({ $0.km(to: here) > 5 }) ?? false {
                    $0.learned()
                    $0.positions = [:]
                    $0.unplaced = []
                    $0.covered = 0
                }
                $0.around = here
            }
            try await learnRings(here, wanted, reach: quick ? quickHalf : maxHalf, Budget(quick ? quickBoxes : allBoxes))
            if !quick { await learnOneByOne(wanted) }
            let uid = s.uid.value
            return state.withLock {
                if !quick, $0.dirty { save(&$0, here) }
                if let answer = $0.answer { return answer }
                var answer = $0.positions.mapValues { here.km(to: $0) }
                // The user is at the own location, whatever the map shows (an approximate position is set off on purpose).
                answer[uid] = 0
                $0.answer = answer
                return answer
            }
        }
    }

    /// Rings while many are unplaced; the last few are asked one by one, cheaper than a wide ring.
    private func learnRings(_ here: Place, _ wanted: [String], reach: Double, _ budget: Budget) async throws {
        // Longitude degrees shrink towards the poles: the same ground distance east-west as north-south.
        let stretch = 1 / max(cos(here.lat * .pi / 180), 0.2)
        func square(_ half: Double) -> MapArea {
            MapArea(south: here.lat - half, west: here.lng - half * stretch, north: here.lat + half, east: here.lng + half * stretch)
        }
        while true {
            let (inner, missing) = state.withLock { known in (known.covered, wanted.count { known.positions[$0] == nil }) }
            guard inner < reach, budget.left > 0, inner == 0 || missing > oneByOne else { return }
            let outer = inner == 0 ? 0.5 : inner * 2
            let o = square(outer)
            let i = square(inner)
            // The ring as four strips: below, above, and the two sides between them.
            let boxes = inner == 0 ? [o] : [
                MapArea(south: o.south, west: o.west, north: i.south, east: o.east), MapArea(south: i.north, west: o.west, north: o.north, east: o.east),
                MapArea(south: i.south, west: o.west, north: i.north, east: i.west), MapArea(south: i.south, west: i.east, north: i.north, east: o.east),
            ]
            let found = try await boxes.concurrently { try await self.complete($0, 0, budget) }
            // A ring cut short by the budget is not counted as covered: the next call goes on from it.
            let whole = budget.left > 0
            state.withLock {
                $0.learned()
                for f in found { $0.positions.merge(f) { $1 } }
                if whole { $0.covered = outer }
            }
        }
    }

    private func learnOneByOne(_ wanted: [String]) async {
        let missing = state.withLock { known in Array(wanted.filter { known.positions[$0] == nil && !known.unplaced.contains($0) }.prefix(oneByOne)) }
        guard !missing.isEmpty, let found = try? await missing.concurrently(limit: 8, { await self.location($0) }) else { return }
        state.withLock {
            $0.learned()
            for (uid, place) in zip(missing, found) {
                if let place { $0.positions[uid] = place } else { $0.unplaced.insert(uid) }
            }
        }
    }

    private func location(_ uid: String) async -> Place? { (try? await profiles.location(uid)) ?? nil }

    /// Everyone in the area: split in four while the site's answer is at its cap.
    private func complete(_ a: MapArea, _ depth: Int, _ budget: Budget) async throws -> [String: Place] {
        guard budget.take() else { return [:] }
        let found = Dictionary(try await users(a, MemberFilter(mode: .all)).map { ($0.uid, $0.place) }) { _, last in last }
        guard found.count >= cap, depth < 3, budget.left >= 4 else { return found }
        let (lat, lng) = ((a.south + a.north) / 2, (a.west + a.east) / 2)
        let quarters = [
            MapArea(south: a.south, west: a.west, north: lat, east: lng), MapArea(south: a.south, west: lng, north: lat, east: a.east),
            MapArea(south: lat, west: a.west, north: a.north, east: lng), MapArea(south: lat, west: lng, north: a.north, east: a.east),
        ]
        return try await quarters.concurrently { try await self.complete($0, depth + 1, budget) }.reduce(found) { $0.merging($1) { $1 } }
    }

    private struct Saved: Codable {
        let at: Int
        let here: [Double]
        let covered: Double
        let unplaced: Set<String>
        let positions: [String: [Double]]
    }

    private func save(_ known: inout State, _ here: Place) {
        let data = try? JSONEncoder().encode(Saved(at: now, here: [here.lat, here.lng], covered: known.covered, unplaced: known.unplaced, positions: known.positions.mapValues { [$0.lat, $0.lng] }))
        try? data?.write(to: saved, options: .atomic)
        known.dirty = false
    }

    /// What the last session learned, when recent and around the same place.
    private func restore(_ known: inout State, _ here: Place) {
        guard let data = try? Data(contentsOf: saved), let old = try? JSONDecoder().decode(Saved.self, from: data), now - old.at < keepMs,
              Place(lat: old.here[0], lng: old.here[1]).km(to: here) <= 5 else { return }
        known.positions = old.positions.mapValues { Place(lat: $0[0], lng: $0[1]) }
        known.unplaced = old.unplaced
        known.covered = old.covered
        known.around = here
    }

    func favorites(of: Bool = false) async throws -> Set<String> { Set(try await s.listIds("favoris", of ? "from" : "to")) }

    /// Signed out: nothing of this account's map stays.
    func reset() async {
        await learning.run {
            state.withLock { $0 = State() }
            try? FileManager.default.removeItem(at: saved)
        }
    }
}

private extension MapStatus {
    init(icon: String) {
        self = switch icon {
        case "onlineIcon": .online
        case "boostedIcon": .boosted
        case "offline24Icon": .today
        case "selfIcon": .own
        default: .offline
        }
    }
}
