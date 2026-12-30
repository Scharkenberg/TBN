import AppIntents
import SwiftUI
import WidgetKit

@main
struct Widgets: WidgetBundle {
    var body: some Widget {
        UnreadWidget()
        AvailableControl()
    }
}

// MARK: Unread messages

private struct Count: TimelineEntry {
    let date = Date.now
    let unread: Int
}

/// What the app last knew: it says so itself whenever that changes.
private struct Counts: TimelineProvider {
    private var now: Count { Count(unread: Shared.defaults.integer(forKey: Outside.unread)) }

    func placeholder(in context: Context) -> Count { Count(unread: 0) }
    func getSnapshot(in context: Context, completion: @escaping (Count) -> Void) { completion(now) }
    func getTimeline(in context: Context, completion: @escaping (Timeline<Count>) -> Void) { completion(Timeline(entries: [now], policy: .never)) }
}

private struct UnreadWidget: Widget {
    var body: some WidgetConfiguration {
        StaticConfiguration(kind: Outside.unread, provider: Counts()) { UnreadView(unread: $0.unread).widgetURL(Outside.chats) }
            .configurationDisplayName("Unread messages")
            .description("How many messages wait for you.")
            .supportedFamilies([.systemSmall, .accessoryCircular, .accessoryInline])
    }
}

private struct UnreadView: View {
    let unread: Int
    @Environment(\.widgetFamily) private var family

    private var words: String { unread == 0 ? "No new messages" : unread == 1 ? "1 new message" : "\(unread) new messages" }

    var body: some View {
        Group {
            switch family {
            case .accessoryInline: Label(words, systemImage: "bubble.left.fill")
            case .accessoryCircular:
                ZStack {
                    AccessoryWidgetBackground()
                    VStack(spacing: 0) {
                        Image(systemName: "bubble.left.fill").font(.caption)
                        Text("\(unread)").font(.title2.weight(.semibold)).minimumScaleFactor(0.5)
                    }
                }
            default:
                VStack(alignment: .leading) {
                    Image(systemName: "bubble.left.and.bubble.right.fill").font(.title2).foregroundStyle(.red).widgetAccentable()
                    Spacer()
                    Text("\(unread)").font(.system(size: 44, weight: .bold, design: .rounded)).minimumScaleFactor(0.5)
                    Text(unread == 1 ? "new message" : "new messages").font(.footnote).foregroundStyle(.secondary)
                }
                .frame(maxWidth: .infinity, alignment: .leading)
            }
        }
        .accessibilityElement().accessibilityLabel(words)
        .containerBackground(.background, for: .widget)
    }
}

// MARK: Available now

private struct AvailableControl: ControlWidget {
    var body: some ControlWidgetConfiguration {
        StaticControlConfiguration(kind: Outside.available, provider: AvailableNow()) { on in
            ControlWidgetToggle("Available now", isOn: on, action: SwitchAvailable()) { Label($0 ? "On" : "Off", systemImage: "bolt.fill") }
        }
        .displayName("Available now")
        .description("Shows members that you are free now.")
    }
}

private struct AvailableNow: ControlValueProvider {
    let previewValue = false
    func currentValue() async throws -> Bool { try await signedInSite().availableNow() }
}

struct SwitchAvailable: SetValueIntent {
    static let title: LocalizedStringResource = "Available now"
    /// Shortcuts has the app's own.
    static let isDiscoverable = false

    @Parameter(title: "On") var value: Bool

    func perform() async throws -> some IntentResult {
        try await signedInSite().setAvailableNow(value)
        return .result()
    }
}
