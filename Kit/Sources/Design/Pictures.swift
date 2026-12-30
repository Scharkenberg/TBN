import CoreImage
import ImageIO
import SwiftUI

/// Pictures of the site: on disk as they came, in memory at the size shown. The site signs its links anew with each answer, so both
/// know a picture by its path.
final class Pictures: Sendable {
    /// The largest held of a path; a view that wants more shows it until its own is in.
    final class Held: Sendable {
        let image: UIImage
        let pixels: Int

        init(_ image: UIImage, _ pixels: Int) { (self.image, self.pixels) = (image, pixels) }
    }

    private let http: URLSession
    private let way: RightOfWay
    private let disk = URLCache(memoryCapacity: 0, diskCapacity: 256 << 20, directory: .cachesDirectory.appending(path: "pictures"))
    /// Safe from any thread, as documented; not marked so.
    private nonisolated(unsafe) let memory = NSCache<NSString, Held>()
    private let filters = CIContext()

    init(_ session: Session) {
        way = session.way
        let c = URLSessionConfiguration.default
        c.httpCookieStorage = session.cookies
        c.httpAdditionalHeaders = ["User-Agent": userAgent]
        c.urlCache = nil
        http = URLSession(configuration: c)
        memory.totalCostLimit = 96 << 20
    }

    static func path(_ url: String) -> String { String(url.prefix { $0 != "?" }) }

    private func key(_ url: String, _ hazy: Bool) -> NSString { (Self.path(url) + (hazy ? "#haze" : "")) as NSString }

    func held(_ url: String, hazy: Bool) -> Held? { memory.object(forKey: key(url, hazy)) }

    /// The file itself, from disk or the site.
    func data(_ url: String) async throws -> Data {
        // Media to view once: its own private file, and in no cache.
        if url.hasPrefix("file:") { return try Data(contentsOf: need(URL(string: url), "Picture")) }
        let path = URLRequest(url: try need(URL(string: Self.path(url)), "Picture"))
        if let kept = disk.cachedResponse(for: path) { return kept.data }
        try await way.giveWay()
        let (data, response) = try await http.data(from: try need(URL(string: url), "Picture"))
        guard (response as? HTTPURLResponse)?.statusCode == 200 else { throw URLError(.badServerResponse) }
        disk.storeCachedResponse(CachedURLResponse(response: response, data: data), for: path)
        return data
    }

    /// At most `pixels` on its longer side, decoded here and not as it is first drawn.
    func load(_ url: String, pixels: Int, hazy: Bool) async throws -> Held {
        if let held = held(url, hazy: hazy), hazy || held.pixels >= pixels { return held }
        let data = try await data(url)
        try Task.checkCancellation()
        let options = [
            kCGImageSourceCreateThumbnailFromImageAlways: true, kCGImageSourceCreateThumbnailWithTransform: true,
            kCGImageSourceShouldCacheImmediately: true, kCGImageSourceThumbnailMaxPixelSize: hazy ? 48 : pixels,
        ] as [CFString: Any]
        let source = CGImageSourceCreateWithData(data as CFData, nil)
        let decoded = try need(source.flatMap { CGImageSourceCreateThumbnailAtIndex($0, 0, options as CFDictionary) }, "Picture")
        let image = hazy ? haze(decoded) : decoded
        let held = Held(UIImage(cgImage: image), pixels)
        memory.setObject(held, forKey: key(url, hazy), cost: image.bytesPerRow * image.height)
        return held
    }

    /// Discreet mode: mere colours, as soft across the whole screen as on an avatar.
    private func haze(_ image: CGImage) -> CGImage {
        let all = CIImage(cgImage: image)
        return filters.createCGImage(all.clampedToExtent().applyingGaussianBlur(sigma: 4), from: all.extent) ?? image
    }

    /// Changed on the site under the same link: read again when next shown.
    func forget(_ url: String) {
        for hazy in [false, true] { memory.removeObject(forKey: key(url, hazy)) }
        if let path = URL(string: Self.path(url)) { disk.removeCachedResponse(for: URLRequest(url: path)) }
    }

    var size: Int { disk.currentDiskUsage }

    func clear() {
        memory.removeAllObjects()
        disk.removeAllCachedResponses()
    }
}

/// A picture of the site in the room it is given; in discreet mode only its colours.
struct Picture: View {
    let url: String
    var mode = ContentMode.fill
    /// The first time it is in, and why it is not.
    var onShown: () -> Void = {}
    var onFailed: (String) -> Void = { _ in }

    @Environment(AppModel.self) private var app
    @Environment(\.displayScale) private var scale
    @State private var pixels = 0
    @State private var loaded: Loaded?

    private struct Loaded {
        let wanted: Wanted
        let image: UIImage
    }

    /// By path: a link signed anew is the same picture, and a refreshed list never blinks.
    private struct Wanted: Equatable {
        let path: String
        let hazy: Bool
        var pixels = 0
    }

    private var wanted: Wanted {
        // Censored links keep the haze without the mode: one to view once, or left over until the plain one is there.
        Wanted(path: Pictures.path(url), hazy: app.prefs.discreet || url.contains("/censored."), pixels: pixels)
    }

    private var shown: UIImage? {
        if let loaded, loaded.wanted.path == wanted.path, loaded.wanted.hazy == wanted.hazy { return loaded.image }
        return app.pictures.held(url, hazy: wanted.hazy)?.image
    }

    var body: some View {
        Color.clear
            .overlay { if let shown { Image(uiImage: shown).resizable().aspectRatio(contentMode: mode) } }
            .clipped()
            .contentShape(.rect)
            .onGeometryChange(for: CGFloat.self) { max($0.size.width, $0.size.height) } action: { side in
                // In steps, so that a turn of the screen or a growing card decodes nothing anew.
                pixels = [96, 192, 384, 768, 1536].first { CGFloat($0) >= side * scale } ?? 2560
            }
            .task(id: wanted) {
                let wanted = self.wanted
                guard wanted.pixels > 0, !url.isEmpty else { return }
                do {
                    let held = try await app.pictures.load(url, pixels: wanted.pixels, hazy: wanted.hazy)
                    loaded = Loaded(wanted: wanted, image: held.image)
                    onShown()
                } catch where !error.isCancellation {
                    onFailed(error.friendly)
                } catch {}
            }
    }
}
