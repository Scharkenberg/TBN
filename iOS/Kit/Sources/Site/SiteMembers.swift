import Foundation
import Synchronization

final class SiteMembers: Sendable {
    /// A finished search: its filter, the site's answer, and the ranked groups.
    private struct Search {
        let filter: MemberFilter
        let uids: [String]
        /// The boosted members' slots, first in the list behind the own card.
        let boosted: Int
        /// The own card and the boosted.
        let head: [String]
        var groups: [[String]] = []

        /// `head` keeps its place before `others`.
        func ranked(_ others: [String]...) -> Search {
            var r = self
            r.groups = [head] + others.map { $0.filter { !head.contains($0) } }
            return r
        }
    }

    private struct State {
        var last: Search?
        /// The own location, as the last search around it gave it; one by name, keyword or city says nothing of it.
        var centre: Place?
        /// The default search was asked for the own location and had none: not asked again until it changes.
        var asked = false
    }

    private let s: Session
    private let cache: URL
    private let state = Mutex(State())
    /// Searches and the default query in `center` take turns: two at once race on the site's side.
    private let searching = Turn()

    init(_ session: Session, cache: URL) {
        s = session
        self.cache = cache
    }

    /// The first page last seen for `filter`, for a grid that shows at once and updates in place.
    func cached(_ filter: MemberFilter) async -> [Member] {
        let parts = ((try? String(contentsOf: cache, encoding: .utf8)) ?? "").split(separator: "\n", maxSplits: 2).map(String.init)
        guard parts.count == 3, parts[0] == filter.key, let written = cache.modified else { return [] }
        return inOrder(parts[2], parts[1].split(separator: ",").map(String.init), at: written)
    }

    /// The matching uids as ranked groups: the own card and the boosted, then all others (Active: online now, then active earlier today).
    func search(_ filter: MemberFilter) async throws -> [[String]] {
        try await searching.run {
            let found = try await query(filter)
            state.withLock { $0.last = found }
            return found.groups
        }
    }

    private func query(_ filter: MemberFilter) async throws -> Search {
        switch filter.mode {
        case .favorites:
            let uids = try await s.listIds("favoris", filter.favoritesOf ? "from" : "to", filter.keyword)
            return Search(filter: filter, uids: uids, boosted: 0, head: []).ranked(uids)
        // No such list on the site: its Online list, then Suggested's members active earlier today.
        case .active:
            let online = try await siteSearch(filter, .online)
            let suggested = try await siteSearch(filter, .suggested)
            let seen = Set(online.uids)
            let rest = suggested.uids.filter { !seen.contains($0) }
            return Search(filter: filter, uids: online.uids + rest, boosted: suggested.boosted, head: online.head).ranked(online.uids, rest)
        default:
            let found = try await siteSearch(filter, filter.mode)
            return found.ranked(found.uids)
        }
    }

    private func siteSearch(_ filter: MemberFilter, _ mode: MemberMode) async throws -> Search {
        let r = try await s.post("api/search/users", [
            // Any non-empty country is accepted; the city alone decides.
            "action": "user_search4", "minAge": filter.minAge, "maxAge": filter.maxAge, "city": filter.city, "country": "FR", "city_search": filter.city, "postcode": "",
            "pumping": filter.pumpingValue, "mobility": filter.mobilityValue, "keyword": filter.keyword, "pseudo": filter.username,
            "online": mode.value!, "trips": "", "count": 1, "display": "mosaic",
        ])
        // A search by name or keyword has no place ("" from the site).
        if filter.city.isEmpty, let lat = r["lat"].double, let lng = r["lng"].double { state.withLock { $0.centre = Place(lat: lat, lng: lng) } }
        // A boosted member's slot can be empty (null).
        let slots = try r.need("uids").array.map(\.string)
        let boosted = r["has_boosted"].int
        let head = slots.prefix(boosted + (slots.first == s.uid.value ? 1 : 0)).filter { !$0.isEmpty }
        return Search(filter: filter, uids: slots.filter { !$0.isEmpty }, boosted: boosted, head: head)
    }

    /// `keep` false: a status refresh, not kept as the first page.
    func cards(_ uids: [String], keep: Bool = true) async throws -> [Member] {
        guard let first = uids.first else { return [] }
        // Without a search (the map's card) the site needs no list context.
        let search = state.withLock { $0.last }
        let listed = search?.uids ?? []
        let html = try await s.post("api/search/ucards", [
            "action": "user_search4_get_cards", "currentIndex": listed.firstIndex(of: first) ?? 0, "uids": uids,
            "has_boosted": search?.boosted ?? 0, "first_uid": listed.count > 1 ? listed[1] : "",
        ])["h"].string
        if keep, let search, first == listed.first {
            try? Data("\(search.filter.key)\n\(uids.joined(separator: ","))\n\(html)".utf8).write(to: cache, options: .atomic)
        }
        return inOrder(html, uids)
    }

    /// The cards in `uids`' order (the site answers in its own).
    private func inOrder(_ html: String, _ uids: [String], at: Int = now) -> [Member] {
        let byUid = Dictionary(HTML(html).all(".u_card[data-user-uid]").compactMap { try? $0.member(at: at) }.map { ($0.uid, $0) }) { a, _ in a }
        return uids.compactMap { byUid[$0] }
    }

    /// One member as now, for the card: last seen, bio, badges. The map's own card, which lacks them, only if the search's comes back empty.
    func card(_ uid: String) async throws -> Member {
        if let member = try await cards([uid], keep: false).first { return member }
        let html = try await s.post("api/map/user_infos", ["action": "map_user_infos", "uid": uid])["card"].string
        return try must(HTML(html).first(".map_card"), "Member").member()
    }

    func photos(_ uid: String) async throws -> [Photo] { try await s.photos(uid) }

    /// The own location; when not known yet, from one default search, after any search under way.
    func center() async throws -> Place? {
        let (known, asked) = state.withLock { ($0.centre, $0.asked) }
        if known != nil || asked { return known }
        return try await searching.run {
            if let known = knownCenter { return known }
            _ = try await siteSearch(MemberFilter(), .suggested)
            state.withLock { $0.asked = true }
            return knownCenter
        }
    }

    /// The own location, if a search told it already.
    var knownCenter: Place? { state.withLock { $0.centre } }

    /// The own location changed; the next search says where the site has it.
    func moved(to place: Place) {
        state.withLock {
            $0.centre = place
            $0.asked = false
        }
    }

    func reset() {
        state.withLock { $0 = State() }
        try? FileManager.default.removeItem(at: cache)
    }
}

extension URL {
    /// When the file was last written; nil without one.
    var modified: Int? { (try? resourceValues(forKeys: [.contentModificationDateKey]).contentModificationDate).map { Int($0.timeIntervalSince1970 * 1000) } }
}
