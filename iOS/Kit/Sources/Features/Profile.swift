import SwiftUI

/// A member's page: photos, who they are, testimonials. Only here a visit can be told, and only with "Show my visits".
struct ProfileView: View {
    let uid: String
    @Environment(AppModel.self) private var app
    @Environment(Nav.self) private var nav
    @Environment(Notices.self) private var notices
    @Environment(\.palette) private var p
    @Environment(\.horizontalSizeClass) private var width
    @State private var profile: Profile?
    @State private var error: String?
    @State private var tries = 0
    @State private var readAt = 0
    /// Told once each time the page is opened, as on the site.
    @State private var visited = false
    /// nil: not known yet; empty: the member shows no position.
    @State private var distance: String?
    @State private var at = 0
    @State private var viewing: Viewing?
    @State private var writing = false
    @State private var deleting: Comment?
    @State private var more = false
    @State private var link: Link?

    private struct Link: Identifiable {
        let url: String
        var id: String { url }
    }

    /// The page opened again shows at once what it last showed.
    private var shown: Profile? { profile ?? app.site.profiles.seen(uid) }

    var body: some View {
        ZStack {
            if let pr = shown { content(pr) } else if let error { Failed(message: error) { tries += 1 } } else { Waiting() }
        }
        .frame(maxWidth: .infinity, maxHeight: .infinity)
        .page()
        .navigationTitle(shown?.member.name ?? "")
        // The name stands right under the photos or beside them.
        .toolbar(removing: .title)
        .navigationBarTitleDisplayMode(.inline)
        .toolbar { if let pr = shown { actions(pr) } }
        .task(id: tries) { if tries > 0 || now - readAt > 120_000 { await load() } }
        .task(id: app.moves) { distance = await app.distance(to: uid) ?? "" }
        .onChange(of: app.prefs.discreet) { if !app.prefs.discreet { tries += 1 } }
        .onChange(of: app.blocked) { if app.blocked.contains(uid), nav.top == .profile(uid) { nav.back() } }
        .fullScreenCover(item: $viewing) { MediaViewer($0) }
        .sheet(isPresented: $writing) {
            Testimonial(uid: uid) {
                notices.say("Published")
                tries += 1
            }
        }
        .sheet(item: $link) { ShareSheet(items: [$0.url]).presentationDetents([.medium, .large]) }
        .alert("Delete testimonial?", item: $deleting) { c in
            Button("Delete", role: .destructive) {
                act {
                    try await app.site.profiles.deleteComment(c.id, on: uid)
                    change { pr in
                        pr.comments.removeAll { $0.id == c.id }
                        pr.commentCount = max(pr.commentCount - 1, 0)
                    }
                }
            }
            Button("Cancel", role: .cancel) {}
        }
        .inView(uid == app.uid ? ChatEvent.Kind.comment.rawValue : "profile")
    }

    private func load() async {
        error = nil
        await attempt({
            error = $0
            if shown != nil { notices.fail($0) }
        }) {
            let new = try await app.site.profiles.profile(uid)
            profile = new
            app.site.profiles.keep(new)
            app.saw(new.member)
            readAt = now
            if app.prefs.showVisits, !new.own, !visited {
                visited = true
                try? await app.site.profiles.visit(new)
            }
        }
    }

    private func act(_ work: @escaping @MainActor () async throws -> Void) { Task { await attempt(notices.fail, work) } }

    /// What is shown now is what shows next time.
    private func change(_ change: (inout Profile) -> Void) {
        guard var pr = shown else { return }
        change(&pr)
        profile = pr
        app.site.profiles.keep(pr)
    }

    @ToolbarContentBuilder private func actions(_ pr: Profile) -> some ToolbarContent {
        if pr.own {
            ToolbarItem(placement: .primaryAction) { Button("Share", systemImage: "square.and.arrow.up") { act { link = Link(url: try await app.site.profiles.shareLink()) } } }
        } else {
            ToolbarItemGroup(placement: .primaryAction) {
                FavoriteButton(member: pr.member)
                Button("Message", systemImage: "bubble.left") { nav.open(.chat(uid)) }.tint(.primary)
                Menu("More", systemImage: "ellipsis") {
                    Button("Send a flash", systemImage: "bolt") { nav.ask = MemberAsk(kind: .flash, uid: uid, name: pr.member.name) }
                    ShowOnMap(uid: uid)
                    Divider()
                    Button("Report", systemImage: "flag") { nav.ask = MemberAsk(kind: .report, uid: uid, name: pr.member.name) }
                    Button("Block", systemImage: "nosign", role: .destructive) { nav.ask = MemberAsk(kind: .block, uid: uid, name: pr.member.name) }
                }
                .tint(.primary)
            }
        }
    }

    /// The photos head the page, or stand beside the details where there is room.
    private func content(_ pr: Profile) -> some View {
        ScrollView {
            LazyVStack(alignment: .leading, spacing: Space.md) {
                if width == .regular {
                    HStack(alignment: .top, spacing: Space.xl) {
                        photos(pr).clipShape(.rect(cornerRadius: Radius.lg)).frame(maxWidth: 460)
                        details(pr).frame(maxWidth: .infinity, alignment: .leading)
                    }
                    .padding(Space.xl)
                } else {
                    photos(pr)
                    details(pr).padding(.horizontal, Space.xl)
                }
                testimonials(pr)
            }
            .padding(.bottom, Space.xl)
            .frame(maxWidth: 1000)
            .frame(maxWidth: .infinity)
        }
        .refreshable { await load() }
    }

    private func photos(_ pr: Profile) -> some View {
        TabView(selection: $at) {
            if pr.photos.isEmpty { Picture(url: pr.member.avatar) }
            ForEach(Array(pr.photos.enumerated()), id: \.element.id) { i, photo in
                Button { view(pr, i) } label: {
                    // The viewer opens on these same copies.
                    Picture(url: photoFile(photo.url, "medium")).overlay { if photo.video { PlayMark() } }
                }
                .buttonStyle(.plain)
                .accessibilityLabel("\(photo.video ? "Video" : "Photo") \(i + 1) of \(pr.photos.count)")
                .tag(i)
            }
        }
        .tabViewStyle(.page(indexDisplayMode: .never))
        .aspectRatio(1, contentMode: .fit)
        .background(p.media)
        // The photos melt into the page at their foot.
        .overlay { LinearGradient(colors: [.clear, p.background], startPoint: UnitPoint(x: 0.5, y: 0.78), endPoint: .bottom).allowsHitTesting(false) }
        .overlay(alignment: .bottomTrailing) { if pr.photos.count > 1 { Tag("\(at + 1)/\(pr.photos.count)", .media).padding(Space.lg) } }
    }

    private func view(_ pr: Profile, _ start: Int) {
        viewing = Viewing(pages: pr.photos.map { photo in
            MediaPage(preview: photoFile(photo.url, "medium"), video: photo.video) { try await photo.video ? app.site.profiles.videoURL(photo) : photoFile(photo.url, "large") }
        }, start: start)
    }

    private func details(_ pr: Profile) -> some View {
        let m = pr.member
        let status = pr.own && m.presence == .offline ? "Invisible" : seenLabel(m, inChat: app.chats.seen[uid]).nonEmpty ?? m.presence.label
        return VStack(alignment: .leading, spacing: Space.md) {
            HStack(spacing: Space.sm) {
                Text(m.name).font(.title2.weight(.semibold)).accessibilityAddTraits(.isHeader)
                if !m.age.isEmpty { Tag(m.age, .accent) }
                NowNew(member: m)
                Marks(member: m, favorite: false)
            }
            HStack(spacing: Space.sm) {
                Circle().fill(m.presence.color(p)).frame(width: 8, height: 8)
                Text([status, m.city].filter { !$0.isEmpty }.joined(separator: " · ")).font(.footnote).foregroundStyle(p.textSecondary)
            }
            .accessibilityElement(children: .combine)
            ViewThatFits(in: .horizontal) {
                HStack(spacing: Space.sm) { tags(pr) }
                VStack(alignment: .leading, spacing: Space.sm) { tags(pr) }
            }
            if !pr.socials.isEmpty { Socials(socials: pr.socials, links: true) }
            if !m.presentation.isEmpty { HashtagText(text: m.presentation) { nav.search($0, app.prefs) }.font(.subheadline) }
        }
    }

    @ViewBuilder private func tags(_ pr: Profile) -> some View {
        ForEach([pr.member.pumping, pr.member.mobility, pr.serology].filter { !$0.isEmpty }, id: \.self) { Tag($0) }
        // Always there on someone else's profile, its place kept until known.
        if !pr.own { Tag(distance?.nonEmpty ?? "Distance hidden", distance?.nonEmpty == nil ? .plain : .accent).opacity(distance == nil ? 0 : 1) }
    }

    @ViewBuilder private func testimonials(_ pr: Profile) -> some View {
        HStack(spacing: Space.md) {
            Image(systemName: "quote.opening").font(.footnote.weight(.bold)).foregroundStyle(p.accentInk).frame(width: 32, height: 32).background(p.accentSoft, in: .circle)
            Text("Testimonials").font(.headline).accessibilityAddTraits(.isHeader)
            if pr.commentCount > 0 { Tag("\(pr.commentCount)") }
            Spacer()
            if !pr.own { Button("Write", systemImage: "square.and.pencil") { writing = true }.glassButton().accessibilityLabel("Write a testimonial") }
        }
        .padding(.horizontal, Space.xl).padding(.top, Space.lg)
        if pr.comments.isEmpty {
            Text("No testimonials yet").font(.subheadline).foregroundStyle(p.textSecondary).frame(maxWidth: .infinity).padding(Space.xl).card().padding(.horizontal, Space.lg)
        }
        ForEach(pr.comments) { c in CommentCard(comment: c) { deleting = c }.padding(.horizontal, Space.lg) }
        if pr.moreComments {
            Button("More testimonials", systemImage: "chevron.down") {
                more = true
                act {
                    defer { more = false }
                    let (next, left) = try await app.site.profiles.moreComments(uid, from: pr.comments.count)
                    change {
                        $0.comments += next
                        $0.moreComments = left
                    }
                }
            }
            .glassButton().disabled(more).frame(maxWidth: .infinity)
        }
    }
}

/// Asked first whether the user may: the site wants a chat with the member before.
private struct Testimonial: View {
    let uid: String
    let done: () -> Void
    @Environment(AppModel.self) private var app
    @Environment(\.dismiss) private var dismiss
    @Environment(\.palette) private var p
    @State private var allowed: Bool?
    @State private var text = ""
    @State private var error: String?
    @State private var busy = false
    @State private var tries = 0
    @FocusState private var typing: Bool

    var body: some View {
        NavigationStack {
            ZStack {
                switch allowed {
                case true?:
                    Form {
                        Section { TextField("Your words", text: $text, axis: .vertical).lineLimit(5...12).focused($typing) } footer: { if let error { Text(error).foregroundStyle(p.error) } }
                            .listRowBackground(p.surface1)
                    }
                    .onAppear { typing = true }
                case false?: ContentUnavailableView("Chat with this member first", systemImage: "bubble.left.and.bubble.right")
                case nil: if let error { Failed(message: error) { tries += 1 } } else { Waiting() }
                }
            }
            .frame(maxWidth: .infinity, maxHeight: .infinity)
            .page()
            .navigationTitle("Testimonial")
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .cancellationAction) { Button("Cancel", systemImage: "xmark") { dismiss() } }
                if allowed == true { ToolbarItem(placement: .confirmationAction) { Button("Publish", action: publish).disabled(busy || text.trimmed.isEmpty) } }
            }
            .task(id: tries) {
                error = nil
                await attempt({ error = $0 }) { allowed = try await app.site.profiles.canComment(uid) }
            }
        }
        .presentationDetents([.medium, .large])
        .interactiveDismissDisabled(!text.isEmpty)
    }

    private func publish() {
        busy = true
        Task {
            await attempt({ error = $0 }) {
                try await app.site.profiles.comment(uid, text.trimmed)
                dismiss()
                done()
            }
            busy = false
        }
    }
}

/// The system's share sheet, for what is known only once asked for.
struct ShareSheet: UIViewControllerRepresentable {
    let items: [Any]

    func makeUIViewController(context: Context) -> UIActivityViewController { UIActivityViewController(activityItems: items, applicationActivities: nil) }
    func updateUIViewController(_ controller: UIActivityViewController, context: Context) {}
}
