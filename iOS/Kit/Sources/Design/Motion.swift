import SwiftUI

// How things move and what they are made of, as on Android. The Effects switch and the system's Reduce Motion end all of it at once (`Themed`).

extension Animation {
    /// The one curve for what eases from one state to another.
    static let motion = Animation.timingCurve(0.2, 0, 0, 1, duration: 0.22)
    /// A small, quick overshoot for things that pop in: badges, marks, buttons.
    static let pop = Animation.spring(response: 0.26, dampingFraction: 0.6)
    /// A message on its way into the chat, and the others making room.
    static let message = Animation.spring(response: 0.34, dampingFraction: 0.8)
}

extension AnyTransition {
    static var pop: AnyTransition { .scale(scale: 0.6).combined(with: .opacity) }
    /// Out of the message box, or into it.
    static var fromBox: AnyTransition { .move(edge: .bottom).combined(with: .opacity) }

    /// A message grows out of its sender's corner.
    static func message(own: Bool) -> AnyTransition {
        .asymmetric(insertion: .scale(scale: 0.7, anchor: own ? .bottomTrailing : .bottomLeading).combined(with: .offset(y: 24)).combined(with: .opacity), removal: .opacity)
    }
}

/// Gives a little under the finger.
struct Press: ButtonStyle {
    func makeBody(configuration: Configuration) -> some View {
        let on = configuration.isPressed
        configuration.label.contentShape(.rect).scaleEffect(on ? 0.95 : 1).animation(on ? .easeOut(duration: 0.1) : .pop, value: on)
    }
}

extension ButtonStyle where Self == Press {
    static var press: Press { Press() }
}

extension View {
    /// One material for every bubble: fill, a soft sheen at the top, a rim that catches the light and, on light themes, a breath of shadow.
    func bubble(_ fill: Color, _ p: Palette, in shape: some InsettableShape) -> some View {
        background {
            // The shadow on the fill alone: on the whole, the sheen would cast its own, grey on the white.
            shape.fill(fill).shadow(color: .black.opacity(p.dark ? 0 : 0.16), radius: 1, y: 0.5)
                .overlay { shape.fill(LinearGradient(stops: [.init(color: .white.opacity(p.dark ? 0.05 : 0.3), location: 0), .init(color: .white.opacity(0), location: 0.6)], startPoint: .top, endPoint: .bottom)) }
        }
        .overlay { shape.strokeBorder(LinearGradient(colors: [.white.opacity(p.dark ? 0.16 : 0.9), p.dark ? .white.opacity(0.1) : .black.opacity(0.13)], startPoint: .top, endPoint: .bottom), lineWidth: 0.5).allowsHitTesting(false) }
    }

    /// The tile or row whose card is open: an accent rim and a light tint, eased in and out.
    func chosen(_ on: Bool, _ p: Palette, in shape: some InsettableShape) -> some View {
        overlay { ZStack { shape.fill(p.accent.opacity(0.12)); shape.strokeBorder(p.accent, lineWidth: 2) }.opacity(on ? 1 : 0).allowsHitTesting(false) }.animation(.motion, value: on)
    }
}

/// Three dots, one after the other lifted and lit.
struct Dots: View {
    @Environment(\.moves) private var moves
    @Environment(\.palette) private var p

    var body: some View {
        TimelineView(.animation(minimumInterval: 1.0 / 30, paused: !moves)) { time in
            let t = time.date.timeIntervalSinceReferenceDate.truncatingRemainder(dividingBy: 1.05) / 0.35
            HStack(spacing: 4) {
                ForEach(0..<3, id: \.self) { i in
                    let d = (t - Double(i) + 3).truncatingRemainder(dividingBy: 3)
                    let lift = moves && d < 1 ? sin(d * .pi) : 0
                    Circle().fill(p.textSecondary).frame(width: 7, height: 7).opacity(0.45 + 0.55 * lift).offset(y: -4 * lift)
                }
            }
        }
        .accessibilityElement()
        .accessibilityLabel("Typing")
    }
}
