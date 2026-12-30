import LocalAuthentication
import SwiftUI

/// The app lock, on this device only: Face ID, Touch ID or the passcode opens it.
@MainActor @Observable
final class AppLock {
    enum When: String, CaseIterable, Identifiable {
        case launch = "At launch", leaving = "On leaving"
        var id: Self { self }
    }

    private(set) var on = UserDefaults.standard.bool(forKey: "lock")
    var when = UserDefaults.standard.string(forKey: "lock_when").flatMap { When(rawValue: $0) } ?? .leaving {
        didSet { UserDefaults.standard.set(when.rawValue, forKey: "lock_when") }
    }
    private(set) var locked = UserDefaults.standard.bool(forKey: "lock")
    /// The system's own check came up since the app was last left: once by itself, then on a tap.
    private var asked = false

    /// Without a passcode there is nothing to check with.
    static var available: Bool { LAContext().canEvaluatePolicy(.deviceOwnerAuthentication, error: nil) }

    private func passed(_ reason: String) async -> Bool { (try? await LAContext().evaluatePolicy(.deviceOwnerAuthentication, localizedReason: reason)) ?? false }

    func left() {
        asked = false
        if on, when == .leaving { locked = true }
    }

    /// By hand. It opens again on a tap, not by itself.
    func close() { (locked, asked) = (true, true) }

    func ask() async {
        guard locked, !asked else { return }
        asked = true
        await unlock()
    }

    func unlock() async {
        // The passcode was removed since: the device is open to all, and so is the app.
        if !Self.available { keep(false) }
        if !on { locked = false } else if await passed("Unlock TwoBalloons") { locked = false }
    }

    /// On and off alike only for who can open it.
    func turn(_ on: Bool) async {
        if await passed(on ? "Turn the app lock on" : "Turn the app lock off") { keep(on) }
    }

    private func keep(_ on: Bool) {
        self.on = on
        UserDefaults.standard.set(on, forKey: "lock")
    }
}

/// What stands before the app while it is locked, or while the app switcher shows it.
struct LockView: View {
    let lock: AppLock
    @Environment(\.palette) private var p

    var body: some View {
        VStack(spacing: Space.xl) {
            Image(systemName: "lock.fill").font(.system(size: 40)).foregroundStyle(p.accentInk)
            if lock.locked {
                Text("TwoBalloons is locked").font(.headline)
                Button("Unlock") { Task { await lock.unlock() } }.buttonStyle(.glass)
            }
        }
        .frame(maxWidth: .infinity, maxHeight: .infinity)
        .page()
    }
}

/// A window of its own over this one: over its sheets and viewers too, which no view inside it can be.
struct Cover<Content: View>: UIViewRepresentable {
    let shown: Bool
    @ViewBuilder let content: Content

    final class Anchor: UIView {
        var over: UIWindow?
        var place: () -> Void = {}

        override func didMoveToWindow() {
            super.didMoveToWindow()
            place()
        }

        func lift() {
            over?.isHidden = true
            over = nil
        }
    }

    func makeUIView(context: Context) -> Anchor { Anchor() }

    func updateUIView(_ anchor: Anchor, context: Context) {
        anchor.place = { [unowned anchor, shown, content] in
            guard shown, let scene = anchor.window?.windowScene else { return anchor.lift() }
            guard anchor.over == nil else { return }
            let over = UIWindow(windowScene: scene)
            over.windowLevel = UIWindow.Level(UIWindow.Level.alert.rawValue + 1)
            over.rootViewController = UIHostingController(rootView: content)
            over.accessibilityViewIsModal = true
            // The keyboard is in a window above every other.
            anchor.window?.endEditing(true)
            over.isHidden = false
            anchor.over = over
        }
        anchor.place()
    }

    static func dismantleUIView(_ anchor: Anchor, coordinator: ()) { anchor.lift() }
}
