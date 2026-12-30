import SwiftUI

struct LoginView: View {
    private enum Focus { case email, password }

    /// Why the user is here again, shown as the first error.
    let message: String?
    @Environment(AppModel.self) private var app
    @Environment(\.palette) private var p
    @State private var email = ""
    @State private var password = ""
    @State private var busy = false
    @State private var error: String?
    @FocusState private var focus: Focus?

    private var ready: Bool { !busy && !email.trimmed.isEmpty && !password.isEmpty }

    var body: some View {
        ScrollView {
            VStack(spacing: Space.lg) {
                Text("Sign in").font(.title.bold()).frame(maxWidth: .infinity, alignment: .leading).accessibilityAddTraits(.isHeader)
                field { TextField("Email", text: $email).textContentType(.username).keyboardType(.emailAddress).textInputAutocapitalization(.never).autocorrectionDisabled().focused($focus, equals: .email) }
                    .submitLabel(.next)
                    .onSubmit { focus = .password }
                field { SecureField("Password", text: $password).textContentType(.password).focused($focus, equals: .password) }
                    .submitLabel(.go)
                    .onSubmit(signIn)
                if let error = error ?? message, !busy { Text(error).font(.footnote).foregroundStyle(p.error).frame(maxWidth: .infinity, alignment: .leading) }
                Button(action: signIn) { Text(busy ? "Signing in" : "Sign in").foregroundStyle(p.onAccent).frame(maxWidth: .infinity).padding(.vertical, Space.sm) }
                    .glassButton(prominent: true)
                    .tint(p.accent)
                    .disabled(!ready)
                // The site's own recovery, on its sign-in page.
                Link("Forgot password?", destination: URL(string: "\(site)/en/login")!).font(.subheadline).padding(.top, Space.xs)
            }
            .frame(maxWidth: 380)
            .padding(Space.xxl)
            .frame(maxWidth: .infinity)
        }
        .defaultScrollAnchor(.center, for: .alignment)
        .scrollBounceBehavior(.basedOnSize)
        .page()
    }

    private func field(@ViewBuilder _ content: () -> some View) -> some View {
        content().padding(.horizontal, Space.lg).frame(minHeight: 48).card()
    }

    private func signIn() {
        guard ready else { return }
        busy = true
        error = nil
        Task {
            await attempt({ error = $0 }) {
                try await app.site.login(email: email.trimmed, password: password)
                app.signedIn()
            }
            busy = false
        }
    }
}
