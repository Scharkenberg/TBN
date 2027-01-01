import AVFoundation
import Photos
import SwiftUI

/// Another file of a public photo by `name`: its signed link is good for each of them. The lists give thumbnails cut square; "medium"
/// (about 400 px) and "large" (up to 1400) are the whole picture. Every other link stays as it is: for profile pictures, private and
/// chat photos the site answers another name with a stand-in, not an error.
func photoFile(_ url: String, _ name: String) -> String {
    let path = Pictures.path(url)
    guard path.contains("/public-photo/"), let slash = path.lastIndex(of: "/") else { return url }
    return path[..<slash] + "/\(name).webp" + url.dropFirst(path.count)
}

/// Into the device's photo library, which the app may only add to.
nonisolated func saveToPhotos(_ add: @escaping @Sendable (PHAssetCreationRequest) -> Void) async throws {
    guard await PHPhotoLibrary.requestAuthorization(for: .addOnly) == .authorized else { throw SiteError.refused("Photos access needed") }
    try await PHPhotoLibrary.shared().performChanges { add(.forAsset()) }
}

extension AppModel {
    /// Into the photo library; `notices` shows how far it is, then that it is there.
    func save(video: Bool, _ notices: Notices, link: @MainActor () async throws -> String) async {
        let line = notices.start("Saving…")
        await attempt(notices.fail) {
            if video { try await saveVideo(try await link()) { done in Task { @MainActor in notices.reached(done, of: line) } } } else { try await savePhoto(try await link()) }
            notices.say("Saved to Photos")
        }
        notices.end(line)
    }

    /// The library does not take the site's WebP.
    private func savePhoto(_ url: String) async throws {
        let jpeg = try must(UIImage(data: await pictures.data(url))?.jpegData(compressionQuality: 0.95), "Picture")
        try await saveToPhotos { $0.addResource(with: .photo, data: jpeg, options: nil) }
    }

    private func saveVideo(_ url: String, onProgress: @escaping @Sendable (Double) -> Void) async throws {
        let (file, _) = try await site.session.http.download(from: must(URL(string: url), "Video"), delegate: DownloadWatch(onProgress))
        let movie = URL.temporaryDirectory.appending(path: "\(UUID()).mp4")
        try FileManager.default.moveItem(at: file, to: movie)
        defer { try? FileManager.default.removeItem(at: movie) }
        try await saveToPhotos { $0.addResource(with: .video, fileURL: movie, options: nil) }
    }

    /// To play; fetched 15 s ahead at most, as on Android, where the system keeps to that.
    func item(_ url: String) throws -> AVPlayerItem {
        let item = AVPlayerItem(asset: AVURLAsset(url: try must(URL(string: url), "Video"), options: [AVURLAssetHTTPUserAgentKey: userAgent]))
        item.preferredForwardBufferDuration = 15
        return item
    }
}

/// Tells in whole percents how much of a download is in.
private final class DownloadWatch: NSObject, URLSessionTaskDelegate, @unchecked Sendable {
    private let tell: @Sendable (Double) -> Void
    private var watch: NSKeyValueObservation?
    private var last = 0.0

    init(_ tell: @escaping @Sendable (Double) -> Void) { self.tell = tell }

    func urlSession(_ session: URLSession, didCreateTask task: URLSessionTask) {
        watch = task.progress.observe(\.fractionCompleted) { [weak self] progress, _ in
            let done = (progress.fractionCompleted * 100).rounded(.down) / 100
            guard let self, done > self.last else { return }
            self.last = done
            self.tell(done)
        }
    }
}

/// A player's picture and nothing else.
struct PlayerSurface: UIViewRepresentable {
    let player: AVPlayer

    final class Surface: UIView {
        override static var layerClass: AnyClass { AVPlayerLayer.self }
        var playerLayer: AVPlayerLayer { layer as! AVPlayerLayer }
    }

    func makeUIView(context: Context) -> Surface {
        let view = Surface()
        view.playerLayer.player = player
        return view
    }

    func updateUIView(_ view: Surface, context: Context) { view.playerLayer.player = player }
}

/// The one mark of a video on its picture.
struct PlayMark: View {
    @Environment(\.palette) private var p

    var body: some View {
        Image(systemName: "play.fill").font(.footnote).foregroundStyle(p.onMedia).padding(Space.md).background(p.scrim, in: .circle).accessibilityLabel("Video")
    }
}

/// The preview of a press and hold: a photo whole, or a video playing muted on its thumbnail. Discreet mode holds here too, and plays none.
struct PeekMedia: View {
    let photo: Photo
    /// The video's file, when it is not a profile's.
    var link: (@MainActor () async throws -> String)?
    @Environment(AppModel.self) private var app
    @State private var player: AVPlayer?

    var body: some View {
        let url = photoFile(photo.url, "medium")
        // As a rule the tile under the finger holds it; its own proportions then, square until they are known.
        let size = app.pictures.held(url, hazy: app.prefs.discreet)?.image.size ?? CGSize(width: 1, height: 1)
        Picture(url: url, mode: .fit)
            .overlay { if let player { PlayerSurface(player: player) } }
            .frame(width: 360, height: 360 * min(size.height / size.width, 1.5))
            .background(.black)
            .task {
                guard photo.video, !app.prefs.discreet else { return }
                await attempt {
                    let file = if let link { try await link() } else { try await app.site.profiles.videoURL(photo) }
                    let player = AVPlayer(playerItem: try app.item(file))
                    player.isMuted = true
                    player.play()
                    self.player = player
                }
            }
            .onDisappear { player?.pause() }
    }
}

/// Out loud, or beside another app's music.
@MainActor
enum Sound {
    private static let session = AVAudioSession.sharedInstance()
    /// A video, a voice message or a recording has the sound.
    private static var taken = false
    /// Keeps the app awake while it is out of sight.
    private static var silence: AVAudioPlayer?
    /// Ten seconds of it, 8 kHz mono, as a WAV file.
    private static let nothing: Data = {
        func le<T: FixedWidthInteger>(_ n: T) -> Data { withUnsafeBytes(of: n.littleEndian) { Data($0) } }
        let (rate, bytes) = (UInt32(8_000), UInt32(160_000))
        let parts: [Data] = [
            Data("RIFF".utf8), le(bytes + 36), Data("WAVEfmt ".utf8), le(UInt32(16)), le(UInt16(1)), le(UInt16(1)), le(rate), le(rate * 2), le(UInt16(2)), le(UInt16(16)),
            Data("data".utf8), le(bytes), Data(count: Int(bytes)),
        ]
        return Data(parts.joined())
    }()

    /// Heard with the ring switch off too, as every player.
    static func play() {
        taken = true
        try? session.setCategory(.playback, mode: .moviePlayback)
        try? session.setActive(true)
    }

    static func record() throws {
        taken = true
        try session.setCategory(.record)
        try session.setActive(true)
    }

    static func rest() {
        taken = false
        try? session.setActive(false, options: .notifyOthersOnDeactivation)
        if silence == nil { try? session.setCategory(.ambient) } else { resumeSilence() }
    }

    static func silence(_ on: Bool) {
        if on {
            silence = try? AVAudioPlayer(data: nothing)
            silence?.numberOfLoops = -1
            // What plays now goes on; when it ends, `rest` takes over.
            if taken { silence?.play() } else { resumeSilence() }
        } else {
            silence?.stop()
            silence = nil
            if !taken { try? session.setCategory(.ambient) }
        }
    }

    /// Under another app's music, never in its place; again after a call.
    static func resumeSilence() {
        guard let silence, !taken else { return }
        try? session.setCategory(.playback, options: .mixWithOthers)
        try? session.setActive(true)
        if !silence.isPlaying { silence.play() }
    }
}
