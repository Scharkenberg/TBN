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

/// A page over a tab: a member's profile, the chat with a member, a list of people, a video, a page of the settings.
enum Page: Hashable, Codable {
    enum Setting: Codable { case edit, media, location, theme, live, site, storage, lock, delete }

    case profile(String), chat(String), visits, blocked, video(Video), setting(Setting)
}

/// A window's place: the tab, and the pages over each.
@MainActor @Observable
final class Nav {
    private struct Kept: Codable {
        let tab: AppTab
        let chat: String?
        let pages: [AppTab: [Page]]
    }

    var pages: [AppTab: [Page]] = [:]
    /// The member whose chat is open in the Chats tab, beside the list or over it.
    var chat: String? { didSet { if chat != oldValue { pages[.chats] = [] } } }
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
            if newValue != shown { shown = newValue }
            else if !pages[shown, default: []].isEmpty { pages[shown] = [] }
            else if shown == .chats, chat != nil { chat = nil }
            else { again[shown, default: 0] += 1 }
        }
    }

    /// For the stack that shows them.
    func path(_ tab: AppTab) -> Binding<[Page]> { Binding { self.pages[tab, default: []] } set: { self.pages[tab] = $0 } }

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

    /// The chat with a member in the Chats tab, from anywhere.
    func openChat(_ userUid: String) {
        chat = userUid
        jump(.chats)
    }

    func back() { _ = pages[shown]?.popLast() }

    /// A chat that is gone, wherever it is open.
    func close(chat userUid: String) {
        if chat == userUid { chat = nil }
        for tab in pages.keys { pages[tab]?.removeAll { $0 == .chat(userUid) } }
    }

    /// What the shown tab shows on top, if a page.
    var top: Page? { pages[shown]?.last }

    /// The members found by a word of a bio.
    func search(_ word: String, _ prefs: Preferences) {
        prefs.memberFilter.keyword = word
        jump(.members)
    }

    /// One line for the system to keep over restarts.
    var kept: String {
        get { (try? JSONEncoder().encode(Kept(tab: shown, chat: chat, pages: pages))).map { String(decoding: $0, as: UTF8.self) } ?? "" }
        set {
            guard let kept = try? JSONDecoder().decode(Kept.self, from: Data(newValue.utf8)) else { return }
            chat = kept.chat
            (shown, pages) = (kept.tab, kept.pages)
        }
    }
}
