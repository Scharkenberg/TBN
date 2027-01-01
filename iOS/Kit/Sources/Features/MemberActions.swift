import SwiftUI

/// What is asked before something is done to a member: which flash, whether to block, what to report.
struct MemberAsk: Identifiable {
    enum Kind { case flash, block, report }

    let kind: Kind
    let uid: String
    let name: String
    let id = UUID()
}

/// A member's menu: the profile page's actions without opening it. For oneself the profile and the map only.
struct MemberMenu: View {
    let member: Member
    @Environment(AppModel.self) private var app
    @Environment(Nav.self) private var nav
    @Environment(Notices.self) private var notices

    var body: some View {
        let other = member.uid != app.uid
        Button("Open profile", systemImage: "person") { nav.open(.profile(member.uid)) }
        if other {
            Button("Message", systemImage: "bubble.left") { nav.open(.chat(member.uid)) }
            let on = app.isFavorite(member)
            Button(on ? "Remove from favorites" : "Add to favorites", systemImage: on ? "heart.slash" : "heart") {
                act { try await app.toggleFavorite(member.uid) }
            }
            Button("Send a flash", systemImage: "bolt") { ask(.flash) }
        }
        ShowOnMap(uid: member.uid)
        if other {
            Divider()
            Button("Report", systemImage: "flag") { ask(.report) }
            Button("Block", systemImage: "nosign", role: .destructive) { ask(.block) }
        }
    }

    private func ask(_ kind: MemberAsk.Kind) { nav.ask = MemberAsk(kind: kind, uid: member.uid, name: member.name) }

    private func act(_ work: @escaping @MainActor () async throws -> Void) { Task { await attempt(notices.fail, work) } }
}

struct ShowOnMap: View {
    let uid: String
    @Environment(AppModel.self) private var app
    @Environment(Nav.self) private var nav
    @Environment(Notices.self) private var notices

    var body: some View {
        Button("Show on map", systemImage: "map") {
            Task {
                await attempt(notices.fail) {
                    guard let place = try await app.site.profiles.location(uid) else { return notices.say("Location hidden") }
                    nav.mapTarget = place
                    nav.jump(.map)
                }
            }
        }
    }
}

/// The flash, block and report questions, the same wherever they come up.
struct MemberAsks: ViewModifier {
    @Binding var ask: MemberAsk?
    let notices: Notices
    @Environment(AppModel.self) private var app

    func body(content: Content) -> some View {
        content
            .alert("Block \(ask?.name ?? "")?", isPresented: Binding { ask?.kind == .block } set: { if !$0 { ask = nil } }, presenting: ask) { asked in
                Button("Block", role: .destructive) {
                    Task {
                        await attempt(notices.fail) {
                            try await app.block(asked.uid)
                            notices.say("Blocked")
                        }
                    }
                }
                Button("Cancel", role: .cancel) {}
            }
            .sheet(item: Binding { ask?.kind == .block ? nil : ask } set: { ask = $0 }) { asked in
                if asked.kind == .flash { FlashSheet(uid: asked.uid, notices: notices) } else {
                    ReportSheet { type, message, mine in
                        try await app.site.profiles.report(asked.uid, type, message, photosAreMine: mine)
                        notices.say("Report sent")
                    }
                }
            }
    }
}

private struct FlashSheet: View {
    let uid: String
    let notices: Notices
    @Environment(AppModel.self) private var app
    @Environment(\.dismiss) private var dismiss
    @Environment(\.palette) private var p
    @State private var texts: [Choice]?
    @State private var error: String?

    var body: some View {
        NavigationStack {
            ZStack {
                if let texts {
                    List(texts) { text in
                        Button(text.label) {
                            dismiss()
                            Task {
                                await attempt(notices.fail) {
                                    try await app.site.profiles.flash(uid, text.id)
                                    notices.say("Flash sent")
                                }
                            }
                        }
                        .foregroundStyle(p.text)
                        .listRowBackground(p.row)
                    }
                    .overlay { if texts.isEmpty { ContentUnavailableView("No flash texts", systemImage: "bolt") } }
                } else if let error { Failed(message: error) { Task { await load() } } } else { Waiting() }
            }
            .page()
            .navigationTitle("Send a flash")
            .navigationBarTitleDisplayMode(.inline)
            .toolbar { ToolbarItem(placement: .cancellationAction) { Button("Cancel", systemImage: "xmark") { dismiss() } } }
            .task { await load() }
        }
        .presentationDetents([.medium, .large])
    }

    private func load() async {
        error = nil
        await attempt({ error = $0 }) { texts = try await app.site.profiles.flashTexts(uid) }
    }
}

/// A member's or a video's.
struct ReportSheet: View {
    let send: @MainActor (_ type: String, _ message: String, _ photosAreMine: Bool?) async throws -> Void
    @Environment(\.dismiss) private var dismiss
    @Environment(\.palette) private var p
    @State private var type: String?
    @State private var message = ""
    @State private var mine: Bool?
    @State private var busy = false
    @State private var error: String?

    var body: some View {
        NavigationStack {
            Form {
                Section {
                    Picker("Reason", selection: $type) { ForEach(reportTypes) { Text($0.label).tag(Optional($0.id)) } }.pickerStyle(.inline).labelsHidden()
                } header: { Text("Serious cases only. False reports can get you banned.").leadText() }
                .listRowBackground(p.row)
                if type == stolenPhotos {
                    Section("Whose photos?") {
                        Picker("Whose photos?", selection: $mine) {
                            Text("Mine").tag(Optional(true))
                            Text("Someone else's").tag(Optional(false))
                        }
                        .pickerStyle(.inline).labelsHidden()
                    }
                    .listRowBackground(p.row)
                }
                Section {
                    TextField("Details", text: $message, axis: .vertical).lineLimit(3...8)
                } footer: { if let error { Text(error).foregroundStyle(p.error) } }
                .listRowBackground(p.row)
            }
            .page()
            .navigationTitle("Report")
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .cancellationAction) { Button("Cancel", systemImage: "xmark") { dismiss() } }
                ToolbarItem(placement: .confirmationAction) {
                    Button("Send") {
                        busy = true
                        Task {
                            await attempt({ error = $0 }) {
                                try await send(type!, message.trimmed, mine)
                                dismiss()
                            }
                            busy = false
                        }
                    }
                    .disabled(busy || type == nil || message.trimmed.isEmpty || type == stolenPhotos && mine == nil)
                }
            }
        }
        // What was written would be lost by a careless swipe.
        .interactiveDismissDisabled(!message.isEmpty)
    }
}
