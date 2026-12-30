import AVFoundation
import Photos
import SwiftUI
import UniformTypeIdentifiers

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
    /// The library does not take the site's WebP.
    func savePhoto(_ url: String) async throws {
        let jpeg = try need(UIImage(data: await pictures.data(url))?.jpegData(compressionQuality: 0.95), "Picture")
        try await saveToPhotos { $0.addResource(with: .photo, data: jpeg, options: nil) }
    }

    func saveVideo(_ url: String) async throws {
        let (file, _) = try await site.session.http.download(from: need(URL(string: url), "Video"))
        let movie = URL.temporaryDirectory.appending(path: "\(UUID()).mp4")
        try FileManager.default.moveItem(at: file, to: movie)
        defer { try? FileManager.default.removeItem(at: movie) }
        try await saveToPhotos { $0.addResource(with: .video, fileURL: movie, options: nil) }
    }

    func asset(_ url: String) throws -> AVURLAsset { AVURLAsset(url: try need(URL(string: url), "Video"), options: [AVURLAssetHTTPUserAgentKey: userAgent]) }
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
                    let player = AVPlayer(playerItem: AVPlayerItem(asset: try app.asset(file)))
                    player.isMuted = true
                    player.play()
                    self.player = player
                }
            }
            .onDisappear { player?.pause() }
    }
}

/// Out loud, or beside another app's music.
enum Sound {
    /// Heard with the ring switch off too, as every player.
    static func play() {
        try? AVAudioSession.sharedInstance().setCategory(.playback, mode: .moviePlayback)
        try? AVAudioSession.sharedInstance().setActive(true)
    }

    static func rest() {
        try? AVAudioSession.sharedInstance().setActive(false, options: .notifyOthersOnDeactivation)
        try? AVAudioSession.sharedInstance().setCategory(.ambient)
    }
}

/// A file picked in Photos: its own copy, as the picked one is there only for a moment.
extension Upload: Transferable {
    static var transferRepresentation: some TransferRepresentation {
        FileRepresentation(importedContentType: .movie) { try Upload(copying: $0.file) }
        FileRepresentation(importedContentType: .image) { try Upload(copying: $0.file) }
    }

    init(copying from: URL) throws {
        let file = URL.temporaryDirectory.appending(path: "\(UUID()).\(from.pathExtension)")
        try FileManager.default.copyItem(at: from, to: file)
        self.init(name: from.lastPathComponent, mime: UTType(filenameExtension: from.pathExtension)?.preferredMIMEType ?? "image/jpeg", file: file)
    }
}
