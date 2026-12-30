import SwiftUI

enum AppTab: String, CaseIterable, Identifiable, Codable {
    case members = "Members", map = "Map", chats = "Chats", videos = "Videos", settings = "Settings"

    var id: Self { self }

    var symbol: String {
        switch self {
        case .members: "person.2.fill"
        case .map: "map.fill"
        case .chats: "bubble.left.and.bubble.right.fill"
        case .videos: "play.circle.fill"
        case .settings: "gearshape.fill"
        }
    }
}

/// A page over a tab: a member's profile, the chat with a member, a list of people.
enum Page: Hashable, Codable {
    case profile(String), chat(String), visits, blocked
}

/// A window's place: the tab, and the pages over each.
@MainActor @Observable
final class Nav {
    private struct Kept: Codable {
        let tab: AppTab
        let pages: [AppTab: [Page]]
    }

    var pages: [AppTab: [Page]] = [:]
    /// The member card over whatever is open.
    var card: OpenCard?
    var ask: MemberAsk?
    /// Where the map is to go next.
    var mapTarget: Place?
    /// Taps on the shown tab's own button, per tab: it goes back to its first view.
    private(set) var again: [AppTab: Int] = [:]
    private var shown = AppTab.members

    var tab: AppTab {
        get { shown }
        set {
            if newValue != shown { shown = newValue } else if pages[shown, default: []].isEmpty { again[shown, default: 0] += 1 } else { pages[shown] = [] }
        }
    }

    func open(_ page: Page) {
        card = nil
        pages[shown, default: []].append(page)
    }

    /// The first view of `tab`, wherever the user is.
    func jump(_ tab: AppTab) {
        card = nil
        pages[tab] = []
        shown = tab
    }

    /// The members found by a word of a bio.
    func search(_ word: String, _ prefs: Preferences) {
        prefs.memberFilter.keyword = word
        jump(.members)
    }

    /// One line for the system to keep over restarts.
    var kept: String {
        get { (try? JSONEncoder().encode(Kept(tab: shown, pages: pages))).map { String(decoding: $0, as: UTF8.self) } ?? "" }
        set {
            guard let kept = try? JSONDecoder().decode(Kept.self, from: Data(newValue.utf8)) else { return }
            (shown, pages) = (kept.tab, kept.pages)
        }
    }
}
