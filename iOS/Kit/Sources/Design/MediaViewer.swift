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

/// Photos and videos over everything: swiped, zoomed, saved; thrown away up or down, or from the left edge.
struct MediaViewer: View {
    private let viewing: Viewing
    private let pages: [(offset: Int, element: MediaPage)]
    @Environment(AppModel.self) private var app
    @Environment(\.dismiss) private var dismiss
    @State private var notices = Notices()
    @State private var at: Int
    @State private var saving = false
    /// How far the page is pulled out of its place.
    @State private var pull = CGSize.zero

    init(_ viewing: Viewing) {
        self.viewing = viewing
        pages = Array(viewing.pages.enumerated())
        at = viewing.start
    }

    var body: some View {
        NavigationStack {
            Pages(pages: pages, at: $at, onShown: viewing.onShown)
            .offset(pull)
            .gesture(PullAway { pull = $0 } onEnd: { leave($0) })
            .containerBackground(.clear, for: .navigation)
            .navigationTitle(pages.count > 1 ? "\(at + 1)/\(pages.count)" : "")
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .cancellationAction) { Button("Close", systemImage: "xmark") { dismiss() } }
                ToolbarItem(placement: .primaryAction) { Button("Save to Photos", systemImage: "square.and.arrow.down", action: save).disabled(saving) }
            }
        }
        .overlay(alignment: .top) { NoticeArea(notices: notices, lineAtTop: true) }
        .environment(\.colorScheme, .dark)
        .presentationBackground { Color.black.opacity(1 - min(hypot(pull.width, pull.height) / 500, 1)) }
        .onDisappear { Sound.rest() }
    }

    /// On out of the window, the way it was thrown; nil: back into its place.
    private func leave(_ out: CGSize?) {
        guard let out else { return withAnimation(.bouncy) { pull = .zero } }
        withAnimation(.easeOut(duration: 0.2)) { pull = out } completion: {
            // It is out of sight already.
            var still = Transaction()
            still.disablesAnimations = true
            withTransaction(still) { dismiss() }
        }
    }

    private func save() {
        saving = true
        let page = viewing.pages[at]
        Task {
            await app.save(video: page.video, notices, link: page.link)
            saving = false
        }
    }
}

/// Apart from the viewer: a pull moves it, and makes none of it anew.
private struct Pages: View {
    let pages: [(offset: Int, element: MediaPage)]
    @Binding var at: Int
    let onShown: @MainActor () -> Void

    var body: some View {
        TabView(selection: $at) {
            ForEach(pages, id: \.element.id) { i, page in
                // Neighbours are not requested from the site.
                ZStack { if page.video { VideoPage(page: page, shown: i == at, onShown: onShown) } else { PhotoPage(page: page, onShown: onShown) } }
                    .tag(i)
                    .accessibilityLabel("\(page.video ? "Video" : "Photo") \(i + 1) of \(pages.count)")
            }
        }
        .tabViewStyle(.page(indexDisplayMode: .never))
        .ignoresSafeArea()
    }
}

/// One finger up or down, or in from the left edge. Sideways it is the pages', and on a zoomed photo the photo's.
private struct PullAway: UIGestureRecognizerRepresentable {
    let onMove: (CGSize) -> Void
    /// Where to, when thrown far or fast enough.
    let onEnd: (CGSize?) -> Void

    final class Coordinator: NSObject, UIGestureRecognizerDelegate {
        var sideways = false

        func gestureRecognizerShouldBegin(_ recognizer: UIGestureRecognizer) -> Bool {
            guard let pan = recognizer as? UIPanGestureRecognizer, let view = pan.view else { return false }
            let (at, speed, moved) = (pan.location(in: view), pan.velocity(in: view), pan.translation(in: view))
            var under = view.hitTest(at, with: nil)
            while let v = under, v !== view {
                if let scroll = v as? UIScrollView, scroll.zoomScale > 1 { return false }
                under = v.superview
            }
            sideways = at.x - moved.x < 24 && speed.x > abs(speed.y)
            return sideways || abs(speed.y) > abs(speed.x)
        }

        /// The pages wait for its answer, given with the first movement.
        func gestureRecognizer(_ recognizer: UIGestureRecognizer, shouldBeRequiredToFailBy other: UIGestureRecognizer) -> Bool { other is UIPanGestureRecognizer }
    }

    func makeCoordinator(converter: CoordinateSpaceConverter) -> Coordinator { Coordinator() }

    func makeUIGestureRecognizer(context: Context) -> UIPanGestureRecognizer {
        let pan = UIPanGestureRecognizer()
        pan.maximumNumberOfTouches = 1
        pan.delegate = context.coordinator
        return pan
    }

    func handleUIGestureRecognizerAction(_ pan: UIPanGestureRecognizer, context: Context) {
        guard let view = pan.view else { return }
        let (moved, speed, sideways) = (pan.translation(in: view), pan.velocity(in: view), context.coordinator.sideways)
        switch pan.state {
        case .began, .changed: onMove(sideways ? CGSize(width: max(moved.x, 0), height: 0) : CGSize(width: 0, height: moved.y))
        case .ended:
            // Where it would come to rest.
            let rest = sideways ? moved.x + speed.x * 0.2 : moved.y + speed.y * 0.2
            let way = sideways ? moved.x : moved.y
            if abs(rest) < 160 || rest * way < 0 { onEnd(nil) }
            else { onEnd(sideways ? CGSize(width: view.bounds.width, height: 0) : CGSize(width: 0, height: view.bounds.height * (rest < 0 ? -1 : 1))) }
        default: onEnd(nil)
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
                if page.once { image = try must(UIImage(data: await app.pictures.data(link)), "Picture") }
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
