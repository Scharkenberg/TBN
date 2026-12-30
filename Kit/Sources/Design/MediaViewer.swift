import AVKit
import SwiftUI

/// A page of the viewer. `link`: the file itself, asked for as the page shows; `preview`: what the tile already holds of it.
struct MediaPage: Identifiable {
    let id = UUID()
    var preview = ""
    let video: Bool
    /// To view once: in no cache, plain also in discreet mode, no picture in picture.
    var once = false
    let link: @MainActor () async throws -> String
}

struct Viewing: Identifiable {
    let id = UUID()
    let pages: [MediaPage]
    var start = 0
    /// A page is on screen.
    var onShown: @MainActor () -> Void = {}
}

/// Photos and videos over everything: swiped, zoomed, saved.
struct MediaViewer: View {
    let viewing: Viewing
    @Environment(AppModel.self) private var app
    @Environment(\.dismiss) private var dismiss
    @State private var notices = Notices()
    @State private var at: Int
    @State private var saving = false

    init(_ viewing: Viewing) {
        self.viewing = viewing
        _at = State(initialValue: viewing.start)
    }

    var body: some View {
        let pages = viewing.pages
        NavigationStack {
            TabView(selection: $at) {
                ForEach(Array(pages.enumerated()), id: \.element.id) { i, page in
                    // Neighbours are not requested from the site.
                    ZStack { if page.video { VideoPage(page: page, shown: i == at, onShown: viewing.onShown) } else { PhotoPage(page: page, onShown: viewing.onShown) } }
                        .tag(i)
                        .accessibilityLabel("\(page.video ? "Video" : "Photo") \(i + 1) of \(pages.count)")
                }
            }
            .tabViewStyle(.page(indexDisplayMode: .never))
            .ignoresSafeArea()
            .background(.black)
            .navigationTitle(pages.count > 1 ? "\(at + 1)/\(pages.count)" : "")
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .cancellationAction) { Button("Close", systemImage: "xmark") { dismiss() } }
                ToolbarItem(placement: .primaryAction) { Button("Save to Photos", systemImage: "square.and.arrow.down", action: save).disabled(saving) }
            }
        }
        .overlay(alignment: .top) { NoticeArea(notices: notices) }
        .environment(\.colorScheme, .dark)
        .onDisappear { Sound.rest() }
    }

    private func save() {
        saving = true
        let page = viewing.pages[at]
        Task {
            await attempt(notices.fail) {
                let link = try await page.link()
                if page.video { try await app.saveVideo(link) } else { try await app.savePhoto(link) }
                notices.say("Saved to Photos")
            }
            saving = false
        }
    }
}

private struct PhotoPage: View {
    let page: MediaPage
    let onShown: () -> Void
    @Environment(AppModel.self) private var app
    @State private var image: UIImage?
    @State private var error: String?
    @State private var tries = 0

    var body: some View {
        ZStack {
            // The copy in memory holds the place until the full size is in: no spinner, no blank swap.
            if let image { Zoomable(image: image) } else if !page.preview.isEmpty { Picture(url: page.preview, mode: .fit) } else if error == nil { Waiting() }
            if let error { Failed(message: error) { tries += 1 } }
        }
        .task(id: tries) {
            if image != nil { return }
            error = nil
            await attempt({ error = $0 }) {
                let link = try await page.link()
                if page.once { image = try need(UIImage(data: await app.pictures.data(link)), "Picture") }
                else { image = try await app.pictures.load(link, pixels: 2560, hazy: app.prefs.discreet).image }
                onShown()
            }
        }
    }
}

/// The system's own zooming: pinched, or tapped twice.
private struct Zoomable: UIViewRepresentable {
    let image: UIImage

    final class Scroller: UIScrollView, UIScrollViewDelegate {
        let picture = UIImageView()

        init() {
            super.init(frame: .zero)
            (delegate, maximumZoomScale) = (self, 5)
            (showsVerticalScrollIndicator, showsHorizontalScrollIndicator) = (false, false)
            contentInsetAdjustmentBehavior = .never
            picture.contentMode = .scaleAspectFit
            addSubview(picture)
            let twice = UITapGestureRecognizer(target: self, action: #selector(tapped))
            twice.numberOfTapsRequired = 2
            addGestureRecognizer(twice)
        }

        @available(*, unavailable) required init?(coder: NSCoder) { fatalError() }

        override func layoutSubviews() {
            super.layoutSubviews()
            // The size changed (turned, resized): whole again.
            if zoomScale == 1, picture.frame.size != bounds.size { (picture.frame, contentSize) = (CGRect(origin: .zero, size: bounds.size), bounds.size) }
        }

        func viewForZooming(in scrollView: UIScrollView) -> UIView? { picture }

        @objc private func tapped(_ tap: UITapGestureRecognizer) {
            if zoomScale > 1 { return setZoomScale(1, animated: true) }
            let at = tap.location(in: picture)
            let size = CGSize(width: bounds.width / 2.5, height: bounds.height / 2.5)
            zoom(to: CGRect(x: at.x - size.width / 2, y: at.y - size.height / 2, width: size.width, height: size.height), animated: true)
        }
    }

    func makeUIView(context: Context) -> Scroller { Scroller() }
    func updateUIView(_ view: Scroller, context: Context) { view.picture.image = image }
}

private struct VideoPage: View {
    let page: MediaPage
    let shown: Bool
    let onShown: () -> Void
    @Environment(AppModel.self) private var app
    @State private var player: AVPlayer?
    @State private var error: String?
    @State private var tries = 0

    var body: some View {
        ZStack {
            if let player { PlayerPage(player: player, pip: !page.once) }
            else if let error { Failed(message: error) { tries += 1 } }
            else {
                if !page.preview.isEmpty { Picture(url: page.preview, mode: .fit) }
                Waiting()
            }
        }
        .task(id: "\(shown) \(tries)") {
            guard shown else {
                player = nil
                return
            }
            error = nil
            await attempt({ error = $0 }) {
                let link = try await page.link()
                let new = AVPlayer(playerItem: AVPlayerItem(asset: try app.asset(link)))
                Sound.play()
                new.play()
                player = new
                onShown()
            }
        }
        .onDisappear { player?.pause() }
    }
}

/// The system's player, with its controls, AirPlay and picture in picture.
struct PlayerPage: UIViewControllerRepresentable {
    let player: AVPlayer
    var pip = true

    func makeUIViewController(context: Context) -> AVPlayerViewController {
        let controller = AVPlayerViewController()
        controller.allowsPictureInPicturePlayback = pip
        controller.player = player
        return controller
    }

    func updateUIViewController(_ controller: AVPlayerViewController, context: Context) { if controller.player !== player { controller.player = player } }
}
