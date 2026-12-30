import SwiftUI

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
                .glassEffect(on ? .regular.tint(p.accentSoft).interactive() : .regular.interactive())
                .buttonStyle(.plain)
                .accessibilityAddTraits(on ? .isSelected : [])
        }
    }
}

/// The row the pills stand in, over the list that scrolls under it.
struct PillBar<Content: View>: View {
    @ViewBuilder let content: Content

    var body: some View {
        ScrollView(.horizontal) {
            GlassEffectContainer { HStack(spacing: Space.md) { content } }.padding(.horizontal, Space.xl).padding(.vertical, Space.sm)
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
                    .buttonStyle(.glass)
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
