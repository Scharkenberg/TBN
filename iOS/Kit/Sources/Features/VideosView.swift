import AVFoundation
import Combine
import SwiftUI

private let orders = [Choice(id: "dates", label: "Newest"), Choice(id: "notes", label: "Top rated"), Choice(id: "distance", label: "Nearby")]
private let visits = [Choice(id: "all", label: "All"), Choice(id: "not_visited", label: "Unseen"), Choice(id: "visited", label: "Seen")]

struct VideosView: View {
    @Environment(AppModel.self) private var app

    var body: some View {
        let (videos, prefs) = (app.site.videos, app.prefs)
        VideoGrid(pager: Pager(batch: 30) { try await videos.search(prefs.videoFilter) } cards: { try await videos.cards($0) })
    }
}

private struct VideoGrid: View {
    @State private var pager: Pager<Video>
    @Environment(AppModel.self) private var app
    @Environment(Nav.self) private var nav
    @State private var position = ScrollPosition(edge: .top)
    @State private var keyword = ""
    @State private var searched: VideoFilter?

    init(pager: Pager<Video>) { self.pager = pager }

    var body: some View {
        @Bindable var prefs = app.prefs
        let mine = prefs.videoFilter.visited == VideoFilter.mine
        Paged(pager: pager, empty: "No videos", symbol: "play.rectangle.on.rectangle") { videos in
            ScrollView {
                LazyVGrid(columns: [GridItem(.adaptive(minimum: 158), spacing: Space.md, alignment: .top)], spacing: Space.lg) {
                    ForEach(videos) { v in VideoTile(video: v).onAppear { pager.shown(v) } }
                }
                .padding(.horizontal, Space.md).padding(.bottom, Space.md)
            }
            .scrollPosition($position)
            .refreshable { await pager.refresh() }
        }
        .page()
        .bar(.top) {
            PillBar {
                Pills(options: orders.map(\.id), selection: $prefs.videoFilter.order) { id in orders.first { $0.id == id }!.label }
                Divider().frame(height: 20)
                Pills(options: visits.map(\.id), selection: $prefs.videoFilter.visited) { id in visits.first { $0.id == id }!.label }
            }
        }
        .navigationTitle("Videos")
        .shrinkingTitle()
        .navigationBarTitleDisplayMode(.inline)
        .searchable(text: $keyword, prompt: "Search")
        .onSubmit(of: .search) { prefs.videoFilter.keyword = keyword.trimmed }
        .onChange(of: keyword) { if keyword.isEmpty { prefs.videoFilter.keyword = "" } }
        .toolbar {
            Button("My videos", systemImage: mine ? "film.stack.fill" : "film.stack") { prefs.videoFilter.visited = mine ? "all" : VideoFilter.mine }
                .tint(mine ? nil : .primary).accessibilityAddTraits(mine ? .isSelected : [])
        }
        .task(id: prefs.videoFilter) {
            let filter = prefs.videoFilter
            guard filter != searched else { return }
            // The last first page for this filter shows at once; the fresh one takes its place.
            if pager.items == nil {
                let kept = await app.site.videos.cached(filter)
                if !kept.isEmpty { pager.items = kept }
            }
            await pager.refresh()
            if !Task.isCancelled { searched = filter }
        }
        .onChange(of: pager.resets) { position.scrollTo(edge: .top) }
        .onChange(of: nav.again[.videos]) { withAnimation { position.scrollTo(edge: .top) } }
        .onChange(of: prefs.discreet) { if !prefs.discreet { Task { await pager.refresh() } } }
    }
}

private func statsLine(_ stats: String, _ posted: Moment?) -> String { [stats, posted?.label() ?? ""].filter { !$0.isEmpty }.joined(separator: " · ") }

/// A tap opens the video, paused; held it plays muted with its details.
private struct VideoTile: View {
    let video: Video
    @Environment(AppModel.self) private var app
    @Environment(Nav.self) private var nav
    @Environment(\.palette) private var p

    var body: some View {
        let v = video
        Button { nav.open(.video(v)) } label: {
            VStack(alignment: .leading, spacing: 2) {
                Picture(url: v.thumb).aspectRatio(1, contentMode: .fit).background(p.media).overlay(alignment: .bottomTrailing) { Tag(v.duration, .media).padding(Space.sm) }.clipShape(.rect(cornerRadius: Radius.md))
                Text(v.title.nonEmpty ?? v.userName).font(.footnote.weight(.medium)).lineLimit(2).padding(.top, 2)
                if !v.title.isEmpty { Text(v.userName).font(.caption).foregroundStyle(p.textSecondary).lineLimit(1) }
            }
            .contentShape(.rect)
        }
        .buttonStyle(.press)
        .contextMenu {
            Button("Open", systemImage: "play") { nav.open(.video(v)) }
            Button("Open profile", systemImage: "person") { nav.open(.profile(v.userUid)) }
        } preview: {
            VideoPeek(video: v).environment(app).environment(app.prefs).environment(\.palette, p)
        }
        .accessibilityElement()
        .accessibilityLabel([v.title, v.duration, v.userName, v.userAge, v.rating > 0 ? "\(v.rating) of 5" : "", statsLine(v.stats, v.posted)].filter { !$0.isEmpty }.joined(separator: ", "))
        .accessibilityAddTraits(.isButton)
    }
}

private struct VideoPeek: View {
    let video: Video
    @Environment(AppModel.self) private var app
    @Environment(\.palette) private var p

    var body: some View {
        VStack(alignment: .leading, spacing: 0) {
            PeekMedia(photo: Photo(uid: video.uid, url: video.thumb, video: true)) { try await app.site.videos.source(video.uuid) }
            VStack(alignment: .leading, spacing: Space.xs) {
                if !video.title.isEmpty { Text(video.title).font(.subheadline.weight(.semibold)).lineLimit(2) }
                HStack {
                    NameAge(name: video.userName, age: video.userAge)
                    Spacer()
                    Text(video.duration).font(.footnote).foregroundStyle(p.textSecondary)
                }
                HStack {
                    Stars(n: video.rating)
                    Text(statsLine(video.stats, video.posted)).font(.caption).foregroundStyle(p.textSecondary).lineLimit(1)
                }
            }
            .padding(Space.lg)
        }
        .frame(width: 360)
        .background(p.surface1)
        .foregroundStyle(p.text)
    }
}

/// A video with who made it, its grade and its comments.
struct VideoView: View {
    let video: Video
    @Environment(AppModel.self) private var app
    @Environment(Nav.self) private var nav
    @Environment(Notices.self) private var notices
    @Environment(\.palette) private var p
    @Environment(\.verticalSizeClass) private var height
    @State private var player: AVPlayer?
    @State private var playing = false
    @State private var link = ""
    @State private var error: String?
    @State private var tries = 0
    @State private var details: VideoDetails?
    @State private var uploader: Member?
    @State private var others: [Video]?
    @State private var asking = false
    @State private var reporting = false
    @State private var note = 0
    @State private var comment = ""
    @State private var rating = false

    var body: some View {
        GeometryReader { window in
            // The rest under the video, or beside it where there is more width than height; the keyboard changes nothing about that.
            let beside = window.size.width > window.size.height + window.safeAreaInsets.top + window.safeAreaInsets.bottom
            let layout = beside ? AnyLayout(HStackLayout(alignment: .top, spacing: 0)) : AnyLayout(VStackLayout(spacing: 0))
            layout {
                screen.aspectRatio(beside ? nil : 4 / 3, contentMode: .fit).frame(maxWidth: .infinity, maxHeight: beside ? .infinity : nil)
                about.frame(maxWidth: beside ? min(420, window.size.width * 0.42) : .infinity)
            }
        }
        .page()
        // On a phone held sideways it would cover what stands there.
        .toolbar(height == .compact ? .hidden : .automatic, for: .tabBar)
        .navigationTitle(video.title.nonEmpty ?? video.userName)
        .subtitle("\(video.userName) · \(video.duration)")
        .navigationBarTitleDisplayMode(.inline)
        .toolbar {
            ToolbarItemGroup(placement: .primaryAction) {
                Button("Save to Photos", systemImage: "square.and.arrow.down", action: save).tint(.primary).disabled(link.isEmpty)
                Button("Report", systemImage: "flag") { reporting = true }.tint(.primary)
            }
        }
        .sheet(isPresented: $reporting) {
            ReportSheet { type, message, mine in
                try await app.site.videos.report(video, type, message, photosAreMine: mine)
                notices.say("Report sent")
            }
        }
        .task(id: tries) {
            guard player == nil else { return }
            error = nil
            await attempt({ error = $0 }) {
                link = try await app.site.videos.source(video.uuid)
                player = AVPlayer(playerItem: AVPlayerItem(asset: try app.asset(link)))
            }
        }
        .task { if details == nil { await attempt(notices.fail) { try await read() } } }
        .task { if uploader == nil { await attempt { uploader = try await app.site.members.card(video.userUid) } } }
        .task(id: player) {
            guard let player else { return }
            for await status in player.publisher(for: \.timeControlStatus).values {
                let on = status != .paused
                if on, !playing { Sound.play() } else if !on, playing { Sound.rest() }
                playing = on
            }
        }
        // With "Show my visits": how far it was watched, as the site's page tells every 10 s; here only while it plays, and once at its end.
        .task(id: playing) { while playing, (try? await Task.sleep(for: .seconds(10))) != nil { await tell() } }
        .task(id: player) {
            guard let item = player?.currentItem else { return }
            for await _ in NotificationCenter.default.notifications(named: AVPlayerItem.didPlayToEndTimeNotification, object: item).map({ _ in }) { await tell() }
        }
        // Another page or tab over it: it waits there. Not as the full screen covers it.
        .onChange(of: nav.top) {
            guard playing, nav.top != .video(video) else { return }
            player?.pause()
            playing = false
            Sound.rest()
        }
    }

    private func read() async throws {
        let new = try await app.site.videos.details(video.uid)
        (details, note, comment) = (new, new.mine, new.myComment)
    }

    private func tell() async {
        guard app.prefs.showVisits, let player else { return }
        try? await app.site.videos.watched(video.uid, seconds: player.currentTime().seconds)
    }

    private func save() {
        Task {
            await attempt(notices.fail) {
                try await app.saveVideo(link)
                notices.say("Saved to Photos")
            }
        }
    }

    private var screen: some View {
        ZStack {
            Color.black
            if let player { PlayerPage(player: player) } else if let error { Failed(message: error) { tries += 1 } } else { Picture(url: video.thumb, mode: .fit) }
        }
    }

    private var about: some View {
        ScrollView {
            LazyVStack(alignment: .leading, spacing: Space.lg) {
                HStack(spacing: Space.md) {
                    CardLink(uid: video.userUid, member: uploader) { Avatar(url: uploader?.avatar ?? "", presence: uploader?.presence, size: AvatarSize.sm) }.accessibilityLabel("Profile card")
                    Button { nav.open(.profile(video.userUid)) } label: {
                        VStack(alignment: .leading, spacing: 1) {
                            NameAge(name: video.userName, age: video.userAge)
                            Text(statsLine(details?.stats ?? video.stats, details?.posted ?? video.posted)).font(.caption).foregroundStyle(p.textSecondary)
                        }
                        .frame(maxWidth: .infinity, alignment: .leading)
                        .contentShape(.rect)
                    }
                    .buttonStyle(.plain)
                }
                grade
                more
                if let details {
                    Text(details.commentsTitle).font(.headline)
                    ForEach(details.comments) { CommentCard(comment: $0) }
                }
            }
            .padding(Space.lg)
        }
        .scrollDismissesKeyboard(.interactively)
    }

    /// Starts at the grade already given, as on the site; sending again changes it.
    private var grade: some View {
        VStack(alignment: .leading, spacing: Space.md) {
            HStack(spacing: 0) {
                ForEach(1...5, id: \.self) { i in
                    Button("\(i) of 5", systemImage: i <= note ? "star.fill" : "star") { note = i }
                        .labelStyle(.iconOnly).font(.title3).foregroundStyle(i <= note ? p.recent : p.textSecondary).frame(width: 44, height: 40).contentShape(.rect)
                }
            }
            .sensoryFeedback(.selection, trigger: note)
            HStack {
                // The site takes 150 characters.
                TextField("Comment", text: $comment, axis: .vertical).lineLimit(1...4).onChange(of: comment) { if comment.count > 150 { comment = String(comment.prefix(150)) } }
                if comment.count > 120 { Text("\(comment.count)/150").font(.caption).monospacedDigit().foregroundStyle(p.textSecondary) }
                Button("Rate", systemImage: "paperplane.fill", action: rate).labelStyle(.iconOnly).foregroundStyle(p.accentInk).frame(width: 44, height: 36).disabled(note == 0 || rating)
            }
            .padding(.leading, Space.md)
        }
        .buttonStyle(.borderless)
        .padding(Space.md)
        .card()
    }

    private func rate() {
        rating = true
        Task {
            await attempt(notices.fail) {
                try await app.site.videos.rate(video, note, comment.trimmed)
                notices.say("Rated")
                try await read()
            }
            rating = false
        }
    }

    @ViewBuilder private var more: some View {
        if let others {
            if others.isEmpty { Text("No other videos").font(.footnote).foregroundStyle(p.textSecondary) } else {
                Text("More from \(video.userName)").font(.headline)
                ScrollView(.horizontal) { LazyHStack(alignment: .top, spacing: Space.md) { ForEach(others) { VideoTile(video: $0).frame(width: 158) } } }.scrollIndicators(.hidden)
            }
        } else {
            Button {
                asking = true
                Task {
                    await attempt(notices.fail) { others = try await app.site.videos.byUploader(video) }
                    asking = false
                }
            } label: {
                HStack {
                    Text("More from \(video.userName)")
                    if asking { ProgressView() } else { Image(systemName: "chevron.right").font(.footnote.weight(.semibold)) }
                }
                .foregroundStyle(p.accentInk)
            }
            .disabled(asking)
        }
    }
}
