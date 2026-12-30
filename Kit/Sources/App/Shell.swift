import SwiftUI

public struct TwoBalloonsApp: App {
    @State private var app = AppModel.shared
    @Environment(\.scenePhase) private var phase

    public init() {}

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

    var body: some View {
        TabView(selection: $nav.tab) {
            ForEach(AppTab.allCases) { tab in
                Tab(tab.rawValue, systemImage: tab.symbol, value: tab) {
                    NavigationStack(path: $nav.pages[tab, default: []]) {
                        TabRoot(tab: tab).navigationDestination(for: Page.self) { PageView(page: $0) }
                    }
                }
                .badge(tab == .chats ? app.unread : 0)
            }
        }
        .tabViewStyle(.sidebarAdaptable)
        .tabBarMinimizeBehavior(.onScrollDown)
        .environment(nav)
        .onAppear { nav.kept = kept }
        .onChange(of: nav.tab, moved)
        .onChange(of: nav.pages, moved)
    }

    private func moved() {
        kept = nav.kept
        notices.left()
    }
}

/// Each tab's first view. The later phases put theirs in.
private struct TabRoot: View {
    let tab: AppTab

    var body: some View { ContentUnavailableView(tab.rawValue, systemImage: tab.symbol).page().navigationTitle(tab.rawValue) }
}

private struct PageView: View {
    let page: Page

    var body: some View { ContentUnavailableView("Not here yet", systemImage: "hammer").page() }
}
