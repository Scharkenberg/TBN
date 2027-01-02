import AVFoundation
import Combine
import SwiftUI

// A message as it looks: the bubble, what is in it, its reactions and its menu.

/// One mark: sent; two: read.
struct Ticks: View {
    let read: Bool
    @Environment(\.palette) private var p
    @ScaledMetric(relativeTo: .caption) private var height: CGFloat = 9

    var body: some View { Self.text(read, p, height).accessibilityLabel(read ? "Read" : "Sent") }

    static func text(_ read: Bool, _ p: Palette, _ height: CGFloat) -> Text {
        Text(Image(uiImage: drawn(read ? 2 : 1, height)).renderingMode(.template)).foregroundStyle(read ? p.accentInk : p.textSecondary)
    }

    /// By count and height, which follows the text size.
    private static var held: [[CGFloat]: UIImage] = [:]

    /// Fine, round strokes: a font's own ticks are neither.
    private static func drawn(_ n: Int, _ h: CGFloat) -> UIImage {
        let size = CGSize(width: h * (n == 2 ? 1.67 : 1.17), height: h)
        if let image = held[[size.width, h]] { return image }
        let image = UIGraphicsImageRenderer(size: size).image { _ in
            let path = UIBezierPath()
            for i in 0..<n {
                let x = h / 9 + CGFloat(i) * h * 0.5
                path.move(to: CGPoint(x: x, y: h * 0.55))
                path.addLine(to: CGPoint(x: x + h * 0.35, y: h * 0.88))
                path.addLine(to: CGPoint(x: x + h * 0.95, y: h * 0.12))
            }
            (path.lineWidth, path.lineCapStyle, path.lineJoinStyle) = (1.4 * h / 9, .round, .round)
            UIColor.black.setStroke()
            path.stroke()
        }
        held[[size.width, h]] = image
        return image
    }
}

struct DayLabel: View {
    let t: Int
    @Environment(\.palette) private var p

    var body: some View {
        Text(dayLabel(t, full: true)).font(.caption.weight(.medium)).foregroundStyle(p.textSecondary).padding(.vertical, Space.md).frame(maxWidth: .infinity).accessibilityAddTraits(.isHeader)
    }
}

/// A message as a chat shows it, at most `width` wide.
struct MessageBubble: View {
    let row: ThreadRow.Msg
    let name: String
    let width: CGFloat
    var translation: String?
    /// A voice message plays.
    var plays = false
    @Environment(AppModel.self) private var app
    @Environment(\.palette) private var p
    @ScaledMetric(relativeTo: .body) private var line: CGFloat = 24
    /// Beside the time, which is a little smaller than a caption.
    @ScaledMetric(relativeTo: .caption2) private var tick: CGFloat = 9

    private var m: Message { row.m }
    private var media: Bool { !m.mediaRef.isEmpty && !m.deleted }

    /// Inside a group the corners facing the neighbours are squared, so the run reads as one block.
    static func shape(_ r: ThreadRow.Msg) -> UnevenRoundedRectangle {
        let (round, square): (CGFloat, CGFloat) = (18, Radius.xs)
        let (top, bottom) = (r.first ? round : square, r.last ? round : square)
        return r.own ? UnevenRoundedRectangle(topLeadingRadius: round, bottomLeadingRadius: round, bottomTrailingRadius: bottom, topTrailingRadius: top)
            : UnevenRoundedRectangle(topLeadingRadius: top, bottomLeadingRadius: bottom, bottomTrailingRadius: round, topTrailingRadius: round)
    }

    var body: some View {
        let shape = Self.shape(row)
        VStack(alignment: .leading, spacing: Space.xs) {
            if !m.quote.isEmpty, !m.deleted { Quote(author: row.quotesSelf.map { $0 ? "You" : name }, text: m.quote) }
            if media { picture }
            if !m.audio.isEmpty, !m.deleted { VoiceClip(url: m.audio, plays: plays) }
            if !m.location.isEmpty, !m.deleted { place }
            // A flash says so, also once deleted: a tag of its own, the bubble keeps its sender's colour.
            if m.type == "flash" { Mark(text: "Flash", symbol: "bolt.fill") }
            if m.webcam, !m.deleted { Mark(text: "Webcam", symbol: "video.fill") }
            words.padding(.horizontal, media ? Space.sm : 0)
            if let translation { Text(translation).font(.subheadline).italic().foregroundStyle(p.textSecondary) }
        }
        .padding(.horizontal, media ? Space.xs : 10).padding(.vertical, media ? Space.xs : 7)
        .bubble(row.own ? p.bubbleSelf : p.bubbleOther, p, in: shape)
        .frame(maxWidth: width, alignment: row.own ? .trailing : .leading)
        .task { if m.text.contains("[e:") { await app.smileys.load(app.pictures) } }
    }

    private var words: some View {
        let time = Text(verbatim: "  \(hhmm(m.date))").font(.caption2).foregroundStyle(p.textSecondary)
        let text = m.deleted ? Text(m.kind).italic().foregroundStyle(p.textSecondary) : app.smileys.text(m.text, height: m.text.onlySmileys ? line * 2 : line)
        return Text("\(text)\(time)\(progress)")
    }

    /// How far an own message got.
    private var progress: Text {
        guard row.own else { return Text(verbatim: "") }
        if let pending = row.pending { return Text(" \(Image(systemName: pending.failed ? "exclamationmark.circle" : "clock"))").font(.caption2).foregroundStyle(pending.failed ? p.error : p.textSecondary) }
        return Text(" \(Ticks.text(m.read, p, tick))").font(.caption2)
    }

    @ViewBuilder private var picture: some View {
        let symbol = m.viewed ? "eye.slash" : "timer"
        if m.expiring, !row.own {
            Label(!m.viewed ? m.kind : m.video ? "Viewed video" : "Viewed photo", systemImage: symbol).font(.subheadline).foregroundStyle(m.viewed ? p.textSecondary : p.text).padding(.horizontal, Space.md).padding(.vertical, Space.sm)
        } else {
            Picture(url: m.photoUrl)
                .frame(width: 210, height: 210)
                .background(p.media)
                .overlay { if m.video { PlayMark() } }
                .overlay(alignment: .topLeading) { if m.expiring { Label(m.viewed ? "Viewed" : "View once", systemImage: symbol).font(.caption2).foregroundStyle(p.onMedia).padding(.horizontal, Space.sm).padding(.vertical, 2).background(p.scrim, in: .capsule).padding(Space.sm) } }
                .overlay(alignment: .topTrailing) { if m.live { Tag("Live", .media).padding(Space.sm) } }
                .clipShape(.rect(cornerRadius: 14))
        }
    }

    @ViewBuilder private var place: some View {
        if let url = URL(string: "https://maps.apple.com/?ll=\(m.location)&q=\(m.location)") { Link(destination: url) { Label("Location", systemImage: "mappin.and.ellipse").font(.subheadline) }.tint(p.accentInk) }
    }
}

/// What a message is, over its text.
private struct Mark: View {
    let text: String
    let symbol: String
    @Environment(\.palette) private var p

    var body: some View {
        Label(text, systemImage: symbol).font(.caption.weight(.medium)).tightLabel().foregroundStyle(p.onAccent).padding(.horizontal, Space.md).padding(.vertical, 2).background(p.accent, in: .capsule)
    }
}

/// A quoted message: an accent bar, who wrote it, the text beneath. Without an `author` it is not among those loaded.
struct Quote: View {
    let author: String?
    let text: String
    var lines = 2
    @Environment(\.palette) private var p

    var body: some View {
        VStack(alignment: .leading, spacing: 0) {
            if let author { Text(author).font(.caption.weight(.medium)).foregroundStyle(p.accentInk).lineLimit(1) }
            SmileyText(text).font(.footnote).foregroundStyle(p.textSecondary).lineLimit(lines)
        }
        .padding(.leading, Space.md + 3).padding(.trailing, Space.md).padding(.vertical, Space.xs)
        .background(p.text.opacity(0.07))
        .overlay(alignment: .leading) { p.accent.frame(width: 3) }
        .clipShape(.rect(cornerRadius: Radius.sm))
    }
}

/// One plays at a time; at its end it is back at the start.
private struct VoiceClip: View {
    let url: String
    let plays: Bool
    @Environment(AppModel.self) private var app
    @Environment(\.palette) private var p
    @State private var player: AVPlayer?
    @State private var playing = false
    @MainActor private static weak var current: AVPlayer?

    var body: some View {
        HStack(spacing: Space.md) {
            if plays {
                Button(playing ? "Pause" : "Play", systemImage: playing ? "pause.fill" : "play.fill", action: toggle).labelStyle(.iconOnly).font(.title3).foregroundStyle(p.accentInk).frame(width: 36, height: 36).contentShape(.rect).buttonStyle(.borderless)
            } else { Image(systemName: "waveform").foregroundStyle(p.accentInk) }
            if let player {
                TimelineView(.periodic(from: .now, by: playing ? 0.25 : 3600)) { _ in
                    let (at, length) = (player.currentTime().seconds, player.currentItem?.duration.seconds ?? 0)
                    HStack {
                        ProgressView(value: length > 0 ? min(at / length, 1) : 0).tint(p.accentInk)
                        Text(playTime(at)).font(.caption).monospacedDigit().foregroundStyle(p.textSecondary)
                    }
                }
                .frame(width: 150)
            } else { Text("Voice message").font(.subheadline).foregroundStyle(p.textSecondary) }
        }
        .task(id: player) {
            guard let player else { return }
            // Paused by another one, a call or the end alike.
            for await status in player.publisher(for: \.timeControlStatus).values { playing = status != .paused }
        }
        .task(id: player) {
            guard let item = player?.currentItem else { return }
            for await _ in NotificationCenter.default.notifications(named: AVPlayerItem.didPlayToEndTimeNotification, object: item).map({ _ in }) {
                player = nil
                playing = false
                Sound.rest()
            }
        }
        .onDisappear {
            guard playing else { return }
            player?.pause()
            playing = false
            Sound.rest()
        }
    }

    private func toggle() {
        if playing {
            player?.pause()
            return Sound.rest()
        }
        if player == nil, let item = try? app.item(url) { player = AVPlayer(playerItem: item) }
        Self.current?.pause()
        Self.current = player
        Sound.play()
        player?.play()
    }
}
