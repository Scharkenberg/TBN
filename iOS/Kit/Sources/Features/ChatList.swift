import SwiftUI

/// The Chats tab: the list, and the open chat beside it or over it.
struct ChatsView: View {
    @Environment(Nav.self) private var nav
    @Environment(\.palette) private var p

    var body: some View {
        NavigationSplitView {
            ChatList()
                .navigationSplitViewColumnWidth(min: 300, ideal: 340, max: 420)
                .containerBackground(p.background, for: .navigationSplitView)
        } detail: {
            NavigationStack(path: nav.path(.chats)) {
                Group {
                    if let chat = nav.chat { ChatPage(userUid: chat).id(chat) } else { ContentUnavailableView("No chat open", systemImage: "bubble.left.and.bubble.right").page() }
                }
                .pages()
            }
        }
        .navigationSplitViewStyle(.balanced)
        .background { TabBarRoom().frame(width: 1, height: 1) }
        // Behind the status bar too, which neither column reaches.
        .page()
    }
}

/// An iPad looks for a split view in a tab only when the tab is opened, and SwiftUI puts it there just after: the columns then stand too low,
/// with the tab bar's room twice, until the window turns. A change of size, undone before it is drawn, makes it look again.
/// A plain view, for a second controller in the tab would hide the split view from it for good.
private struct TabBarRoom: UIViewRepresentable {
    final class Mark: UIView {
        private var done = false

        override func didMoveToWindow() {
            super.didMoveToWindow()
            if window == nil || done || traitCollection.userInterfaceIdiom != .pad { return }
            done = true
            DispatchQueue.main.async {
                var next: UIResponder? = self
                while next != nil, !(next is UITabBarController) { next = next?.next }
                guard let bar = (next as? UITabBarController)?.view else { return }
                let frame = bar.frame
                for height in [frame.height - 1, frame.height] {
                    bar.frame.size.height = height
                    bar.layoutIfNeeded()
                }
            }
        }
    }

    func makeUIView(context: Context) -> Mark { Mark() }
    func updateUIView(_ view: Mark, context: Context) {}
}

private enum ChatFilter: String, CaseIterable, Identifiable {
    case all = "All chats", unread = "Unread", online = "Online", favorites = "Favorites"

    var id: Self { self }

    var symbol: String {
        switch self {
        case .all: "tray.full"
        case .unread: "envelope.badge"
        case .online: "circle.fill"
        case .favorites: "heart"
        }
    }

    var none: String {
        switch self {
        case .all: "No chats"
        case .unread: "No unread chats"
        case .online: "No one online"
        case .favorites: "No favorites"
        }
    }

    func has(_ c: Conversation) -> Bool {
        switch self {
        case .all: true
        case .unread: c.unread > 0
        case .online: c.online
        case .favorites: c.favorite
        }
    }
}

private struct ChatList: View {
    @Environment(AppModel.self) private var app
    @Environment(Nav.self) private var nav
    @Environment(Notices.self) private var notices
    @Environment(\.palette) private var p
    @AppStorage("chat_filter") private var filter = ChatFilter.all
    @State private var query = ""
    @State private var archiving: Conversation?

    var body: some View {
        @Bindable var nav = nav
        let chats = app.chats
        let shown = self.shown
        ScrollViewReader { scroll in
            List(selection: $nav.chat) {
                ForEach(shown, id: \.userUid) { c in
                    ChatRow(chat: c, place: chats.places[c.userUid], pinned: app.prefs.pinned.contains(c.uid), unsent: chats.unsent[c.uid])
                        .listRowBackground(nav.chat == c.userUid ? p.accentSoft : p.accent.opacity(c.unread > 0 ? 0.06 : 0))
                        .listRowSeparator(c.userUid == shown.first?.userUid ? .hidden : .automatic, edges: .top)
                        .listRowInsets(EdgeInsets(top: Space.md, leading: 16, bottom: Space.md, trailing: 16))
                        .swipeActions(edge: .leading) { pin(c).tint(p.accent) }
                        .swipeActions { Button("Delete", systemImage: "trash") { archiving = c }.tint(p.error) }
                        .contextMenu {
                            pin(c)
                            Button("Open profile", systemImage: "person") { nav.open(.profile(c.userUid)) }
                            Button("Delete chat", systemImage: "trash", role: .destructive) { archiving = c }
                        } preview: {
                            ChatPeek(chat: c, place: chats.places[c.userUid]).environment(app).environment(app.prefs).environment(\.palette, p).environment(nav)
                        }
                }
            }
            .listStyle(.plain)
            // A chat goes to its new place in sight; the first ones are just there.
            .animation(chats.read ? .motion : nil, value: shown.map(\.userUid))
            .refreshable {
                await app.locator.locateForPull(notices.fail)
                await chats.refresh()
            }
            .overlay {
                if shown.isEmpty {
                    if let error = chats.error { Failed(message: error) { Task { await chats.refresh() } } }
                    else if chats.all?.isEmpty ?? true, !chats.read { Waiting() }
                    else { ContentUnavailableView(filter.none, systemImage: "bubble.left.and.bubble.right") }
                }
            }
            .onChange(of: nav.again[.chats]) { if let first = shown.first { withAnimation { scroll.scrollTo(first.userUid, anchor: .top) } } }
        }
        .page()
        .navigationTitle("Chats")
        .shrinkingTitle()
        .navigationBarTitleDisplayMode(.inline)
        .searchable(text: $query, prompt: "Search")
        .toolbar {
            Menu("Show: \(filter.rawValue)", systemImage: filter == .all ? "line.3.horizontal.decrease" : filter.symbol) {
                Picker("Show", selection: $filter) { ForEach(ChatFilter.allCases) { Label($0.rawValue, systemImage: $0.symbol).tag($0) } }
            }
            .tint(filter == .all ? .primary : nil)
        }
        .alert("Delete chat?", item: $archiving) { c in
            Button("Delete", role: .destructive) {
                Task {
                    await attempt(notices.fail) {
                        try await chats.archive(c.uid)
                        if nav.chat == c.userUid { nav.chat = nil }
                    }
                }
            }
            Button("Cancel", role: .cancel) {}
        }
        .onChange(of: chats.error) { if let error = chats.error, !shown.isEmpty { notices.fail(error) } }
        .inView("chats")
        .task(id: app.front) { if app.front { await chats.live() } }
        // Partners' distances are from the place just left.
        .onChange(of: app.moves) { Task { await chats.findPlaces(ask: true) } }
    }

    private var shown: [Conversation] {
        let word = query.trimmed
        return app.chats.listed((app.chats.all ?? []).filter { filter.has($0) && (word.isEmpty || $0.name.localizedStandardContains(word)) })
    }

    private func pin(_ c: Conversation) -> some View {
        let on = app.prefs.pinned.contains(c.uid)
        return Button(on ? "Unpin" : "Pin", systemImage: on ? "pin.slash" : "pin") {
            withAnimation { if on { app.prefs.pinned.remove(c.uid) } else { app.prefs.pinned.insert(c.uid) } }
        }
    }
}

private struct ChatRow: View {
    let chat: Conversation
    let place: String?
    let pinned: Bool
    let unsent: String?
    @Environment(\.palette) private var p

    var body: some View {
        let c = chat
        let new = c.unread > 0
        HStack(spacing: Space.lg) {
            CardLink(uid: c.userUid) { Avatar(url: c.avatar, presence: c.online ? .online : .offline) }.accessibilityLabel("Profile card")
            VStack(alignment: .leading, spacing: 2) {
                HStack(spacing: Space.sm) {
                    NameAge(name: c.name, age: c.age).layoutPriority(1)
                    // Only the room left between name and time, where 48 points are: a place that comes later fades in and moves nothing.
                    Color.clear.frame(height: 0)
                        .overlay(alignment: .trailing) {
                            if let place {
                                ViewThatFits(in: .horizontal) {
                                    Tag(place).frame(idealWidth: 48, maxWidth: 120, alignment: .trailing)
                                    Color.clear
                                }
                                .transition(.opacity)
                            }
                        }
                        .animation(.motion, value: place == nil)
                    if c.rank != .none { Image(systemName: c.rank.symbol).font(.caption).foregroundStyle(p.accentInk).accessibilityLabel(c.rank.label) }
                    if pinned { Image(systemName: "pin.fill").font(.caption).foregroundStyle(p.textSecondary).accessibilityLabel("Pinned") }
                    Text(Moment(from: c.lastDate, to: c.lastDate).label(short: true)).font(.caption).foregroundStyle(new ? p.accentInk : p.textSecondary).fixedSize()
                }
                HStack(spacing: Space.xs) {
                    if unsent != nil { Image(systemName: "clock").font(.caption).foregroundStyle(p.textSecondary).accessibilityLabel("Not sent yet") }
                    else if c.lastFromMe { Ticks(read: c.lastRead).font(.caption) }
                    if c.flash, unsent == nil { Image(systemName: "bolt.fill").font(.caption).foregroundStyle(p.accentInk).accessibilityLabel("Flash") }
                    SmileyText(unsent ?? c.preview).font(.subheadline.weight(new ? .medium : .regular)).foregroundStyle(new ? p.text : p.textSecondary).lineLimit(1)
                    Spacer(minLength: 0)
                    if new { Tag(countLabel(c.unread), .solid(p.accent), round: true).accessibilityLabel("\(c.unread) unread").transition(.pop) }
                }
                .animation(.pop, value: c.unread)
            }
        }
        .accessibilityElement(children: .combine)
    }
}

/// The end of a chat as the chat itself shows it: nothing is fetched or marked read. A last message only the list knows closes it.
private struct ChatPeek: View {
    let chat: Conversation
    let place: String?
    @Environment(AppModel.self) private var app
    @Environment(\.palette) private var p
    @State private var rows: [ThreadRow] = []

    var body: some View {
        VStack(alignment: .leading, spacing: 0) {
            HStack(spacing: Space.lg) {
                Avatar(url: chat.avatar, presence: chat.online ? .online : .offline, size: AvatarSize.sm)
                VStack(alignment: .leading) {
                    Text(chat.name).font(.subheadline.weight(.semibold))
                    Whereabouts(chat: chat, presence: chat.online ? .online : .offline, place: place).foregroundStyle(p.textSecondary)
                }
            }
            .padding(Space.lg)
            Divider()
            LastOf(height: 400) {
                VStack(spacing: 0) {
                    ForEach(rows.isEmpty ? ThreadRow.rows([last], me: app.uid) : rows) { row in
                        switch row {
                        case .day(let t): DayLabel(t: t)
                        case .msg(let r): MessageBubble(row: r, name: chat.name, width: 300).frame(maxWidth: .infinity, alignment: r.own ? .trailing : .leading).padding(.top, r.first ? Space.md : 2)
                        }
                    }
                }
                .padding(Space.md)
            }
            .clipped()
        }
        // An iPad gives it less: it shrinks then, where a fixed size would be cut off.
        .frame(minWidth: 0, idealWidth: 360, maxWidth: 360)
        .background(p.background)
        .foregroundStyle(p.text)
        .task {
            var stored = await app.db.messages(chat.uid, limit: 12).makeAsyncIterator()
            guard let cached = await stored.next() else { return }
            var all = cached
            if cached.first?.date ?? 0 < chat.lastDate { all.insert(last, at: 0) }
            rows = ThreadRow.rows(all, me: app.uid)
        }
    }

    /// As the list knows it.
    private var last: Message {
        Message(id: 0, conversationUid: chat.uid, senderUid: chat.lastFromMe ? app.uid : chat.userUid, date: chat.lastDate, text: chat.preview, type: chat.flash ? "flash" : "text", read: chat.lastRead, postId: "last")
    }
}

/// As tall as what it shows, up to `height` or what there is; of more than that, the end.
private struct LastOf: Layout {
    let height: CGFloat

    func sizeThatFits(proposal: ProposedViewSize, subviews: Subviews, cache: inout ()) -> CGSize {
        let whole = subviews[0].sizeThatFits(ProposedViewSize(width: proposal.width, height: nil))
        return CGSize(width: whole.width, height: min(whole.height, height, proposal.height ?? height))
    }

    func placeSubviews(in bounds: CGRect, proposal: ProposedViewSize, subviews: Subviews, cache: inout ()) {
        subviews[0].place(at: CGPoint(x: bounds.minX, y: bounds.maxY), anchor: .bottomLeading, proposal: ProposedViewSize(width: bounds.width, height: nil))
    }
}

/// Under a chat's name: when last online, exact where the list told it, and where. A place that comes later fades in behind.
struct Whereabouts: View {
    let chat: Conversation
    let presence: Presence
    let place: String?

    var body: some View {
        HStack(spacing: 0) {
            Text(presence != .online && chat.lastSeen > 0 ? seen(seenTime(chat.lastSeen)) : presence.label).layoutPriority(1)
            if let place { Text(" · \(place)").transition(.opacity) }
        }
        .font(.caption)
        .lineLimit(1)
        .animation(.motion, value: place == nil)
    }
}
