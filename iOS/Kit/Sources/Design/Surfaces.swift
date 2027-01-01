import Accessibility
import SwiftUI

// What a screen shows besides its content: waiting, failed, and the lines that come in from the top.

/// A page still loading; a wait too short to see shows nothing.
struct Waiting: View {
    @State private var late = false

    var body: some View {
        ZStack { if late { ProgressView() } }
            .frame(maxWidth: .infinity, maxHeight: .infinity)
            .task { if (try? await Task.sleep(for: .milliseconds(200))) != nil { late = true } }
    }
}

/// Tries again on a tap, and by itself once the connection is back.
struct Failed: View {
    let message: String
    let retry: () -> Void
    @Environment(AppModel.self) private var app

    var body: some View {
        ContentUnavailableView {
            Label(message, systemImage: app.online ? "exclamationmark.triangle" : "wifi.slash")
        } actions: {
            Button("Retry", action: retry).glassButton()
        }
        .onChange(of: app.online) { if app.online { retry() } }
    }
}

/// Something new while the app is open. `tag`: the place it is about, as a notification's; `avatar` nil: none shown (discreet mode).
struct News {
    let id = UUID()
    let tag: String
    let symbol: String
    let title: String
    let text: String
    let avatar: String?
    var count = 1
    let open: @MainActor () -> Void
}

/// A window's short lines ("Flash sent"), failures and news.
@MainActor @Observable
final class Notices {
    struct Line {
        let id = UUID()
        let text: String
        let failed: Bool
        /// Of a download, from 0 to 1; 0 until its size is known. The line stays as long.
        var progress: Double?
    }

    fileprivate(set) var line: Line?
    var news: News?

    func say(_ text: String) { show(Line(text: text, failed: false)) }

    /// Stays until tapped, or until the place it happened in is left.
    func fail(_ text: String) { show(Line(text: text, failed: true)) }

    /// A download: shown until its `end`, or until another line takes its place.
    func start(_ text: String) -> UUID {
        let line = Line(text: text, failed: false, progress: 0)
        show(line)
        return line.id
    }

    func reached(_ progress: Double, of id: UUID) { if line?.id == id { line?.progress = progress } }

    func end(_ id: UUID) { if line?.id == id { line = nil } }

    func left() { if line?.failed == true { line = nil } }

    /// Its time runs here, not in a view: one line may take another's place, and a window under a sheet draws it too.
    private func show(_ line: Line) {
        self.line = line
        AccessibilityNotification.Announcement(line.text).post()
        if line.failed || line.progress != nil { return }
        Task {
            try? await Task.sleep(for: .seconds(3))
            end(line.id)
        }
    }
}

/// Runs a user's action; what fails is told, a cancellation is not.
@MainActor
func attempt(_ onError: (String) -> Void = { _ in }, _ work: @MainActor () async throws -> Void) async {
    do { try await work() } catch { if !error.isCancellation { onError(error.friendly) } }
}

/// Over the whole window: news at its top, a short line above whatever bar is at its bottom, so that neither a title nor a button is covered.
/// The media viewer, with its player's controls down there, has the line at the top.
struct NoticeArea: View {
    let notices: Notices
    var lineAtTop = false
    @Environment(\.palette) private var p
    /// The home bar's room, or the keyboard's.
    @State private var below: CGFloat = 0

    var body: some View {
        VStack(spacing: Space.md) {
            if let news = notices.news { NewsCard(news: news) { notices.news = nil }.id(news.id).transition(.drop(.top)) }
            if lineAtTop { line }
            Spacer(minLength: 0)
            // The tab bar, a message box and a card's buttons all end within 84 pt of the window's lower edge, a message box within 50 of the keyboard.
            if !lineAtTop { line.padding(.bottom, max(104 - below, 68)) }
        }
        .padding(.horizontal, Space.lg)
        .onGeometryChange(for: CGFloat.self) { $0.safeAreaInsets.bottom } action: { below = $0 }
        .animation(.spring(duration: 0.35, bounce: 0.25), value: notices.news?.id)
        .animation(.spring(duration: 0.35, bounce: 0.25), value: notices.line?.id)
    }

    @ViewBuilder private var line: some View {
        if let line = notices.line {
            Button { notices.line = nil } label: {
                Label { Text(line.text) } icon: {
                    if let progress = line.progress { ProgressRing(progress: progress, size: 14) } else { Image(systemName: line.failed ? "exclamationmark.triangle.fill" : "checkmark") }
                }
                    .font(.footnote.weight(.medium))
                    .foregroundStyle(line.failed ? p.error : p.text)
                    .padding(.horizontal, Space.xl).padding(.vertical, 10)
                    .modifier(Floating(shape: Capsule()))
            }
            .buttonStyle(.plain)
            .id(line.id)
            .transition(.drop(lineAtTop ? .top : .bottom))
        }
    }
}

/// How much is done; turning until that is known. The system's own only ever turns on iOS.
struct ProgressRing: View {
    let progress: Double
    var size: CGFloat = 20
    @Environment(\.palette) private var p

    var body: some View {
        if progress > 0 {
            Circle().stroke(p.border, lineWidth: 2)
                .overlay { Circle().trim(from: 0, to: progress).stroke(p.accentInk, style: StrokeStyle(lineWidth: 2, lineCap: .round)).rotationEffect(.degrees(-90)) }
                .frame(width: size, height: size)
        } else { ProgressView().controlSize(size < 20 ? .mini : .regular) }
    }
}

private extension AnyTransition {
    static func drop(_ edge: Edge) -> AnyTransition { .move(edge: edge).combined(with: .scale(scale: 0.9)).combined(with: .opacity) }
}

/// Opens on a tap, goes by a swipe up or to a side, or by itself.
private struct NewsCard: View {
    let news: News
    let done: () -> Void
    @Environment(\.palette) private var p
    @Environment(\.accessibilityVoiceOverEnabled) private var voiceOver
    @State private var shift = CGSize.zero
    @State private var landed = false

    var body: some View {
        HStack(spacing: Space.lg) {
            if let avatar = news.avatar {
                Avatar(url: avatar, size: 40).overlay(alignment: .bottomTrailing) { mark.frame(width: 18, height: 18).background(p.accent, in: .circle).foregroundStyle(p.onAccent).font(.system(size: 10, weight: .bold)) }
            } else {
                mark.frame(width: AvatarSize.sm, height: AvatarSize.sm).background(p.accentSoft, in: .circle).foregroundStyle(p.accentInk)
            }
            VStack(alignment: .leading, spacing: 1) {
                Text(news.title).font(.subheadline.weight(.semibold)).lineLimit(1)
                if !news.text.isEmpty { Text(news.text).font(.footnote).foregroundStyle(p.textSecondary).lineLimit(2) }
            }
            .frame(maxWidth: .infinity, alignment: .leading)
            if news.count > 1 { Tag(countLabel(news.count), .solid(p.accent), round: true) }
        }
        .padding(.horizontal, Space.xl).padding(.vertical, 10)
        .modifier(Floating(shape: RoundedRectangle(cornerRadius: Radius.lg)))
        .frame(maxWidth: 420)
        .offset(shift)
        .opacity(1 - min(abs(shift.width) / 300, 1))
        .onTapGesture {
            done()
            news.open()
        }
        .gesture(
            DragGesture(minimumDistance: 8)
                .onChanged { shift = CGSize(width: $0.translation.width, height: min($0.translation.height, 0)) }
                .onEnded { _ in if abs(shift.width) > 90 || shift.height < -20 { done() } else { withAnimation(.bouncy) { shift = .zero } } }
        )
        .accessibilityElement(children: .combine)
        .accessibilityAddTraits(.isButton)
        .task {
            // The kind's mark pops onto the picture once the card has landed.
            withAnimation(.bouncy.delay(0.16)) { landed = true }
            AccessibilityNotification.Announcement("\(news.title). \(news.text)").post()
            if (try? await Task.sleep(for: .seconds(voiceOver ? 12 : 4.5))) != nil { done() }
        }
    }

    private var mark: some View { Image(systemName: news.symbol).scaleEffect(landed ? 1 : 0.01) }
}
