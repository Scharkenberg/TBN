import SwiftUI

struct SettingsView: View {
    @Environment(AppModel.self) private var app
    @Environment(Nav.self) private var nav
    @Environment(Notices.self) private var notices
    @Environment(\.openURL) private var openURL
    @Environment(\.palette) private var p
    @State private var premium = false
    @State private var tries = 0
    @State private var leaving = false

    var body: some View {
        @Bindable var prefs = app.prefs
        let account = app.site
        let known = account.lastSwitches
        ScrollViewReader { scroll in
            Form {
                Group {
                    Section("Status") {
                        SiteSwitch("Available now", "bolt.fill", known: known.available, tries: tries) { try await account.availableNow() } save: { try await app.setAvailable($0) }.id("top")
                        SiteSwitch("Invisible", "eye.slash", known: known.invisible, tries: tries) { try await account.invisible() } save: { try await account.setInvisible($0) }
                        Toggle(isOn: $prefs.showVisits) { RowLabel("Show my visits", "eye") }
                        SiteSwitch("Discreet mode", "circle.dotted", known: prefs.discreet, tries: tries) { try await app.readDiscreet() } save: { try await app.setDiscreet($0) }
                    }
                    Section("Me") {
                        link("My profile", "person", .profile(app.uid))
                        link("Edit profile", "pencil", .setting(.edit))
                        link("Media", "photo.on.rectangle", .setting(.media))
                        link("Location", "location", .setting(.location))
                        // Hiding the age is a premium option: without premium the switch stays put.
                        SiteSwitch("Show my age", "birthday.cake", known: known.ageShown, tries: premium ? tries + 1 : 0) { try await account.ageShown() } save: { try await account.setAgeShown($0) }.disabled(!premium)
                        link("Blocklist", "nosign", .blocked)
                    }
                    Section("App") {
                        link("Theme", "paintpalette", .setting(.theme), value: prefs.theme.rawValue)
                        link("Live messages", "antenna.radiowaves.left.and.right", .setting(.live), value: prefs.awake.rawValue)
                        Toggle(isOn: $prefs.notifyOpen) { RowLabel("Notify while open", "bell.badge") }
                        Toggle(isOn: $prefs.effects) { RowLabel("Effects", "sparkles") }
                        Toggle(isOn: $prefs.mapFavoritesFirst) { RowLabel("Favorites first on the map", "map") }
                        link("Site settings", "slider.horizontal.3", .setting(.site))
                        link("Storage", "internaldrive", .setting(.storage))
                        link("App lock", "lock.shield", .setting(.lock), value: app.lock.on ? app.lock.when.rawValue : "Off")
                        // One tap away while the lock is set.
                        if app.lock.on { Button { app.lock.close() } label: { RowLabel("Lock now", "lock") } }
                    }
                    Section("About") {
                        web("Help and contact", "questionmark.bubble", "en/help-contact")
                        web("Terms of use", "doc.text", "en/infos-cgu")
                    }
                    Section("Account") {
                        web("Export data", "square.and.arrow.down", "en/export-datas")
                        Button { leaving = true } label: { RowLabel("Sign out", "rectangle.portrait.and.arrow.right") }
                    }
                    Section { NavigationLink(value: Page.setting(.delete)) { RowLabel("Delete account", "trash").foregroundStyle(p.error) } } footer: {
                        // The notice the LGPL asks for the bundled encoder; its licence is in the app.
                        VStack(spacing: Space.xs) {
                            Text("TwoBalloons \(Bundle.main.infoDictionary?["CFBundleShortVersionString"] as? String ?? "")")
                            Link("Voice messages: LAME 3.100, LGPL 2", destination: URL(string: "https://lame.sourceforge.io")!)
                        }
                        .font(.caption).frame(maxWidth: .infinity).padding(.top, Space.xl)
                    }
                }
                .listRowBackground(p.row)
            }
            .foregroundStyle(p.text)
            .onChange(of: nav.again[.settings]) { withAnimation { scroll.scrollTo("top", anchor: .top) } }
        }
        .readable().page()
        .navigationTitle("Settings")
        .navigationBarTitleDisplayMode(.inline)
        .task(id: tries) { await attempt { premium = try await account.premium() } }
        .onAppear { tries += 1 }
        // A switch never stays dead.
        .onChange(of: app.online) { if app.online { tries += 1 } }
        .alert("Sign out?", isPresented: $leaving) {
            Button("Sign out", role: .destructive) { app.signOut() }
            Button("Cancel", role: .cancel) {}
        }
    }

    private func link(_ title: String, _ symbol: String, _ page: Page, value: String = "") -> some View {
        NavigationLink(value: page) {
            // Without a value nothing beside the name: with very large text it would take a line of its own.
            if value.isEmpty { RowLabel(title, symbol) } else { LabeledContent { FitText { Text(value) }.accessibilityLabel(value) } label: { RowLabel(title, symbol) } }
        }
    }

    private func web(_ title: String, _ symbol: String, _ path: String) -> some View {
        Button { openURL(URL(string: "\(site)/\(path)")!) } label: {
            HStack { RowLabel(title, symbol); Spacer(); Image(systemName: "arrow.up.right").font(.footnote).foregroundStyle(.secondary) }
        }
        .accessibilityHint("Opens the browser")
    }
}

/// A switch the site keeps: as last known from the first frame, then as the site has it; moved at once, and back when that fails.
private struct SiteSwitch: View {
    let title: String
    let symbol: String
    let known: Bool?
    /// Read again at each change; 0: not at all.
    let tries: Int
    let read: @MainActor () async throws -> Bool
    let save: @MainActor (Bool) async throws -> Void
    @Environment(Notices.self) private var notices
    @State private var on: Bool?
    @State private var saving = false

    init(_ title: String, _ symbol: String, known: Bool?, tries: Int, read: @escaping @MainActor () async throws -> Bool, save: @escaping @MainActor (Bool) async throws -> Void) {
        (self.title, self.symbol, self.known, self.tries, self.read, self.save) = (title, symbol, known, tries, read, save)
    }

    var body: some View {
        Toggle(isOn: Binding { on ?? known ?? false } set: { new in
            on = new
            saving = true
            Task {
                await attempt({
                    on = !new
                    notices.fail($0)
                }) { try await save(new) }
                saving = false
            }
        }) { RowLabel(title, symbol) }
        .disabled(saving || on ?? known == nil)
        .task(id: tries) {
            guard tries > 0, !saving else { return }
            await attempt {
                let new = try await read()
                // Unless the user moved it meanwhile.
                if !saving { on = new }
            }
        }
    }
}

struct SettingPage: View {
    let setting: Page.Setting
    @Environment(AppModel.self) private var app
    @Environment(\.palette) private var p

    var body: some View {
        let account = app.site
        switch setting {
        case .edit: SiteForm(title: "Edit profile", load: { try await account.profileForm() }, save: { try await account.saveProfile($0) }) { EmptyView() }
        case .site:
            @Bindable var prefs = app.prefs
            SiteForm(title: "Site settings", load: { try await account.settingsForm() }, save: { try await account.saveSettings($0) }, known: { v in
                // The two that also act in the app.
                if let on = v["daltonien"] { prefs.colorblind = on == "1" }
                if let on = v["chat_sound"] { prefs.chatSound = on == "1" }
            }) {
                Section("Chat list") {
                    Toggle(isOn: $prefs.moderatorsFirst) { RowLabel("Moderators on top", Rank.moderator.symbol) }
                    Toggle(isOn: $prefs.boostedFirst) { RowLabel("Boosted chats on top", Rank.boosted.symbol) }
                }
            }
        case .media: AlbumsView()
        case .location: LocationView()
        case .theme:
            @Bindable var prefs = app.prefs
            Form { Picker("Theme", selection: $prefs.theme) { ForEach(ThemeChoice.allCases) { Text($0.rawValue) } }.pickerStyle(.inline).labelsHidden().listRowBackground(p.row) }
                .readable().page().navigationTitle("Theme")
        case .live: LiveSettings()
        case .storage: StorageView()
        case .lock: LockSettings()
        case .delete: DeleteAccount()
        }
    }
}

private struct LiveSettings: View {
    @Environment(AppModel.self) private var app
    @Environment(\.palette) private var p
    @Environment(\.openURL) private var openURL

    var body: some View {
        @Bindable var prefs = app.prefs
        let choice = prefs.awake
        Form {
            Group {
                Section {
                    Picker("Stay awake with", selection: $prefs.awake) { ForEach(StayAwake.Choice.allCases) { Text($0.rawValue) } }.pickerStyle(.inline).labelsHidden()
                } header: {
                    HStack {
                        Text("Stay awake with")
                        Tag("Experimental", .accent)
                    }
                } footer: {
                    Text("iOS puts apps to sleep soon after you leave them. Messages then wait until it lets the app look again, which can take hours. With one of these the app stays awake, and they arrive right away.")
                }
                if choice.locates, app.awake.refused {
                    Section {
                        Button("Open iOS settings") { openURL(URL(string: UIApplication.openSettingsURLString)!) }
                    } footer: { Text("This needs location access, “While Using the App” is enough. Right now it's off, so the location can't keep the app awake.").foregroundStyle(p.error) }
                }
                if choice != .off {
                    Section("Good to know") {
                        Text("This will cost you battery, more than anything else in the app.")
                        if choice.locates { Text("iOS shows that the app is using your location. The app only does it to stay awake: while it's in the background, it doesn't send your location anywhere.") }
                        if choice.sounds { Text("The app plays a sound you can't hear. Your music and podcasts carry on as usual. After a phone call it may stop until you open the app again.") }
                        if choice == .both { Text("If iOS stops one of them, the other one keeps going. That's the safest choice, and the hungriest.") }
                        Text("If you swipe the app away or restart your device, open it once to get going again. iOS can still put it to sleep when it needs to, so a message may be late now and then.")
                    }
                }
            }
            .listRowBackground(p.row)
        }
        .readable().page()
        .navigationTitle("Live messages")
        .onChange(of: choice) { if choice.locates { app.awake.ask() } }
    }
}

private struct LockSettings: View {
    @Environment(AppModel.self) private var app
    @Environment(\.palette) private var p

    var body: some View {
        @Bindable var lock = app.lock
        Form {
            Section {
                Toggle("App lock", isOn: Binding { lock.on } set: { on in Task { await lock.turn(on) } }).disabled(!AppLock.available)
                if lock.on { Picker("Lock", selection: $lock.when) { ForEach(AppLock.When.allCases) { Text($0.rawValue) } } }
            } footer: { Text(AppLock.available ? "Opens with Face ID, Touch ID or the passcode." : "Set a passcode on the device first.") }
                .listRowBackground(p.row)
        }
        .readable().page()
        .navigationTitle("App lock")
    }
}

private struct StorageView: View {
    @Environment(AppModel.self) private var app
    @Environment(\.palette) private var p
    @State private var pictures = 0
    @State private var chats = 0

    var body: some View {
        Form {
            Section("On this device") {
                LabeledContent("Pictures and thumbnails") {
                    HStack(spacing: Space.lg) {
                        Text(pictures.formatted(.byteCount(style: .file)))
                        Button("Clear") {
                            app.pictures.clear()
                            measure()
                        }
                        .buttonStyle(.borderless).foregroundStyle(p.accentInk)
                    }
                }
                LabeledContent("Chats", value: chats.formatted(.byteCount(style: .file)))
            }
            .listRowBackground(p.row)
        }
        .readable().page()
        .navigationTitle("Storage")
        .onAppear(perform: measure)
    }

    private func measure() {
        pictures = app.pictures.size
        // Beside the file itself, what is not yet written into it.
        chats = ["", "-wal"].reduce(0) { $0 + ((try? URL(filePath: ChatDb.file.path + $1).resourceValues(forKeys: [.fileSizeKey]).fileSize) ?? 0) }
    }
}

private struct DeleteAccount: View {
    @Environment(AppModel.self) private var app
    @Environment(Notices.self) private var notices
    @Environment(\.palette) private var p
    @State private var reason = ""
    @State private var typed = ""
    @State private var busy = false

    var body: some View {
        Form {
            Group {
                Section {
                    TextField("Reason (optional)", text: $reason, axis: .vertical).lineLimit(1...5)
                    TextField("Type DELETE to confirm", text: $typed).textInputAutocapitalization(.characters).autocorrectionDisabled()
                } header: {
                    Text("Your profile, media and messages are removed from the site. Your email cannot sign up again for 30 days.").leadText()
                }
                Section {
                    Button("Delete account", role: .destructive) {
                        busy = true
                        Task {
                            await attempt(notices.fail) {
                                try await app.site.deleteAccount(reason: reason.trimmed)
                                app.signOut()
                            }
                            busy = false
                        }
                    }
                    .disabled(busy || typed.trimmed != "DELETE")
                }
            }
            .listRowBackground(p.row)
        }
        .readable().page()
        .navigationTitle("Delete account")
    }
}
