import LocalAuthentication
import SwiftUI
import UniformTypeIdentifiers

/// "TwoBalloons" in the share sheet: a text, a link, photos or videos into one of the chats.
@objc(ShareController)
final class ShareController: UIViewController {
    override func viewDidLoad() {
        super.viewDidLoad()
        let items = (extensionContext?.inputItems as? [NSExtensionItem] ?? []).flatMap { $0.attachments ?? [] }
        let host = UIHostingController(rootView: ShareView(items: items) { [weak self] in self?.extensionContext?.completeRequest(returningItems: nil) })
        addChild(host)
        host.view.frame = view.bounds
        host.view.autoresizingMask = [.flexibleWidth, .flexibleHeight]
        view.addSubview(host.view)
        host.didMove(toParent: self)
    }
}

private struct ShareView: View {
    let items: [NSItemProvider]
    let close: () -> Void
    @State private var site: Site?
    @State private var chats: [Conversation]?
    @State private var query = ""
    @State private var chosen: Conversation?
    @State private var sending = false
    @State private var progress = 0.0
    @State private var error: String?

    private var shown: [Conversation] { (chats ?? []).filter { query.isEmpty || $0.name.localizedStandardContains(query) } }

    var body: some View {
        NavigationStack {
            List(shown) { c in
                Button { chosen = c } label: {
                    LabeledContent { Text(c.age) } label: { Text(c.name) }.contentShape(.rect)
                }
                .buttonStyle(.plain)
            }
            .disabled(sending)
            .overlay {
                if let error { ContentUnavailableView(error, systemImage: "exclamationmark.bubble") } else if progress > 0 { ProgressView(value: progress).padding(.horizontal, 60) } else if chats == nil || sending { ProgressView() } else if shown.isEmpty { ContentUnavailableView("No chats", systemImage: "bubble.left.and.bubble.right") }
            }
            .searchable(text: $query)
            .navigationTitle("Send to")
            .navigationBarTitleDisplayMode(.inline)
            .toolbar { ToolbarItem(placement: .cancellationAction) { Button("Cancel", systemImage: "xmark", action: close) } }
            .alert(Text("Send to \(chosen?.name ?? "")?"), item: $chosen) { c in
                Button("Send") { send(to: c) }
                Button("Cancel", role: .cancel) {}
            }
            .task { await load() }
        }
    }

    private func load() async {
        // The app lock stands before the names here too.
        if Shared.defaults.bool(forKey: "lock") {
            let lock = LAContext()
            if lock.canEvaluatePolicy(.deviceOwnerAuthentication, error: nil), (try? await lock.evaluatePolicy(.deviceOwnerAuthentication, localizedReason: "Unlock TwoBalloons")) != true { return close() }
        }
        do {
            let site = try await signedInSite()
            self.site = site
            chats = try await site.chat.cards(Array(site.chat.heads().prefix(60)))
        } catch { self.error = error.friendly }
    }

    private func send(to c: Conversation) {
        guard let site else { return }
        (sending, error, progress) = (true, nil, 0)
        Task {
            do {
                var (words, added): ([String], [String]) = ([], [])
                for item in items {
                    if [UTType.image, .movie].contains(where: { item.hasItemConformingToTypeIdentifier($0.identifier) }) {
                        let file = try await item.load(Upload.self)
                        defer { try? FileManager.default.removeItem(at: file.file) }
                        added += try await site.albums.add(file) { done in Task { @MainActor in progress = done } }
                    } else if item.hasItemConformingToTypeIdentifier(UTType.url.identifier) { words.append(try await item.load(URL.self).absoluteString) } else { words.append(try await item.load(String.self)) }
                }
                if !added.isEmpty { try await site.chat.sendMedia(c.uid, to: c.userUid, added, expiring: false) }
                if !words.isEmpty { try await site.chat.send(c.uid, to: c.userUid, words.joined(separator: "\n")) }
                close()
            } catch {
                self.error = error.friendly
                sending = false
            }
        }
    }
}

private extension NSItemProvider {
    @MainActor func load<T: Transferable & Sendable>(_ type: T.Type) async throws -> T {
        try await withCheckedThrowingContinuation { c in _ = loadTransferable(type: type) { c.resume(with: $0) } }
    }
}
