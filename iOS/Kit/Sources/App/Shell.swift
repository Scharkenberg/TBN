import AVFoundation
import CoreSpotlight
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
        .commands { TabKeys() }
        .backgroundTask(.appRefresh(Notifier.task)) { await AppModel.shared.notifier.check() }
    }
}

/// A window: the session's start, then the tabs; the lock over all of it.
private struct Root: View {
    @Environment(AppModel.self) private var app
    @Environment(\.scenePhase) private var phase
    @Environment(\.horizontalSizeClass) private var width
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
        // An iPad's wide window has the tab bar at the top: 44 pt under the clock, measured in a picture, and a gap of 12.
        .overlay(alignment: .top) { NoticeArea(notices: notices).padding(.top, UIDevice.current.userInterfaceIdiom == .pad && width == .regular ? 56 : 0) }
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
    @Environment(\.scenePhase) private var phase

    // In three parts: as one expression it is more than the compiler works out in time.
    var body: some View {
        window
            .onAppear { nav.kept = kept }
            .task { await app.notifier.ask() }
            .task { for await news in app.chats.news.stream { tell(news) } }
            .onChange(of: app.prefs.discreet || app.lock.on) { app.chats.index() }
            .onChange(of: app.arrival, initial: true) { arrived() }
            .onChange(of: phase) { arrived() }
            .onChange(of: nav.tab) { moved() }
            .onChange(of: nav.chat) { moved() }
            .onChange(of: nav.pages) { moved() }
    }

    private var tabs: some View {
        TabView(selection: $nav.tab) {
            ForEach(AppTab.allCases) { tab in
                Tab(LocalizedStringKey(tab.rawValue), systemImage: tab.symbol, value: tab) { content(tab) }.badge(tab == .chats ? app.chats.unread : 0)
            }
        }
        // Five tabs need no sidebar, and the chats have a list of their own there.
        .tabViewStyle(.tabBarOnly)
        .shrinkingTabs()
    }

    @ViewBuilder private func content(_ tab: AppTab) -> some View {
        if tab == .chats { ChatsView() } else { NavigationStack(path: nav.path(tab)) { TabRoot(tab: tab).pages() } }
    }

    private var window: some View {
        tabs
            .modifier(MemberAsks(ask: $nav.ask, notices: notices))
            .sheet(item: $nav.card) { card in
                MemberCard(card: card).overlay(alignment: .top) { NoticeArea(notices: notices) }
            }
            .environment(nav)
            .focusedSceneValue(\.nav, nav)
            .onOpenURL { if $0 == Outside.chats { app.arrival = .chats } }
            .onContinueUserActivity(chatActivity) { if let user = $0.chat { nav.openChat(user) } }
            .onContinueUserActivity(CSSearchableItemActionType) { if let user = $0.chat { nav.openChat(user) } }
    }

    /// Not while the list shows it anyway, or the lock covers the window. Discreet mode: only what kind it is.
    private func tell(_ n: ChatNews) {
        let chat = n.kind.chat
        if !app.front || app.lock.locked || chat && (app.chats.isShown("chats") && n.kind != .reaction || app.chats.isShown(n.tag)) { return }
        let quiet = app.prefs.discreet
        notices.news = News(tag: n.tag, symbol: n.kind.symbol, title: quiet ? n.kind.title : n.name, text: quiet ? "" : n.text, avatar: quiet ? nil : n.avatar, count: quiet ? 1 : n.count) { show(n.kind, n.userUid) }
    }

    private func show(_ kind: ChatNews.Kind, _ user: String) {
        switch kind {
        case .message, .flash, .reaction: nav.openChat(user)
        case .testimonial: nav.open(.profile(app.uid))
        case .visit: nav.open(.visits)
        case .videoComment:
            app.prefs.videoFilter.visited = VideoFilter.mine
            nav.jump(.videos)
        }
    }

    /// One window takes it, the one in front.
    private func arrived() {
        guard phase == .active, let to = app.arrival else { return }
        app.arrival = nil
        switch to {
        case .chats: nav.jump(.chats)
        case .chat(let user): nav.openChat(user)
        case .news(let kind, let user): show(kind, user)
        }
    }

    private func moved() {
        kept = nav.kept
        notices.left()
    }
}

/// Each tab's first view; the chats bring their own.
private struct TabRoot: View {
    let tab: AppTab

    var body: some View {
        switch tab {
        case .members: MembersView()
        case .videos: VideosView()
        case .settings: SettingsView()
        case .map: MapTab()
        case .chats: EmptyView()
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
