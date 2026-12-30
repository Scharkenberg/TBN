import AVFoundation
import SwiftUI

public struct TwoBalloonsApp: App {
    @State private var app = AppModel.shared
    @Environment(\.scenePhase) private var phase

    /// Nothing the app plays muted stops the music of another; what plays aloud says so itself.
    public init() { try? AVAudioSession.sharedInstance().setCategory(.ambient) }

    public var body: some Scene {
        WindowGroup {
            Root().environment(app).environment(app.prefs)
        }
        .onChange(of: phase, initial: true) { app.phase(phase) }
    }
}

/// A window: the session's start, then the tabs; the lock over all of it.
private struct Root: View {
    @Environment(AppModel.self) private var app
    @Environment(\.scenePhase) private var phase
    @State private var notices = Notices()
    @SceneStorage("nav") private var kept = ""

    var body: some View {
        ZStack {
            switch app.start {
            case .loading: Waiting().page()
            case .login(let message): LoginView(message: message)
            case .failed(let message): Failed(message: message) { Task { await app.verify() } }.page()
            case .ready: Tabs(notices: notices, kept: $kept)
            }
        }
        .overlay(alignment: .top) { NoticeArea(notices: notices) }
        .environment(notices)
        .background {
            // Also while the app switcher shows the window.
            Cover(shown: app.lock.locked || phase != .active && (app.lock.on || app.prefs.discreet)) {
                LockView(lock: app.lock).modifier(Themed()).environment(app.prefs)
            }
        }
        .modifier(Themed())
        // Signed out: the next account starts at the start.
        .onChange(of: app.start) { if case .login = app.start { kept = "" } }
        .onChange(of: phase, initial: true) { if phase == .active { Task { await app.lock.ask() } } }
    }
}

private struct Tabs: View {
    let notices: Notices
    @Binding var kept: String
    @Environment(AppModel.self) private var app
    @State private var nav = Nav()
    @Namespace private var space

    var body: some View {
        TabView(selection: $nav.tab) {
            ForEach(AppTab.allCases) { tab in
                Tab(tab.rawValue, systemImage: tab.symbol, value: tab) {
                    if tab == .chats { ChatsView() } else {
                        NavigationStack(path: $nav.pages[tab, default: []]) { TabRoot(tab: tab).pages() }
                    }
                }
                .badge(tab == .chats ? app.chats.unread : 0)
            }
        }
        .tabViewStyle(.sidebarAdaptable)
        .tabBarMinimizeBehavior(.onScrollDown)
        .modifier(MemberAsks(ask: $nav.ask, notices: notices))
        .sheet(item: $nav.card) { card in
            MemberCard(card: card)
                .overlay(alignment: .top) { NoticeArea(notices: notices) }
                .navigationTransition(.zoom(sourceID: card.spot, in: space))
        }
        .environment(\.cardSpace, space)
        .environment(nav)
        .onAppear { nav.kept = kept }
        .task { for await news in app.chats.news.stream { tell(news) } }
        .onChange(of: nav.tab, moved)
        .onChange(of: nav.chat, moved)
        .onChange(of: nav.pages, moved)
    }

    /// Not while the list shows it anyway, or the lock covers the window. Discreet mode: only what kind it is.
    private func tell(_ n: ChatNews) {
        let chat = n.kind == .message || n.kind == .flash || n.kind == .reaction
        if app.lock.locked || chat && (app.chats.isShown("chats") && n.kind != .reaction || app.chats.isShown(n.tag)) { return }
        let (symbol, title) = switch n.kind {
        case .message: ("bubble.left.fill", "New message")
        case .flash: ("bolt.fill", "New flash")
        case .reaction: ("face.smiling", "New reaction")
        case .testimonial: ("quote.bubble.fill", "New testimonial")
        case .videoComment: ("text.bubble.fill", "New video comment")
        }
        let quiet = app.prefs.discreet
        notices.news = News(tag: n.tag, symbol: symbol, title: quiet ? title : n.name, text: quiet ? "" : n.text, avatar: quiet ? nil : n.avatar, count: quiet ? 1 : n.count) {
            if chat { nav.openChat(n.userUid) } else if n.kind == .testimonial { nav.open(.profile(app.uid)) } else {
                app.prefs.videoFilter.visited = VideoFilter.mine
                nav.jump(.videos)
            }
        }
    }

    private func moved() {
        kept = nav.kept
        notices.left()
    }
}

/// Each tab's first view. The later phases put theirs in.
private struct TabRoot: View {
    let tab: AppTab

    var body: some View {
        switch tab {
        case .members: MembersView()
        case .videos: VideosView()
        case .settings: SettingsView()
        default: ContentUnavailableView(tab.rawValue, systemImage: tab.symbol).page().navigationTitle(tab.rawValue)
        }
    }
}

extension View {
    /// Where the pages over a tab open.
    func pages() -> some View { navigationDestination(for: Page.self) { PageView(page: $0) } }
}

private struct PageView: View {
    let page: Page

    var body: some View {
        switch page {
        case .visits: PeopleView(kind: .visits)
        case .blocked: PeopleView(kind: .blocked)
        case .chat(let uid): ChatPage(userUid: uid)
        case .profile(let uid): ProfileView(uid: uid)
        case .video(let video): VideoView(video: video)
        case .setting(let setting): SettingPage(setting: setting)
        }
    }
}
