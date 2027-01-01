import SwiftUI

struct Palette: Sendable, Equatable {
    let dark: Bool
    let background: Color
    let surface1: Color
    let surface2: Color
    let surface3: Color
    /// A form's rows, which have no rim: on black they need a fill of their own.
    var row: Color { surface1 == background ? surface2 : surface1 }
    let border: Color
    let text: Color
    let textSecondary: Color
    let accent: Color
    let onAccent: Color
    /// The accent as text, icon or rim on any surface: `accent` itself is a fill, dark enough for `onAccent` on it.
    let accentInk: Color
    let accentSoft: Color
    var online: Color
    var recent: Color
    let offline: Color
    let error: Color
    /// Own and others' messages: apart at a glance in every theme, so nothing else (a flash) may colour a bubble.
    let bubbleSelf: Color
    let bubbleOther: Color
    let media = Color.black
    let onMedia = Color.white
    let scrim = Color.black.opacity(0.6)
}

extension Color {
    init(_ rgb: UInt32) {
        self.init(.sRGB, red: Double(rgb >> 16 & 255) / 255, green: Double(rgb >> 8 & 255) / 255, blue: Double(rgb & 255) / 255)
    }

    /// Text or an icon on this as a solid fill: the lighter or darker ink, whichever stands out more.
    var ink: Color {
        let c = resolve(in: EnvironmentValues())
        return 0.2126 * c.linearRed + 0.7152 * c.linearGreen + 0.0722 * c.linearBlue > 0.18 ? Color(0x111114) : .white
    }
}

extension Palette {
    static let lightPlain = Palette(
        dark: false,
        background: Color(0xF1F1F3), surface1: Color(0xFFFFFF), surface2: Color(0xF8F8FA), surface3: Color(0xFFFFFF),
        border: Color(0xB2B2BC), text: Color(0x111114), textSecondary: Color(0x45454D),
        accent: Color(0x27272A), onAccent: .white, accentInk: Color(0x27272A), accentSoft: Color(0xDDDDE3),
        online: Color(0x11743A), recent: Color(0xB45F00), offline: Color(0x62626A), error: Color(0xA31A1A),
        bubbleSelf: Color(0xC6C6D2), bubbleOther: Color(0xFFFFFF)
    )
    static let lightColorful = Palette(
        dark: false,
        background: Color(0xF6ECF1), surface1: Color(0xFFFAFC), surface2: Color(0xFBF2F6), surface3: Color(0xFFF8FB),
        border: Color(0xC5A3B2), text: Color(0x1A1117), textSecondary: Color(0x574351),
        accent: Color(0xC8103A), onAccent: .white, accentInk: Color(0x9F0A2C), accentSoft: Color(0xFAD3DF),
        online: Color(0x0B7238), recent: Color(0xB46400), offline: Color(0x837380), error: Color(0xB0152B),
        bubbleSelf: Color(0xF5C2D1), bubbleOther: Color(0xFFFAFC)
    )
    static let lightSolarized = Palette(
        dark: false,
        background: Color(0xEEE8D5), surface1: Color(0xFDF6E3), surface2: Color(0xF6EFD9), surface3: Color(0xFDF6E3),
        border: Color(0xB3A57C), text: Color(0x073642), textSecondary: Color(0x405257),
        accent: Color(0xB42825), onAccent: Color(0xFDF6E3), accentInk: Color(0x9C1F1D), accentSoft: Color(0xF1D7C9),
        online: Color(0x5A6900), recent: Color(0x8C6A00), offline: Color(0x5F6C68), error: Color(0xA82421),
        bubbleSelf: Color(0xE8CE9C), bubbleOther: Color(0xFDF6E3)
    )
    static let darkSolarized = Palette(
        dark: true,
        background: Color(0x002B36), surface1: Color(0x073642), surface2: Color(0x0A3C49), surface3: Color(0x104653),
        border: Color(0x3F7C8D), text: Color(0xEEE8D5), textSecondary: Color(0xC6D0D0),
        accent: Color(0xEF6A65), onAccent: Color(0x002B36), accentInk: Color(0xFFB3AF), accentSoft: Color(0x4A2F33),
        online: Color(0xA9C000), recent: Color(0xCB9B00), offline: Color(0x93A3A5), error: Color(0xFFA6A1),
        bubbleSelf: Color(0x5B3038), bubbleOther: Color(0x0A3D4A)
    )
    static let darkColorful = Palette(
        dark: true,
        background: Color(0x0E0A10), surface1: Color(0x1A131D), surface2: Color(0x221A27), surface3: Color(0x2D2232),
        border: Color(0x64506C), text: Color(0xF7F2F7), textSecondary: Color(0xC2B6C4),
        accent: Color(0xE5184E), onAccent: .white, accentInk: Color(0xFF9BB2), accentSoft: Color(0x4A1729),
        online: Color(0x3DDC97), recent: Color(0xFFC23D), offline: Color(0x968A99), error: Color(0xFF7A7A),
        bubbleSelf: Color(0x5E1D38), bubbleOther: Color(0x2A2833)
    )
    static let darkAmoled = Palette(
        dark: true,
        background: Color(0x000000), surface1: Color(0x000000), surface2: Color(0x141417), surface3: Color(0x1C1C20),
        border: Color(0x4E4E58), text: Color(0xFAFAFA), textSecondary: Color(0xB4B4BC),
        accent: Color(0xE11D48), onAccent: .white, accentInk: Color(0xFF7F9B), accentSoft: Color(0x33101C),
        online: Color(0x34D399), recent: Color(0xFBBF24), offline: Color(0x9A9AA3), error: Color(0xF87171),
        bubbleSelf: Color(0x451526), bubbleOther: Color(0x1E1E23)
    )
}

enum ThemeChoice: String, CaseIterable, Identifiable {
    case system = "System"
    case lightPlain = "Light (plain)", lightColorful = "Light (colorful)", lightSolarized = "Light (solarized)"
    case darkSolarized = "Dark (solarized)", darkColorful = "Dark (colorful)", darkAmoled = "Dark (AMOLED)"

    var id: Self { self }

    /// System follows the device, with the black palette where black pixels are off.
    @MainActor func palette(dark: Bool) -> Palette {
        switch self {
        case .system: !dark ? .lightColorful : Self.trueBlack ? .darkAmoled : .darkColorful
        case .lightPlain: .lightPlain
        case .lightColorful: .lightColorful
        case .lightSolarized: .lightSolarized
        case .darkSolarized: .darkSolarized
        case .darkColorful: .darkColorful
        case .darkAmoled: .darkAmoled
        }
    }

    /// OLED and mini-LED screens go many times brighter than white; plain LCDs about twice at most.
    @MainActor private static let trueBlack = UIApplication.shared.connectedScenes.contains { ($0 as? UIWindowScene)?.screen.potentialEDRHeadroom ?? 1 > 3 }
}

extension EnvironmentValues {
    @Entry var palette = Palette.lightColorful
    /// Whether anything may move.
    @Entry var moves = true
}

/// The chosen palette for everything in a window; the Effects switch and Reduce Motion, which end every animation at once.
struct Themed: ViewModifier {
    @Environment(Preferences.self) private var prefs
    @Environment(\.colorScheme) private var scheme
    @Environment(\.accessibilityReduceMotion) private var still

    func body(content: Content) -> some View {
        let p = palette
        let moves = prefs.effects && !still
        content
            .foregroundStyle(p.text)
            .tint(p.accentInk)
            .environment(\.palette, p)
            .environment(\.moves, moves)
            .preferredColorScheme(prefs.theme == .system ? nil : p.dark ? .dark : .light)
            .transaction { if !moves { $0.disablesAnimations = true; $0.animation = nil } }
    }

    private var palette: Palette {
        var p = prefs.theme.palette(dark: scheme == .dark)
        if prefs.colorblind {
            p.online = Color(p.dark ? 0x60A5FA : 0x1D4ED8)
            p.recent = Color(p.dark ? 0xFB923C : 0xC2540A)
        }
        return p
    }
}

enum Radius {
    /// Small tags.
    static let xs: CGFloat = 4
    /// Thumbnails, chips inside cards.
    static let sm: CGFloat = 8
    /// Cards, tiles.
    static let md: CGFloat = 12
    /// Floating panels.
    static let lg: CGFloat = 22
}

enum Space {
    static let xs: CGFloat = 4
    static let sm: CGFloat = 6
    static let md: CGFloat = 8
    static let lg: CGFloat = 12
    static let xl: CGFloat = 16
    static let xxl: CGFloat = 24
}

/// The widest a card, a preview or a page of text gets.
let readableWidth: CGFloat = 720

/// A tile's least width: larger with very large text, which has to fit in, as on Android. At most what a small phone has room for.
func tileWidth(_ width: CGFloat, text scale: CGFloat) -> CGFloat { width * min(max(scale / 1.3, 1), 1.8) }

extension View {
    /// A page's ground, also under lists and forms.
    func page() -> some View { modifier(PageGround()) }

    /// A form's rows no wider than reads well, in the middle of a wide window.
    func readable() -> some View { modifier(Readable()) }

    /// A sentence above a form's first rows: text to read, not a heading.
    func leadText() -> some View { modifier(LeadText()) }

    /// Raised from the page: cards and groups.
    func card() -> some View { modifier(Card()) }
}

private struct Readable: ViewModifier {
    @State private var width: CGFloat = 0

    func body(content: Content) -> some View {
        // Margins of its own, not a narrower form: it still scrolls from the sides. None in a narrow window, which keeps the system's.
        content.contentMargins(.horizontal, width > readableWidth + 40 ? (width - readableWidth) / 2 : nil, for: .scrollContent)
            .onGeometryChange(for: CGFloat.self) { $0.size.width } action: { width = $0 }
    }
}

private struct LeadText: ViewModifier {
    @Environment(\.palette) private var p

    func body(content: Content) -> some View { content.font(.subheadline.weight(.regular)).foregroundStyle(p.textSecondary).textCase(nil) }
}

private struct PageGround: ViewModifier {
    @Environment(\.palette) private var p

    func body(content: Content) -> some View {
        content.scrollContentBackground(.hidden).background(p.background, ignoresSafeAreaEdges: .all)
            // By itself the bar only blurs what scrolls under it: rows and photos would be seen through the title and the tabs.
            .toolbarBackground(p.background, for: .navigationBar).toolbarBackgroundVisibility(.visible, for: .navigationBar)
    }
}

/// Over whatever is on the screen, and nothing of that is read through it.
struct Floating<S: InsettableShape>: ViewModifier {
    let shape: S
    @Environment(\.palette) private var p

    func body(content: Content) -> some View {
        content.background { shape.fill(p.surface3).shadow(color: .black.opacity(p.dark ? 0.5 : 0.18), radius: 10, y: 3) }
            .overlay { shape.strokeBorder(p.border).allowsHitTesting(false) }
    }
}

private struct Card: ViewModifier {
    @Environment(\.palette) private var p

    func body(content: Content) -> some View {
        let shape = RoundedRectangle(cornerRadius: Radius.md)
        // Lit faintly from its top edge and raised by a soft shadow; pure black stays pure black.
        content.background {
            shape.fill(p.surface1).shadow(color: .black.opacity(p.dark ? 0 : 0.12), radius: 3, y: 1.5)
                .overlay { shape.fill(LinearGradient(colors: [p.text.opacity(p.background == Color(0x000000) ? 0 : 0.045), .clear], startPoint: .top, endPoint: .bottom)) }
        }
        .overlay { RoundedRectangle(cornerRadius: Radius.md).strokeBorder(p.border) }
    }
}
