import SwiftUI

// Marks of a person: picture, presence, badges, name and age, chips, counts.

extension Presence {
    var label: String {
        switch self {
        case .online: "Online"
        case .recent: "Active today"
        case .offline: "Offline"
        }
    }

    func color(_ p: Palette) -> Color {
        switch self {
        case .online: p.online
        case .recent: p.recent
        case .offline: p.offline
        }
    }
}

enum AvatarSize {
    static let sm: CGFloat = 36
    static let lg: CGFloat = 52
}

struct Avatar: View {
    let url: String
    var presence: Presence?
    var size = AvatarSize.lg
    @Environment(\.palette) private var p

    var body: some View {
        Picture(url: url)
            .frame(width: size, height: size)
            .background(p.surface3)
            .clipShape(.circle)
            .overlay { Circle().strokeBorder(p.border.opacity(0.7)) }
            .overlay(alignment: .bottomTrailing) {
                if let presence, presence != .offline {
                    let dot: CGFloat = size > 40 ? 11 : 8
                    Circle().fill(presence.color(p)).frame(width: dot, height: dot).padding(dot / 5).background(p.background, in: .circle).accessibilityLabel(presence.label)
                }
            }
    }
}

/// One disc for every badge: `fill` inside a rim of the page's own colour.
private struct Badge: View {
    let symbol: String
    let label: String
    var fill: Color?
    @Environment(\.palette) private var p
    @ScaledMetric(relativeTo: .caption) private var size: CGFloat = 16

    var body: some View {
        Image(systemName: symbol)
            .font(.system(size: size * 0.55, weight: .bold))
            .foregroundStyle(fill == nil ? p.onAccent : p.onMedia)
            .frame(width: size - 2, height: size - 2)
            .background(fill ?? p.accent, in: .circle)
            .padding(1)
            .background(p.background, in: .circle)
            .accessibilityLabel(label)
    }
}

extension Rank {
    var label: String { self == .moderator ? "Moderator" : "Boosted" }
    var symbol: String { self == .moderator ? "shield.fill" : "chevron.up.2" }
}

struct PremiumBadge: View { var body: some View { Badge(symbol: "diamond.fill", label: "Premium") } }
struct RankBadge: View {
    let rank: Rank
    var body: some View { Badge(symbol: rank.symbol, label: rank.label) }
}

/// Moderator or boosted, verified, premium, favorite: the marks a member carries, in one order everywhere.
struct Marks: View {
    let member: Member
    var favorite = true
    @Environment(AppModel.self) private var app

    var body: some View {
        HStack(spacing: 3) {
            if member.rank != .none { RankBadge(rank: member.rank) }
            // White on a dark disc, so it reads on any picture and in every theme.
            if member.certified { Badge(symbol: "checkmark", label: "Verified", fill: .black.opacity(0.75)) }
            if member.premium { PremiumBadge() }
            if favorite, app.isFavorite(member) { Badge(symbol: "heart.fill", label: "Favorite") }
        }
    }
}

/// The one small tag: ages, places, Now and New, distances, durations, counts.
struct Tag: View {
    enum Look { case plain, accent, media, solid(Color) }

    let text: String
    var look = Look.plain
    var round = false
    @Environment(\.palette) private var p

    init(_ text: String, _ look: Look = .plain, round: Bool = false) { (self.text, self.look, self.round) = (text, look, round) }

    var body: some View {
        let (ink, fill, rim) = switch look {
        case .plain: (p.text, p.surface3, p.border)
        case .accent: (p.text, p.accentSoft, p.accentInk.opacity(0.6))
        case .media: (p.onMedia, p.scrim, p.onMedia.opacity(0.35))
        case .solid(let c): (c == p.accent ? p.onAccent : c.ink, c, c)
        }
        let shape = RoundedRectangle(cornerRadius: round ? 100 : Radius.xs)
        Text(text)
            .font(.caption.weight(.medium)).monospacedDigit().lineLimit(1).minimumScaleFactor(0.8)
            .foregroundStyle(ink)
            .padding(.horizontal, 5).padding(.vertical, 1)
            .background(fill, in: shape)
            .overlay { shape.strokeBorder(rim) }
    }
}

/// "Now" (available now) or "New", right after the age: on the tile, the row and the card alike.
struct NowNew: View {
    let member: Member
    @Environment(\.palette) private var p

    var body: some View {
        if member.availableNow { Tag("Now", .solid(p.online)) } else if member.isNew { Tag("New", .solid(p.accent)) }
    }
}

struct NameAge: View {
    let name: String
    let age: String

    var body: some View {
        HStack(spacing: 5) {
            Text(name).font(.subheadline.weight(.semibold)).lineLimit(1).minimumScaleFactor(0.8)
            if !age.isEmpty { Tag(age, .accent) }
        }
    }
}

/// Opens the member's card, grown out of this.
struct CardLink<Label: View>: View {
    let uid: String
    /// The member, where the list has them already.
    var member: Member?
    @ViewBuilder let label: Label
    @Environment(Nav.self) private var nav
    @Environment(\.cardSpace) private var space
    @State private var spot = UUID()

    var body: some View {
        let link = Button { nav.card = OpenCard(uid: uid, member: member, spot: spot) } label: { label }.buttonStyle(.plain)
        if let space { link.matchedTransitionSource(id: spot, in: space) } else { link }
    }
}

struct OpenCard: Identifiable {
    let uid: String
    let member: Member?
    let spot: UUID
    var id: UUID { spot }
}

extension EnvironmentValues {
    @Entry var cardSpace: Namespace.ID?
}

/// Unread messages from a member, quietly: a small chat glyph and the count. Nothing when there are none.
struct UnreadMark: View {
    let n: Int
    var onMedia = false
    @Environment(\.palette) private var p

    var body: some View {
        if n > 0 { Label(countLabel(n), systemImage: "bubble.left.fill").font(.caption.weight(.medium)).labelIconToTitleSpacing(3).foregroundStyle(onMedia ? p.onMedia : p.accentInk).accessibilityLabel("\(n) unread") }
    }
}
