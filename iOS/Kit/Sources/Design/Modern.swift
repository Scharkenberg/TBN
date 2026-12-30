import SwiftUI

// What came after iOS 18, each with what stands in for it before.

extension View {
    /// Liquid Glass; before iOS 26 a frosted pane with a fine rim.
    @ViewBuilder func glass(_ tint: Color? = nil, interactive: Bool = true, in shape: some Shape = Capsule()) -> some View {
        if #available(iOS 26, *) { glassEffect(.regular.tint(tint).interactive(interactive), in: shape) } else {
            background(tint.map { AnyShapeStyle($0) } ?? AnyShapeStyle(.regularMaterial), in: shape).overlay { shape.stroke(Color.primary.opacity(0.12), lineWidth: 0.5) }
        }
    }

    @ViewBuilder func glassButton(prominent: Bool = false) -> some View {
        if #available(iOS 26, *) {
            if prominent { buttonStyle(.glassProminent) } else { buttonStyle(.glass) }
        } else { buttonStyle(Frosted(prominent: prominent)) }
    }

    /// A bar the page scrolls under, on the page's own colour out to the edge of the screen: nothing is read through it. `clear`: over a map or a
    /// sheet of another colour. Before iOS 26 on the system's bar material.
    @ViewBuilder func bar(_ edge: VerticalEdge, clear: Bool = false, @ViewBuilder content: () -> some View) -> some View {
        if #available(iOS 26, *) { safeAreaBar(edge: edge) { content().modifier(BarGround(edge: edge, clear: clear)) } } else {
            safeAreaInset(edge: edge, spacing: 0) { content().frame(maxWidth: .infinity).background(.bar) }
        }
    }

    /// Before iOS 26 the title stands alone.
    @ViewBuilder func subtitle(_ text: String) -> some View {
        if #available(iOS 26, *) { navigationSubtitle(text) } else { self }
    }

    @ViewBuilder func tightLabel() -> some View {
        if #available(iOS 26, *) { labelIconToTitleSpacing(3) } else { self }
    }

    /// The tab bar makes room while the page scrolls down, from iOS 26.
    @ViewBuilder func shrinkingTabs() -> some View {
        if #available(iOS 26, *) { tabBarMinimizeBehavior(.onScrollDown) } else { self }
    }

    /// The title bar too, from iOS 27. Not on an iPad: what stands under it would move up behind the tabs and the clock.
    @ViewBuilder func shrinkingTitle() -> some View {
        if #available(iOS 27, *) { toolbarMinimizationBehavior(UIDevice.current.userInterfaceIdiom == .pad ? .never : .onScrollDown, for: .navigationBar) } else { self }
    }

    /// Swipe actions outside a `List`, from iOS 27; before, the same actions are in the row's menu only.
    @ViewBuilder func swipeable() -> some View {
        if #available(iOS 27, *) { swipeActionsContainer() } else { self }
    }
}

private struct BarGround: ViewModifier {
    let edge: VerticalEdge
    let clear: Bool
    @Environment(\.palette) private var p

    func body(content: Content) -> some View { content.frame(maxWidth: .infinity).background(clear ? .clear : p.background, ignoresSafeAreaEdges: edge == .top ? .top : .bottom) }
}

/// Glass shapes near each other, drawn as one.
struct GlassGroup<Content: View>: View {
    @ViewBuilder let content: Content

    var body: some View { if #available(iOS 26, *) { GlassEffectContainer { content } } else { content } }
}

private struct Frosted: ButtonStyle {
    let prominent: Bool
    @Environment(\.palette) private var p
    @Environment(\.isEnabled) private var enabled

    func makeBody(configuration: Configuration) -> some View {
        configuration.label
            .foregroundStyle(prominent ? p.onAccent : p.text)
            .padding(.horizontal, Space.lg).padding(.vertical, 7)
            .glass(prominent ? p.accent : nil)
            .opacity(!enabled ? 0.5 : configuration.isPressed ? 0.7 : 1)
    }
}
