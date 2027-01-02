import SwiftUI

/// The chat with a member: known at once from the list, else opened on the site first.
struct ChatPage: View {
    let userUid: String
    @Environment(AppModel.self) private var app
    @Environment(Notices.self) private var notices
    @State private var model: ThreadModel?
    @State private var error: String?
    @State private var tries = 0

    var body: some View {
        ZStack {
            if let model { ThreadView(model: model) } else if let error { Failed(message: error) { tries += 1 }.page() } else { Waiting().page() }
        }
        .onAppear { if model == nil, let c = app.chats.all?.first(where: { $0.userUid == userUid }) { model = ThreadModel(app, c, notices) } }
        .task(id: tries) {
            guard model == nil else { return }
            error = nil
            await attempt({ error = $0 }) { model = ThreadModel(app, try await app.chats.open(with: userUid), notices) }
        }
    }
}

private struct ThreadView: View {
    let model: ThreadModel
    @Environment(AppModel.self) private var app
    @Environment(Nav.self) private var nav
    @Environment(Notices.self) private var notices
    @Environment(\.palette) private var p
    @Environment(\.horizontalSizeClass) private var width
    /// The chat's row, followed here too: a chat begun just now is not in the list yet.
    @State private var chat: Conversation?
    @State private var replyTo: Message?
    @State private var viewing: Viewing?
    @State private var opening = false
    @State private var deleting: Message?
    @State private var archiving = false
    @State private var showMedia = false
    /// The private file of what is viewed once.
    @State private var once: URL?

    var body: some View {
        MessageList(model: model, name: chat?.name ?? "", open: open, reply: { replyTo = $0 }, delete: { deleting = $0 })
            .page()
            .safeAreaInset(edge: .top) { if model.suspicious { warning } }
            .bar(.bottom) { Composer(model: model, partner: chat?.name ?? "", replyTo: $replyTo) }
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .principal) { header }
                ToolbarItem(placement: .primaryAction) { menu.tint(.primary) }
            }
            // A phone's message box takes the tab bar's place.
            .toolbarVisibility(width == .compact ? .hidden : .automatic, for: .tabBar)
            .inView(model.uid)
            .userActivity(chatActivity) { [user = model.userUid] in $0.userInfo = ["user": user] }
            // Out of sight nothing is read, and the other member is not told it was.
            .task(id: app.front) { if app.front { await model.live() } }
            .task(id: model.window) { await model.follow() }
            .onChange(of: model.outbox.pending) { model.arrange() }
            .task {
                for await c in await app.db.conversationStream(model.uid) {
                    // Its chat gone, deleted or blocked, here or by the other member: it closes.
                    if c == nil, chat != nil { nav.close(chat: model.userUid) }
                    chat = c
                }
            }
            .alert("Delete message?", item: $deleting) { m in
                Button("Delete", role: .destructive) { model.delete(m) }
                Button("Cancel", role: .cancel) {}
            }
            .alert("Delete chat?", isPresented: $archiving) {
                Button("Delete", role: .destructive) { Task { await attempt(notices.fail) { try await app.chats.archive(model.uid) } } }
                Button("Cancel", role: .cancel) {}
            }
            .sheet(isPresented: $showMedia) {
                MediaSheet(model: model) { m in
                    showMedia = false
                    open(m)
                }
            }
            .fullScreenCover(item: $viewing, onDismiss: {
                if let once { try? FileManager.default.removeItem(at: once) }
                once = nil
            }) { MediaViewer($0) }
    }

    /// Media to view once is fetched once into a private file: shown and saved from there, deleted on closing.
    private func open(_ m: Message) {
        if opening || m.deleted || m.mediaRef.isEmpty || m.expiring && m.viewed && m.senderUid != app.uid { return }
        opening = true
        Task {
            if !m.expiring { viewing = await model.gallery(from: m) } else {
                await attempt(notices.fail) {
                    let (file, _) = try await app.site.session.http.download(from: must(URL(string: try await app.site.chat.mediaURL(m)), "Media"))
                    let own = URL.temporaryDirectory.appending(path: "\(UUID()).\(m.video ? "mp4" : "img")")
                    try FileManager.default.moveItem(at: file, to: own)
                    once = own
                    viewing = Viewing(pages: [MediaPage(video: m.video, once: true) { own.absoluteString }]) { model.viewed(m) }
                }
            }
            opening = false
        }
    }

    private var header: some View {
        HStack(spacing: Space.md) {
            if let c = chat ?? app.chats.all?.first(where: { $0.uid == model.uid }) {
                CardLink(uid: c.userUid) { Avatar(url: c.avatar, presence: model.presence, size: AvatarSize.sm) }.accessibilityLabel("Profile card")
                Button { nav.open(.profile(c.userUid)) } label: {
                    VStack(alignment: .leading, spacing: 0) {
                        Text(c.name).font(.subheadline.weight(.semibold))
                        // Always a line, so the name never moves.
                        if model.typing { Text("typing…").font(.caption).foregroundStyle(p.accentInk) }
                        else { Whereabouts(chat: c, presence: model.presence, place: app.chats.places[c.userUid]).foregroundStyle(p.textSecondary) }
                    }
                    .lineLimit(1)
                    // The bar centres it: with a width of its own, "typing…" or a place that comes later does not shift it.
                    .frame(minWidth: 160, alignment: .leading)
                }
                .buttonStyle(.plain)
                .accessibilityHint("Opens the profile")
            }
        }
    }

    private var menu: some View {
        Menu("More", systemImage: "ellipsis") {
            if let c = chat {
                let pinned = app.prefs.pinned.contains(c.uid)
                Button(pinned ? "Unpin" : "Pin", systemImage: pinned ? "pin.slash" : "pin") { if pinned { app.prefs.pinned.remove(c.uid) } else { app.prefs.pinned.insert(c.uid) } }
                Button("Media", systemImage: "photo.on.rectangle") { showMedia = true }
                Button(c.favorite ? "Remove from favorites" : "Add to favorites", systemImage: c.favorite ? "heart.slash" : "heart") {
                    Task { await attempt(notices.fail) { try await app.toggleFavorite(c.userUid) } }
                }
                Divider()
                Button("Report", systemImage: "flag") { nav.ask = MemberAsk(kind: .report, uid: c.userUid, name: c.name) }
                Button("Block", systemImage: "nosign", role: .destructive) { nav.ask = MemberAsk(kind: .block, uid: c.userUid, name: c.name) }
                Button("Delete chat", systemImage: "trash", role: .destructive) { archiving = true }
            }
        }
    }

    private var warning: some View {
        VStack(alignment: .leading, spacing: Space.md) {
            Label("This member seems suspicious. Keep your contact details private.", systemImage: "exclamationmark.shield").font(.footnote)
            HStack {
                Button("Report") { nav.ask = MemberAsk(kind: .report, uid: model.userUid, name: chat?.name ?? "") }.tint(p.error)
                Button("Dismiss") { model.suspicious = false }
            }
            .buttonStyle(.bordered).controlSize(.small)
        }
        .padding(Space.lg)
        .frame(maxWidth: .infinity, alignment: .leading)
        .card()
        .padding(.horizontal, Space.md)
    }
}

private struct MessageList: View {
    let model: ThreadModel
    let name: String
    let open: (Message) -> Void
    let reply: (Message) -> Void
    let delete: (Message) -> Void
    @Environment(\.palette) private var p
    @State private var position = ScrollPosition(idType: String.self)
    @State private var atEnd = true
    /// Left at its end by the user, it stays there whatever happens to its size: the keyboard, a turn, a while in the background.
    @State private var stays = true
    @State private var width: CGFloat = 320
    /// Its room: width, height and what the keyboard takes.
    @State private var room: [CGFloat] = []
    /// Its room changes: where it comes to rest meanwhile says nothing about where the user wants to be.
    @State private var settling = false

    var body: some View {
        ScrollViewReader { reader in
            list.onChange(of: model.toEnd) { Task { await showEnd(reader) } }
                // When its room has settled, at once; then with a glide, which finds the end also where rows not drawn yet were guessed too low or
                // too high. Mostly there is nothing left to glide.
                .task(id: room) {
                    for glide in [false, true] {
                        guard (try? await Task.sleep(for: .milliseconds(glide ? 300 : 100))) != nil else { return }
                        if stays, let end { withAnimation(glide ? .spring(duration: 0.3) : nil) { reader.scrollTo(end, anchor: .bottom) } }
                    }
                    settling = false
                    if atEnd { stays = true }
                }
        }
    }

    private var end: String? { model.typing ? "typing" : model.rows?.last?.id }

    /// Once the new row is laid out, and again once the keyboard and the message box have their size. By the row and not through `position`:
    /// that one does nothing when it was last sent to the end too.
    private func showEnd(_ reader: ScrollViewProxy) async {
        stays = true
        for wait in [50, 350] {
            try? await Task.sleep(for: .milliseconds(wait))
            guard let end else { return }
            withAnimation(.spring(duration: 0.3)) { reader.scrollTo(end, anchor: .bottom) }
        }
    }

    @ViewBuilder private var list: some View {
        let rows = model.rows ?? []
        ScrollView {
            LazyVStack(spacing: 0) {
                ForEach(rows) { row in
                    Group {
                        switch row {
                        case .day(let t): DayLabel(t: t)
                        case .msg(let r): Bubble(model: model, row: r, name: name, width: width, open: open, reply: reply, delete: delete).padding(.top, r.first ? Space.md : 2)
                        }
                    }
                    // The end is where the last row ends, not where the content does: that is a guess while rows above are not drawn.
                    .background(alignment: .bottom) {
                        if row.id == rows.last?.id {
                            Color.clear.frame(height: 1)
                                .onGeometryChange(for: Bool.self) { 1 - ($0.bounds(of: .named("messages"))?.maxY ?? 0) < 80 } action: { atEnd = $0 }
                                // Left in one jump, it is gone before it can tell.
                                .onDisappear { if model.rows?.last?.id == row.id { atEnd = false } }
                        }
                    }
                    .onAppear { if rows.prefix(6).contains(where: { $0.id == row.id }) { model.older() } }
                    .transition(row.arrival)
                }
                if model.typing { TypingDots().frame(maxWidth: .infinity, alignment: .leading).padding(.top, Space.md).transition(.message(own: false)).id("typing") }
            }
            .scrollTargetLayout()
            .padding(.horizontal, Space.lg)
        }
        .contentMargins(.vertical, Space.md, for: .scrollContent)
        // Opens on its end and stays there as rows, the keyboard or the message box grow; older ones come in above without moving it.
        .defaultScrollAnchor(.bottom)
        .scrollPosition($position, anchor: .bottom)
        .coordinateSpace(.named("messages"))
        .scrollDismissesKeyboard(.interactively)
        .onScrollPhaseChange { _, phase in if phase == .interacting { stays = false } else if phase == .idle, !settling { stays = atEnd } }
        .onScrollGeometryChange(for: [CGFloat].self) { [$0.containerSize.width, $0.containerSize.height, $0.contentInsets.bottom] } action: { (settling, room) = (true, $1) }
        // As far as 86 % of the row, short of a stripe too long to read on a wide screen.
        .onGeometryChange(for: CGFloat.self) { $0.size.width } action: { width = min(($0 - 2 * Space.lg) * 0.86, 520) }
        .overlay { if rows.isEmpty { if model.synced { ContentUnavailableView("No messages yet", systemImage: "bubble.left") } else { Waiting() } } }
        .overlay(alignment: .bottomTrailing) {
            if !atEnd, !rows.isEmpty {
                Button("Latest", systemImage: "chevron.down") { model.toEnd += 1 }
                    .labelStyle(.iconOnly).glassButton().padding(Space.lg).transition(.pop)
            }
        }
        .animation(.pop, value: atEnd)
        .animation(.message, value: model.typing)
        .onChange(of: rows.last) { old, new in
            guard let old, let new, old.id != new.id else { return }
            var mine = false
            if case .msg(let r) = new { mine = r.own }
            if stays || mine { model.toEnd += 1 }
        }
    }
}

private extension ThreadRow {
    var arrival: AnyTransition { if case .msg(let r) = self { .message(own: r.own) } else { .opacity } }
}

private struct TypingDots: View {
    @Environment(\.palette) private var p

    var body: some View {
        Dots().padding(.horizontal, Space.lg).padding(.vertical, 14).bubble(p.bubbleOther, p, in: .rect(cornerRadius: 18))
    }
}

/// A `MessageBubble` in the thread: swiped to reply, tapped, held for its menu.
private struct Bubble: View {
    let model: ThreadModel
    let row: ThreadRow.Msg
    let name: String
    let width: CGFloat
    let open: (Message) -> Void
    let reply: (Message) -> Void
    let delete: (Message) -> Void
    @Environment(AppModel.self) private var app
    @Environment(Notices.self) private var notices
    @Environment(\.palette) private var p
    @State private var shift: CGFloat = 0

    private let mark: CGFloat = 56

    var body: some View {
        let m = row.m
        let side: HorizontalAlignment = row.own ? .trailing : .leading
        VStack(alignment: side, spacing: Space.xs) {
            bubble
                .offset(x: shift)
                // The arrow in the space the bubble leaves, growing in as the swipe nears the mark.
                .background(alignment: .trailing) { Image(systemName: "arrowshape.turn.up.left.fill").foregroundStyle(p.accentInk).opacity(-shift / mark).scaleEffect(0.6 - 0.4 * max(shift / mark, -1)).padding(.trailing, Space.md) }
            if let pending = row.pending, pending.failed {
                HStack {
                    Button("Not sent · Retry") { model.outbox.retry(pending) }.tint(p.error)
                    Button("Discard", systemImage: "xmark") { model.outbox.discard(pending) }.labelStyle(.iconOnly).tint(p.textSecondary)
                }
                .font(.caption).buttonStyle(.borderless)
            }
            if row.asks {
                HStack {
                    Button("Accept", systemImage: "video.fill") { model.outbox.send("Yes, let's do it", replyTo: m) }.foregroundStyle(p.onAccent).glassButton(prominent: true).tint(p.accent)
                    Button("Refuse", systemImage: "xmark") { model.outbox.send("Not now, sorry", replyTo: m) }.glassButton()
                }
                .font(.subheadline)
            }
            if !m.reacts.isEmpty, !m.deleted {
                Text(reacted.joined(separator: " ")).font(.footnote).padding(.horizontal, Space.md).padding(.vertical, 2).bubble(p.bubbleOther, p, in: .capsule).transition(.pop)
            }
        }
        .frame(maxWidth: .infinity, alignment: row.own ? .trailing : .leading)
        .animation(.pop, value: m.reacts)
        .contentShape(.rect)
        // To the left for both sides: to the right the system goes back.
        .simultaneousGesture(
            DragGesture(minimumDistance: 20)
                .onChanged { drag in
                    guard !m.deleted, row.pending == nil, shift != 0 || drag.translation.width < -20 && abs(drag.translation.height) < 12 else { return }
                    shift = min(max(drag.translation.width + 20, -76), 0)
                }
                .onEnded { _ in
                    if shift <= -mark { reply(m) }
                    withAnimation(.spring(duration: 0.3)) { shift = 0 }
                }
        )
        .sensoryFeedback(.impact, trigger: shift <= -mark) { $1 }
        .accessibilityElement(children: .contain)
    }

    private var reacted: [String] { row.m.reacts.split(separator: ",").compactMap { Int($0) }.filter { reactions.indices.contains($0 - 1) }.map { reactions[$0 - 1] } }

    @ViewBuilder private var bubble: some View {
        let m = row.m
        let opens = !m.mediaRef.isEmpty && !m.deleted
        let look = MessageBubble(row: row, name: name, width: width, translation: model.translations[m.postId], plays: row.pending == nil)
            .contentShape(.contextMenuPreview, MessageBubble.shape(row))
        if let pending = row.pending {
            if pending.failed { look.onTapGesture { model.outbox.retry(pending) }.accessibilityHint("Retries") } else { look }
        } else if opens {
            look.onTapGesture { open(m) }.accessibilityAddTraits(.isButton).contextMenu { menu }
        } else {
            look.contextMenu { menu }
        }
    }

    @ViewBuilder private var menu: some View {
        let m = row.m
        Section(dateTime(m.date) + (row.own && m.readAt > 0 ? "\nRead " + dateTime(m.readAt) : "")) {
            if !m.deleted {
                let mine = m.reaction(own: row.own)
                Picker("React", selection: Binding { mine } set: { model.react(m, $0) }) {
                    ForEach(Array(reactions.enumerated()), id: \.offset) { i, emoji in Label { Text(emoji) } icon: { Emoji.image(emoji) }.tag(i + 1) }
                }
                .pickerStyle(.palette)
                .paletteSelectionEffect(.automatic)
                if mine > 0 { Button("Remove reaction", systemImage: "face.dashed") { model.react(m, 0) } }
                Button("Reply", systemImage: "arrowshape.turn.up.left") { reply(m) }
                if !m.text.isEmpty {
                    Button("Copy", systemImage: "doc.on.doc") {
                        UIPasteboard.general.string = m.text
                        notices.say("Copied")
                    }
                    if model.translations[m.postId] == nil { Button("Translate", systemImage: "translate") { model.translate(m) } }
                }
                // What the other member sent to view once is saved from the viewer's private copy only.
                if !m.mediaRef.isEmpty, !m.expiring || row.own { Button("Save to Photos", systemImage: "square.and.arrow.down") { save(m) } }
                if let url = URL(string: m.audio), !m.audio.isEmpty { ShareLink(item: url) { Label("Share", systemImage: "square.and.arrow.up") } }
                if row.own { Button("Delete", systemImage: "trash", role: .destructive) { delete(m) } }
            }
        }
    }

    private func save(_ m: Message) {
        Task { await app.save(video: m.video, notices) { try await app.site.chat.mediaURL(m) } }
    }
}

/// An emoji as a picture: a palette in a menu shows only those.
@MainActor
private enum Emoji {
    private static var drawn: [String: Image] = [:]

    static func image(_ emoji: String) -> Image {
        if let known = drawn[emoji] { return known }
        let text = NSAttributedString(string: emoji, attributes: [.font: UIFont.systemFont(ofSize: 26)])
        let image = Image(uiImage: UIGraphicsImageRenderer(size: text.size()).image { _ in text.draw(at: .zero) }.withRenderingMode(.alwaysOriginal))
        drawn[emoji] = image
        return image
    }
}

/// Media of the cached conversation, newest first.
/// The chat's photos and videos, newest first; older ones come as its end is reached.
private struct MediaSheet: View {
    let model: ThreadModel
    /// One to view once, in the chat.
    let open: (Message) -> Void
    @Environment(AppModel.self) private var app
    @Environment(\.palette) private var p
    @State private var all: [Message]?
    @State private var viewing: Viewing?

    var body: some View {
        TileSheet(title: "Media", items: all, id: \.postId, empty: "No media", older: model.hasMore ? model.olderMedia : nil) { m in
            Button { if m.expiring { open(m) } else { Task { viewing = await model.gallery(from: m) } } } label: {
                if m.expiring, m.senderUid != app.uid { p.media.overlay { VStack(spacing: Space.xs) { Image(systemName: "timer").font(.title2); Text(m.video ? "Video" : "Photo").font(.caption) }.foregroundStyle(p.onMedia) } }
                else { Picture(url: m.photoUrl).background(p.media).overlay { if m.video { PlayMark() } } }
            }
            .buttonStyle(.plain)
            .accessibilityLabel(m.expiring ? m.kind : m.video ? "Video" : "Photo")
        } action: { EmptyView() }
        .task { for await media in await app.db.media(model.uid) { all = media } }
        .fullScreenCover(item: $viewing) { MediaViewer($0) }
    }
}

/// A sheet of square tiles to pick from.
struct TileSheet<Item, Tile: View, Action: View>: View {
    let title: String
    /// nil while loading.
    let items: [Item]?
    let id: KeyPath<Item, String>
    let empty: String
    /// Where there may be more than `items`: fetches it.
    var older: (@MainActor () async throws -> Void)?
    @ViewBuilder let tile: (Item) -> Tile
    @ViewBuilder let action: Action
    @ScaledMetric(relativeTo: .subheadline) private var textScale: CGFloat = 1
    @Environment(\.dismiss) private var dismiss

    var body: some View {
        NavigationStack {
            ScrollView {
                LazyVGrid(columns: [GridItem(.adaptive(minimum: tileWidth(104, text: textScale)), spacing: Space.xs)], spacing: Space.xs) {
                    Section {
                        ForEach(items ?? [], id: id) { tile($0).aspectRatio(1, contentMode: .fill).clipShape(.rect(cornerRadius: Radius.md)) }
                    } footer: {
                        if let older, let items { Older(count: items.count, look: older) }
                    }
                }
                .padding(Space.md)
            }
            .overlay { if let items { if items.isEmpty, older == nil { ContentUnavailableView(empty, systemImage: "photo") } } else { Waiting() } }
            .page()
            .navigationTitle(title)
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .cancellationAction) { Button("Close", systemImage: "xmark") { dismiss() } }
                ToolbarItem(placement: .confirmationAction) { action }
            }
        }
        .presentationDetents([.medium, .large])
    }
}

/// In sight at the end of the tiles: looks further back, and by a tap when that brought nothing.
private struct Older: View {
    let count: Int
    let look: @MainActor () async throws -> Void
    @Environment(\.palette) private var p
    @State private var tries = 0
    @State private var looking = true
    @State private var error: String?

    var body: some View {
        VStack(spacing: Space.md) {
            if looking { ProgressView() } else {
                if let error { Text(error).font(.footnote).foregroundStyle(p.error) }
                Button("Load older") { tries += 1 }.glassButton()
            }
        }
        .frame(maxWidth: .infinity, minHeight: 56)
        .task(id: "\(count) \(tries)") {
            (looking, error) = (true, nil)
            await attempt({ error = $0 }) { try await look() }
            if !Task.isCancelled { looking = false }
        }
    }
}
