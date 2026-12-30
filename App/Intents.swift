import AppIntents
import Kit

struct ChatEntity: AppEntity {
    static let typeDisplayRepresentation: TypeDisplayRepresentation = "Chat"
    static let defaultQuery = ChatQuery()

    let id: String
    let name: String
    var displayRepresentation: DisplayRepresentation { DisplayRepresentation(title: "\(name)") }
}

struct ChatQuery: EntityStringQuery {
    func entities(for ids: [String]) async throws -> [ChatEntity] { await suggestedEntities().filter { ids.contains($0.id) } }
    func entities(matching name: String) async throws -> [ChatEntity] { await suggestedEntities().filter { $0.name.localizedStandardContains(name) } }
    func suggestedEntities() async -> [ChatEntity] { await Actions.chats().map { ChatEntity(id: $0.id, name: $0.name) } }
}

struct OpenChat: OpenIntent {
    static let title: LocalizedStringResource = "Open chat"
    static let supportedModes: IntentModes = [.foreground(.immediate)]

    @Parameter(title: "Chat") var target: ChatEntity

    func perform() async throws -> some IntentResult {
        await Actions.openChat(with: target.id)
        return .result()
    }
}

struct SetAvailable: AppIntent {
    static let title: LocalizedStringResource = "Set Available now"
    static let supportedModes: IntentModes = [.background]

    @Parameter(title: "On", default: true) var on: Bool

    func perform() async throws -> some IntentResult & ProvidesDialog {
        let said = await Actions.setAvailable(on)
        return .result(dialog: "\(said)")
    }
}

/// In front: the location is read only while the app is used.
struct SendLocation: AppIntent {
    static let title: LocalizedStringResource = "Update my location"
    static let supportedModes: IntentModes = [.foreground(.immediate)]

    func perform() async throws -> some IntentResult & ProvidesDialog {
        let said = await Actions.sendLocation()
        return .result(dialog: "\(said)")
    }
}

struct Phrases: AppShortcutsProvider {
    static var appShortcuts: [AppShortcut] {
        AppShortcut(intent: SetAvailable(), phrases: ["Set me available on \(.applicationName)"], shortTitle: "Available now", systemImageName: "bolt.fill")
        AppShortcut(intent: OpenChat(), phrases: ["Open a chat in \(.applicationName)"], shortTitle: "Open chat", systemImageName: "bubble.left.fill")
        AppShortcut(intent: SendLocation(), phrases: ["Update my \(.applicationName) location"], shortTitle: "Update location", systemImageName: "location.fill")
    }
}
