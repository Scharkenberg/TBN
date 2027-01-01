import SwiftUI

/// A member at a glance, over whatever is open: marks and last seen, a strip of photos, the facts, the bio and the actions. Opening it is no
/// visit: only the full profile can tell one.
struct MemberCard: View {
    let card: OpenCard
    @Environment(AppModel.self) private var app
    @Environment(Nav.self) private var nav
    @Environment(Notices.self) private var notices
    @Environment(\.palette) private var p
    @State private var fresh: Member?
    @State private var photos: [Photo] = []
    @State private var distance: String?
    @State private var error: String?
    @State private var tries = 0
    @State private var readAt = 0
    /// What it says, the actions, and the room a phone leaves for its home bar.
    @State private var facts: CGFloat = 250
    @State private var foot: CGFloat = 54
    @State private var home: CGFloat = 0
    @State private var width: CGFloat = 390

    var body: some View {
        ZStack {
            if let m = fresh ?? card.member { content(m) } else if let error { Failed(message: error) {
                readAt = 0
                tries += 1
            } } else { Waiting() }
        }
        .onGeometryChange(for: CGFloat.self) { $0.safeAreaInsets.bottom } action: { home = $0 }
        .onGeometryChange(for: CGFloat.self) { $0.size.width } action: { width = $0 }
        // As high as what it says; only a long bio can be pulled further up. A sheet's height is without the home bar's room.
        .presentationDetents(facts > 560 ? [.height(560 + foot - home), .large] : [.height(facts + foot - home)])
        .presentationBackground(p.surface1)
        .presentationDragIndicator(.visible)
        .task(id: "\(tries) \(app.front)") {
            guard app.front else { return }
            // As the site has them now, and again every minute while open; back in the app only when that minute is over.
            error = nil
            while (try? await Task.sleep(for: .milliseconds(max(readAt + pace(60_000) - now, 0)))) != nil {
                await attempt({ error = $0 }) { fresh = try await app.site.members.card(card.uid) }
                readAt = now
                if error != nil, fresh == nil { return }
            }
        }
        .task { await attempt { photos = try await app.site.members.photos(card.uid) } }
        .task { distance = await app.distance(to: card.uid) }
    }

    private func content(_ m: Member) -> some View {
        VStack(spacing: 0) {
            ScrollView { about(m).onGeometryChange(for: CGFloat.self) { $0.size.height } action: { facts = $0 } }.scrollBounceBehavior(.basedOnSize)
            actions(m).onGeometryChange(for: CGFloat.self) { $0.size.height } action: { foot = $0 }
        }
        .ignoresSafeArea(.container, edges: .bottom)
    }

    private func about(_ m: Member) -> some View {
        VStack(alignment: .leading, spacing: 10) {
            // Last seen stands beside the name where there is room, as on Android.
            ViewThatFits(in: .horizontal) {
                HStack(alignment: .firstTextBaseline, spacing: Space.md) {
                    name(m)
                    Spacer(minLength: 0)
                    seen(m)
                }
                VStack(alignment: .leading, spacing: 2) {
                    name(m)
                    seen(m)
                }
            }
            .padding(.horizontal, Space.xl)
            strip(m)
            VStack(alignment: .leading, spacing: Space.sm) {
                HStack(spacing: Space.sm) {
                    if let distance { Tag(distance) }
                    Text([m.city, m.pumping, m.mobility].filter { !$0.isEmpty }.joined(separator: " · ")).font(.footnote).foregroundStyle(p.textSecondary)
                }
                if let socials = app.socials[m.uid], !socials.isEmpty { Socials(socials: socials) }
                if !m.presentation.isEmpty { HashtagText(text: m.presentation) { nav.search($0, app.prefs) }.font(.subheadline) }
            }
            .padding(.horizontal, Space.xl)
        }
        .padding(.top, 20)
    }

    private func name(_ m: Member) -> some View {
        HStack(spacing: Space.sm) {
            if m.presence != .offline { Circle().fill(m.presence.color(p)).frame(width: 8, height: 8).accessibilityLabel(m.presence.label) }
            Text(m.name).font(.title3.weight(.semibold)).lineLimit(1).accessibilityAddTraits(.isHeader)
            if !m.age.isEmpty { Tag(m.age, .accent) }
            NowNew(member: m)
            Marks(member: m, favorite: false)
            UnreadMark(n: app.chats.unreadFrom[m.uid] ?? 0)
        }
    }

    private func seen(_ m: Member) -> some View {
        Text(seenLabel(m, inChat: app.chats.seen[m.uid])).font(.footnote).lineLimit(1).foregroundStyle(m.presence == .online ? p.online : p.textSecondary)
    }

    private func strip(_ m: Member) -> some View {
        // The third one shows that there is more.
        let side = min((width - Space.xl) / 2.7, 160)
        return ScrollView(.horizontal) {
            LazyHStack(spacing: Space.sm) {
                ForEach(Array((photos.isEmpty ? [Photo(uid: "avatar", url: m.avatar, video: false)] : photos).enumerated()), id: \.offset) { i, photo in
                    // Whole medium copies, cut only by the tile: the preview starts from this one, in memory. Under the first lies the profile
                    // picture, there already: the strip never blinks as the photos arrive.
                    Picture(url: photoFile(photo.url, "medium"))
                        .background { if i == 0 { Picture(url: m.avatar) } else { p.surface3 } }
                        .frame(width: side, height: side)
                        .overlay { if photo.video { PlayMark() } }
                        .clipShape(.rect(cornerRadius: Radius.md))
                        .contextMenu {
                            Button("Save to Photos", systemImage: "square.and.arrow.down") { save(photo) }
                        } preview: {
                            PeekMedia(photo: photo).environment(app)
                        }
                        .accessibilityLabel(photo.video ? "Video \(i + 1)" : "Photo \(i + 1)")
                }
            }
            .padding(.horizontal, Space.xl)
        }
        .scrollIndicators(.hidden)
        .frame(height: side)
    }

    private func save(_ photo: Photo) {
        Task { await app.save(video: photo.video, notices) { try await photo.video ? app.site.profiles.videoURL(photo) : photoFile(photo.url, "large") } }
    }

    private func actions(_ m: Member) -> some View {
        GlassGroup {
            HStack(spacing: Space.md) {
                if m.uid == app.uid {
                    wide("Profile", "person.fill") { nav.open(.profile(m.uid)) }.foregroundStyle(p.onAccent).glassButton(prominent: true).tint(p.accent)
                } else {
                    wide("Message", "bubble.left.fill") { nav.open(.chat(m.uid)) }.foregroundStyle(p.onAccent).glassButton(prominent: true).tint(p.accent)
                    wide("Profile", "person.fill") { nav.open(.profile(m.uid)) }.glassButton()
                    FavoriteButton(member: m).glassButton()
                }
            }
        }
        .padding(.horizontal, Space.xl).padding(.top, Space.lg).padding(.bottom, Space.xl)
    }

    private func wide(_ title: String, _ symbol: String, _ action: @escaping () -> Void) -> some View {
        Button(action: action) { Label(title, systemImage: symbol).font(.subheadline.weight(.medium)).lineLimit(1).frame(maxWidth: .infinity).padding(.vertical, 5) }
    }
}

/// Flips at once; the last answer sets the heart, and a failure flips it back and says why.
struct FavoriteButton: View {
    let member: Member
    @Environment(AppModel.self) private var app
    @Environment(Notices.self) private var notices
    @Environment(\.palette) private var p
    @State private var asked: Bool?

    var body: some View {
        let on = asked ?? app.isFavorite(member)
        Button {
            asked = !on
            Task {
                await attempt(notices.fail) { try await app.toggleFavorite(member.uid) }
                asked = nil
            }
        } label: {
            Label(on ? "Remove from favorites" : "Add to favorites", systemImage: on ? "heart.fill" : "heart")
                .labelStyle(.iconOnly)
                .contentTransition(.symbolEffect(.replace))
                .foregroundStyle(on ? p.accentInk : p.text)
                .padding(.vertical, 5)
        }
        // In a bar only the tint counts.
        .tint(on ? p.accentInk : .primary)
        .disabled(asked != nil)
        .sensoryFeedback(.selection, trigger: on)
    }
}
