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
    @State private var height: CGFloat = 420

    var body: some View {
        ZStack {
            if let m = fresh ?? card.member { content(m) } else if let error { Failed(message: error) {
                readAt = 0
                tries += 1
            } } else { Waiting() }
        }
        .presentationDetents([.height(height), .large])
        .presentationBackground(p.surface1)
        .presentationDragIndicator(.visible)
        .task(id: "\(tries) \(app.front)") {
            guard app.front else { return }
            // As the site has them now, and again every minute while open; back in the app only when that minute is over.
            error = nil
            while (try? await Task.sleep(for: .milliseconds(max(readAt + 60_000 - now, 0)))) != nil {
                await attempt({ error = $0 }) { fresh = try await app.site.members.card(card.uid) }
                readAt = now
                if error != nil, fresh == nil { return }
            }
        }
        .task { await attempt { photos = try await app.site.members.photos(card.uid) } }
        .task { distance = await app.distance(to: card.uid) }
    }

    private func content(_ m: Member) -> some View {
        ScrollView {
            VStack(alignment: .leading, spacing: Space.lg) {
                VStack(alignment: .leading, spacing: 3) {
                    HStack(spacing: Space.sm) {
                        if m.presence != .offline { Circle().fill(m.presence.color(p)).frame(width: 8, height: 8).accessibilityLabel(m.presence.label) }
                        Text(m.name).font(.title3.weight(.semibold)).lineLimit(1).accessibilityAddTraits(.isHeader)
                        if !m.age.isEmpty { Tag(m.age, .accent) }
                        NowNew(member: m)
                        Marks(member: m, favorite: false)
                        UnreadMark(n: app.chats.unreadFrom[m.uid] ?? 0)
                    }
                    Text(seenLabel(m, inChat: app.chats.seen[m.uid])).font(.footnote).foregroundStyle(m.presence == .online ? p.online : p.textSecondary)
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
            .padding(.top, Space.xxl)
            .padding(.bottom, Space.md)
            // As high as what it says, with the actions under it.
            .onGeometryChange(for: CGFloat.self) { $0.size.height } action: { height = min($0 + 72, 620) }
        }
        .scrollBounceBehavior(.basedOnSize)
        .bar(.bottom, clear: true) { actions(m) }
    }

    private func strip(_ m: Member) -> some View {
        ScrollView(.horizontal) {
            LazyHStack(spacing: Space.sm) {
                ForEach(Array((photos.isEmpty ? [Photo(uid: "avatar", url: m.avatar, video: false)] : photos).enumerated()), id: \.offset) { i, photo in
                    // Whole medium copies, cut only by the tile: the preview starts from this one, in memory. Under the first lies the profile
                    // picture, there already: the strip never blinks as the photos arrive.
                    Picture(url: photoFile(photo.url, "medium"))
                        .background { if i == 0 { Picture(url: m.avatar) } else { p.surface3 } }
                        .frame(width: 132, height: 132)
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
        .frame(height: 132)
    }

    private func save(_ photo: Photo) {
        Task {
            await attempt(notices.fail) {
                if photo.video { try await app.saveVideo(await app.site.profiles.videoURL(photo)) } else { try await app.savePhoto(photoFile(photo.url, "large")) }
                notices.say("Saved to Photos")
            }
        }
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
        .padding(.horizontal, Space.xl).padding(.vertical, Space.md)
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
