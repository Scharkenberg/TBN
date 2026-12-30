import SwiftUI

/// The site's chat smileys: `[e:1]` to `[e:10]` in a message's text, white figures drawn by the site, here in the text's colour.
@MainActor @Observable
final class Smileys {
    static let ids = (1...10).map(String.init)
    nonisolated static func code(_ id: String) -> String { "[e:\(id)]" }

    private var files: [String: UIImage] = [:]
    /// Drawn at a size: an image inside text cannot be resized there.
    @ObservationIgnored private var sized: [String: Image] = [:]
    @ObservationIgnored private var loading = false

    /// Fetched once, when the first is to be shown; an emoji stands in until then.
    func load(_ pictures: Pictures) async {
        if loading || files.count == Self.ids.count { return }
        loading = true
        defer { loading = false }
        for id in Self.ids where files[id] == nil {
            let url = "\(site)/version5/custom/lespompeurs/img/smiley/smiley_\(id)_white.png"
            if let data = try? await pictures.data(url), let image = UIImage(data: data) { files[id] = image }
        }
    }

    func image(_ id: String, height: CGFloat) -> Image? {
        guard let file = files[id] else { return nil }
        let key = "\(id)@\(height)"
        if let kept = sized[key] { return kept }
        let size = CGSize(width: file.size.width * height / file.size.height, height: height)
        let image = Image(uiImage: UIGraphicsImageRenderer(size: size).image { _ in file.draw(in: CGRect(origin: .zero, size: size)) }.withRenderingMode(.alwaysTemplate))
        sized[key] = image
        return image
    }

    /// `text` with its smileys drawn, `height` points high.
    func text(_ text: String, height: CGFloat) -> Text {
        guard text.contains("[e:") else { return Text(verbatim: text) }
        var all = Text(verbatim: "")
        var from = text.startIndex
        for m in text.matches(of: /\[e:(\w+)\s*\]/) {
            let before = Text(verbatim: String(text[from..<m.range.lowerBound]))
            if let image = image(String(m.1), height: height) { all = Text("\(all)\(before)\(image)") } else { all = Text("\(all)\(before)\(Text(verbatim: "🙂"))") }
            from = m.range.upperBound
        }
        return Text("\(all)\(Text(verbatim: String(text[from...])))")
    }
}

extension String {
    /// Where a picture cannot be shown: each smiley as one emoji.
    var smileysAsText: String { contains("[e:") ? replacing(/\[e:(\w+)\s*\]/, with: "🙂") : self }

    /// Shown large then, as on the site.
    var onlySmileys: Bool { contains("[e:") && replacing(/\[e:(\w+)\s*\]/, with: "").trimmed.isEmpty }
}

/// A preview or a quote: its smileys a little higher than the letters.
struct SmileyText: View {
    let text: String
    @Environment(AppModel.self) private var app
    @ScaledMetric(relativeTo: .subheadline) private var height: CGFloat = 19

    init(_ text: String) { self.text = text }

    var body: some View {
        app.smileys.text(text, height: height).task { if text.contains("[e:") { await app.smileys.load(app.pictures) } }
    }
}
