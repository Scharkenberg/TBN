import CoreSpotlight
import SwiftUI
import UniformTypeIdentifiers

/// From outside into a window: a notification, a search, a shortcut, the widget.
enum Arrival: Equatable { case chats, chat(String), news(ChatNews.Kind, String) }

/// The chat open here, for the user's other devices.
let chatActivity = "dev.Scharkenberg.TB.chat"

extension NSUserActivity {
    /// The member whose chat it is about: handed over from another device, or found by the system's search.
    var chat: String? { userInfo?[activityType == CSSearchableItemActionType ? CSSearchableItemActivityIdentifier : "user"] as? String }
}

/// The chat partners in the system's search; none in discreet mode or behind the app lock.
@MainActor
final class Spotlight {
    private var indexed: [String: String]?

    func show(_ chats: [Conversation], hidden: Bool) {
        let names = hidden ? [:] : Dictionary(chats.lazy.filter { !$0.name.isEmpty }.map { ($0.userUid, $0.name) }) { a, _ in a }
        if names == indexed { return }
        let index = CSSearchableIndex.default()
        // What an earlier run left goes with the first look.
        if indexed == nil || names.isEmpty { index.deleteAllSearchableItems(completionHandler: nil) } else { index.deleteSearchableItems(withIdentifiers: indexed!.keys.filter { names[$0] == nil }, completionHandler: nil) }
        index.indexSearchableItems(names.filter { indexed?[$0.key] != $0.value }.map { uid, name in
            let about = CSSearchableItemAttributeSet(contentType: .text)
            about.title = name
            about.contentDescription = "Chat"
            return CSSearchableItem(uniqueIdentifier: uid, domainIdentifier: "chats", attributeSet: about)
        }, completionHandler: nil)
        indexed = names
    }
}

/// What the app target's intents may do: they live there, where the system looks for them.
@MainActor
public enum Actions {
    private static var app: AppModel { .shared }

    /// None behind the app lock.
    public static func chats() async -> [(id: String, name: String)] {
        app.lock.on ? [] : await app.db.all().filter { !$0.name.isEmpty }.sorted { $0.lastDate > $1.lastDate }.map { ($0.userUid, $0.name) }
    }

    public static func openChat(with user: String) { app.arrival = .chat(user) }

    /// What to say then.
    public static func setAvailable(_ on: Bool) async -> String {
        var said = on ? "You are available now." : "You are no longer available."
        await attempt({ said = $0 }) {
            try await app.wake()
            try await app.setAvailable(on)
        }
        return said
    }

    public static func sendLocation() async -> String {
        switch await app.locator.locate("shortcut") {
        case .sent: "Location updated."
        case .fixed: "Your location is set by hand."
        case .hidden: "Your location is hidden."
        case let other: other.note ?? "No location yet"
        }
    }
}

extension FocusedValues {
    @Entry var nav: Nav?
}

/// With a keyboard: Command and 1 to 5 for the tabs.
struct TabKeys: Commands {
    @FocusedValue(\.nav) private var nav

    var body: some Commands {
        CommandMenu("Go") {
            ForEach(Array(AppTab.allCases.enumerated()), id: \.element) { i, tab in
                Button(tab.rawValue, systemImage: tab.symbol) { nav?.tab = tab }.keyboardShortcut(KeyEquivalent(Character("\(i + 1)"))).disabled(nav == nil)
            }
        }
    }
}
