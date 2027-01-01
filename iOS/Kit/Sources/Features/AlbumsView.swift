import PhotosUI
import SwiftUI

/// The own photos and videos, public and private.
struct AlbumsView: View {
    @Environment(AppModel.self) private var app
    @Environment(Notices.self) private var notices
    @Environment(\.palette) private var p
    @Environment(\.horizontalSizeClass) private var width
    @ScaledMetric(relativeTo: .subheadline) private var textScale: CGFloat = 1
    @State private var data: AlbumData?
    @State private var error: String?
    @State private var tries = 0
    @State private var busy = false
    @State private var progress = 0.0
    @State private var picked: PhotosPickerItem?
    @State private var picking = false
    @State private var toPrivate = false
    @State private var deleting: AlbumItem?
    @State private var viewing: Viewing?
    /// Turned photos keep their links: a tile made anew shows them as they are now.
    @State private var turned: [String: Int] = [:]

    private var albums: SiteAlbums { app.site.albums }

    var body: some View {
        ZStack {
            // The last album at once; the fresh answer takes its place.
            if let data = data ?? albums.last { grid(data) } else if let error { Failed(message: error) { tries += 1 } } else { Waiting() }
        }
        .frame(maxWidth: .infinity, maxHeight: .infinity)
        .page()
        .navigationTitle("Media")
        .navigationBarTitleDisplayMode(.inline)
        .toolbar { if busy { ToolbarItem { ProgressRing(progress: progress) } } }
        .task(id: tries) {
            error = nil
            await attempt({ error = $0 }) { data = try await albums.albums() }
        }
        .photosPicker(isPresented: $picking, selection: $picked, matching: .any(of: [.images, .videos]), preferredItemEncoding: .compatible)
        .onChange(of: picked) {
            guard let item = picked else { return }
            picked = nil
            let hidden = toPrivate
            run {
                let file = try must(await item.loadTransferable(type: Upload.self), "File")
                defer { try? FileManager.default.removeItem(at: file.file) }
                try await albums.upload(file, isPrivate: hidden) { done in Task { @MainActor in if busy { progress = done } } }
            }
        }
        .alert(Text(deleting?.video == true ? "Delete video?" : "Delete photo?"), item: $deleting) { item in
            Button("Delete", role: .destructive) { run { try await albums.remove(item) } }
            Button("Cancel", role: .cancel) {}
        }
        .fullScreenCover(item: $viewing) { MediaViewer($0) }
    }

    /// One change at a time, then the album as the site has it. Leaving the page or the app does not stop it at once.
    private func run(_ work: @escaping @MainActor () async throws -> Void) {
        if busy { return }
        busy = true
        let time = BackgroundTime()
        Task {
            await attempt(notices.fail) {
                try await work()
                data = try await albums.albums()
            }
            (busy, progress) = (false, 0)
            time.end()
        }
    }

    private func grid(_ data: AlbumData) -> some View {
        ScrollView {
            LazyVGrid(columns: [GridItem(.adaptive(minimum: tileWidth(104, text: textScale)), spacing: Space.md)], spacing: Space.md) {
                ForEach([false, true], id: \.self) { hidden in
                    let items = data.items.filter { $0.isPrivate == hidden }
                    Section {
                        Button {
                            toPrivate = hidden
                            picking = true
                        } label: { Image(systemName: "plus").font(.title2).foregroundStyle(p.accentInk).frame(maxWidth: .infinity, maxHeight: .infinity).aspectRatio(1, contentMode: .fit).card() }
                            .buttonStyle(.press).disabled(busy).accessibilityLabel(hidden ? "Add to private" : "Add to public")
                        ForEach(Array(items.enumerated()), id: \.element.id) { i, item in tile(item, avatar: item.uid == data.avatarUid) { view(items, i) } }
                    } header: { Text(hidden ? "Private" : "Public").font(.headline).frame(maxWidth: .infinity, alignment: .leading).padding(.top, Space.md) }
                }
            }
            // In line with the other settings pages.
            .padding(.vertical, Space.lg).padding(.horizontal, width == .regular ? 40 : Space.xl)
        }
        .refreshable { tries += 1 }
    }

    private func tile(_ item: AlbumItem, avatar: Bool, open: @escaping () -> Void) -> some View {
        Button(action: open) {
            Picture(url: item.thumb).id(turned[item.uid] ?? 0).aspectRatio(1, contentMode: .fit).background(p.media)
                .overlay { if item.video { PlayMark() } }
                .overlay(alignment: .bottomLeading) { if avatar { Tag("Profile", .solid(p.accent)).padding(Space.sm) } }
                .clipShape(.rect(cornerRadius: Radius.md))
        }
        .buttonStyle(.press)
        .accessibilityLabel(item.video ? "Video" : "Photo")
        .contextMenu {
            if !item.isPrivate, !item.video { Button("Use as profile photo", systemImage: "person.crop.circle") { run { try await albums.setAvatar(item) } } }
            Button(item.isPrivate ? "Make public" : "Make private", systemImage: item.isPrivate ? "lock.open" : "lock") { run { try await albums.move(item) } }
            if !item.video {
                Button("Rotate", systemImage: "rotate.right") {
                    run {
                        try await albums.rotate(item)
                        let large = try await albums.largePhotos()[item.uid]
                        for url in [item.thumb, photoFile(item.thumb, "medium"), large ?? ""] { app.pictures.forget(url) }
                        turned[item.uid] = now
                    }
                }
            }
            Button("Delete", systemImage: "trash", role: .destructive) { deleting = item }
        }
    }

    /// Full size: private photos have it only in the site's own gallery, asked for once a viewing.
    private func view(_ items: [AlbumItem], _ start: Int) {
        let large = Task { try await albums.largePhotos() }
        viewing = Viewing(pages: items.map { item in
            MediaPage(preview: photoFile(item.thumb, "medium"), video: item.video) {
                if item.video { return try await albums.videoURL(item) }
                return try must(await large.value[item.uid], "Photo")
            }
        }, start: start)
    }
}
