import SwiftUI

/// One line that may not fit its room, as Android's `FitText`: then it glides to its end once, after a moment to start reading,
/// rests, glides back, and ends in "…". With nothing allowed to move it does so at once.
struct FitText<Content: View>: View {
    @ViewBuilder let content: Content
    @Environment(\.moves) private var moves
    @State private var room: CGFloat = 0
    @State private var whole: CGFloat = 0
    @State private var shift: CGFloat = 0
    @State private var done = false

    var body: some View {
        ViewThatFits(in: .horizontal) {
            content.lineLimit(1).fixedSize()
            content.lineLimit(1).opacity(done || !moves ? 1 : 0)
                .onGeometryChange(for: CGFloat.self) { $0.size.width } action: { room = $0 }
                .overlay(alignment: .leading) {
                    if !done, moves {
                        content.lineLimit(1).fixedSize().onGeometryChange(for: CGFloat.self) { $0.size.width } action: { whole = $0 }.offset(x: -shift).accessibilityHidden(true)
                    }
                }
                .clipped()
                .task(id: whole > room) { await glide() }
        }
    }

    private func glide() async {
        guard moves, !done, room > 0, whole > room else { return }
        let pace = min(max((whole - room) / 32, 0.7), 6)
        do {
            try await Task.sleep(for: .seconds(1))
            withAnimation(.easeInOut(duration: pace)) { shift = whole - room }
            try await Task.sleep(for: .seconds(pace + 0.9))
            withAnimation(.easeInOut(duration: 0.5)) { shift = 0 }
            try await Task.sleep(for: .seconds(0.5))
            done = true
        } catch { shift = 0 }
    }
}

/// A form row's icon and name, the name in one line. A form takes no label style from outside, and with very large text it wraps
/// the name around the icon.
struct RowLabel: View {
    let title: String
    let symbol: String
    @Environment(\.dynamicTypeSize) private var size
    /// Room for the widest symbol of the settings, the struck-through eye, and a gap at every text size: the names start on one line.
    @ScaledMetric(relativeTo: .body) private var column: CGFloat = 28

    init(_ title: String, _ symbol: String) { (self.title, self.symbol) = (title, symbol) }

    var body: some View {
        Group {
            if size.isAccessibilitySize {
                HStack(spacing: Space.md) {
                    Image(systemName: symbol).frame(width: column)
                    name.alignmentGuide(.listRowSeparatorLeading) { $0[.leading] }
                }
            } else { Label { name } icon: { Image(systemName: symbol) } }
        }
        .accessibilityElement(children: .ignore)
        .accessibilityLabel(title)
    }

    private var name: some View { FitText { Text(title) } }
}

/// A form row's name and its value. With very large text a form would put the value on a line of its own.
struct ValueRow: View {
    let title: String
    let symbol: String
    let value: String
    @Environment(\.dynamicTypeSize) private var size

    var body: some View {
        if size.isAccessibilitySize {
            NameValue {
                RowLabel(title, symbol)
                shown.foregroundStyle(.secondary)
            }
        } else { LabeledContent { shown } label: { RowLabel(title, symbol) } }
    }

    private var shown: some View { FitText { Text(value) }.accessibilityLabel(value) }
}

/// As Android's rows: the name keeps its width, the value the rest and never less than two fifths when it needs them.
private struct NameValue: Layout {
    func sizeThatFits(proposal: ProposedViewSize, subviews: Subviews, cache: inout ()) -> CGSize {
        let (name, value) = widths(proposal.width, subviews)
        let height = max(subviews[0].sizeThatFits(.init(width: name, height: nil)).height, subviews[1].sizeThatFits(.init(width: value, height: nil)).height)
        return CGSize(width: proposal.width.flatMap { $0.isFinite ? $0 : nil } ?? name + Space.md + value, height: height)
    }

    func placeSubviews(in bounds: CGRect, proposal: ProposedViewSize, subviews: Subviews, cache: inout ()) {
        let (name, value) = widths(bounds.width, subviews)
        subviews[0].place(at: CGPoint(x: bounds.minX, y: bounds.midY), anchor: .leading, proposal: .init(width: name, height: nil))
        subviews[1].place(at: CGPoint(x: bounds.maxX, y: bounds.midY), anchor: .trailing, proposal: .init(width: value, height: nil))
    }

    /// The separator starts at the name, as in the other rows.
    func explicitAlignment(of guide: HorizontalAlignment, in bounds: CGRect, proposal: ProposedViewSize, subviews: Subviews, cache: inout ()) -> CGFloat? {
        subviews[0].dimensions(in: .init(width: widths(bounds.width, subviews).name, height: nil))[explicit: guide]
    }

    private func widths(_ room: CGFloat?, _ subviews: Subviews) -> (name: CGFloat, value: CGFloat) {
        let name = subviews[0].sizeThatFits(.unspecified).width, value = subviews[1].sizeThatFits(.unspecified).width
        guard let room, room.isFinite else { return (name, value) }
        let given = min(value, max(room - name - Space.md, room * 0.4))
        return (max(min(name, room - given - Space.md), 0), given)
    }
}

/// Under a searchable tab's field: one of a row to choose from.
struct Pills<Value: Hashable>: View {
    let options: [Value]
    @Binding var selection: Value
    let label: (Value) -> String
    @Environment(\.palette) private var p

    var body: some View {
        ForEach(options, id: \.self) { value in
            let on = value == selection
            Button(label(value)) { selection = value }
                .font(.footnote.weight(on ? .semibold : .medium))
                .foregroundStyle(on ? p.accentInk : p.text)
                .padding(.horizontal, Space.lg).padding(.vertical, 7)
                .glass(on ? p.accentSoft : nil)
                .buttonStyle(.press)
                .animation(.motion, value: on)
                .accessibilityAddTraits(on ? .isSelected : [])
        }
    }
}

/// The row the pills stand in, over the list that scrolls under it.
struct PillBar<Content: View>: View {
    @ViewBuilder let content: Content

    var body: some View {
        ScrollView(.horizontal) {
            GlassGroup { HStack(spacing: Space.md) { content } }.padding(.horizontal, Space.xl).padding(.vertical, Space.sm)
        }
        .scrollIndicators(.hidden)
        .scrollClipDisabled()
    }
}

/// Text whose #words can be tapped; `onTag` gets the word without '#'.
struct HashtagText: View {
    let text: String
    let onTag: (String) -> Void
    @Environment(\.palette) private var p

    /// A '#' starting a word, in any script.
    private static let hashtag = Pattern(#"(?<![\p{L}\p{M}\p{N}_])#[\p{L}\p{M}\p{N}_]+"#)

    var body: some View {
        Text(linked).tint(p.accentInk).environment(\.openURL, OpenURLAction { url in
            onTag(url.fragment(percentEncoded: false) ?? "")
            return .handled
        })
    }

    private var linked: AttributedString {
        var all = AttributedString(text)
        var from = all.startIndex
        for tag in Self.hashtag.all(in: text).map({ $0[0] }) {
            guard let range = all[from...].range(of: tag) else { break }
            var link = URLComponents()
            link.scheme = "tag"
            link.fragment = String(tag.dropFirst())
            all[range].link = link.url
            from = range.upperBound
        }
        return all
    }
}

/// A member's accounts elsewhere; `links`: a tap opens them (on the profile).
struct Socials: View {
    let socials: [Social]
    var links = false
    @Environment(\.openURL) private var openURL
    @Environment(\.palette) private var p

    var body: some View {
        ViewThatFits(in: .horizontal) {
            HStack(spacing: Space.lg) { all }
            VStack(alignment: .leading, spacing: Space.xs) { all }
        }
    }

    private var all: some View {
        ForEach(socials) { s in
            if links, let url = URL(string: s.url) {
                Button { openURL(url) } label: { Label(s.name, systemImage: s.network.symbol).font(.subheadline.weight(.medium)).lineLimit(1) }
                    .glassButton()
                    .accessibilityLabel("Open \(s.network.rawValue), \(s.name)")
            } else {
                Label(s.name, systemImage: s.network.symbol).font(.footnote).foregroundStyle(p.textSecondary).lineLimit(1).accessibilityLabel("\(s.network.rawValue), \(s.name)")
            }
        }
    }
}

private extension Social.Network {
    var symbol: String {
        switch self {
        case .x: "xmark"
        case .instagram: "camera"
        case .snapchat: "bolt.horizontal.circle"
        }
    }
}
