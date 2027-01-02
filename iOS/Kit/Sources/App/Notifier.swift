import BackgroundTasks
import SwiftUI
@preconcurrency import UserNotifications
import WidgetKit

/// The system's notifications, one a chat and one a kind for the rest: what came in since the app was last in front, found by asking the site.
@MainActor
final class Notifier: NSObject, UNUserNotificationCenterDelegate {
    static let task = "dev.Scharkenberg.TB.check"

    private unowned let app: AppModel
    private nonisolated var center: UNUserNotificationCenter { .current() }
    /// How many of each, by chat or kind, need no telling; nil until the app has been left once.
    private var told = Shared.defaults.dictionary(forKey: "told") as? [String: Int] {
        didSet { Shared.defaults.set(told, forKey: "told") }
    }
    /// Visits, testimonials and video comments, as the app in front last read them.
    private var counts: [String: Int] = [:]
    private var marked = Shared.defaults.integer(forKey: Outside.unread)

    init(_ app: AppModel) { self.app = app }

    /// Before the app has started: the tap that starts it arrives here.
    func start() {
        center.delegate = self
        let reply = UNTextInputNotificationAction(identifier: "reply", title: "Reply", options: .authenticationRequired, textInputButtonTitle: "Send", textInputPlaceholder: "Message")
        let read = UNNotificationAction(identifier: "read", title: "Mark as read", options: .authenticationRequired)
        center.setNotificationCategories([
            UNNotificationCategory(identifier: "chat", actions: [reply, read], intentIdentifiers: [], hiddenPreviewsBodyPlaceholder: "New message", options: []),
            UNNotificationCategory(identifier: "plain", actions: [], intentIdentifiers: [], hiddenPreviewsBodyPlaceholder: "News", options: []),
        ])
        // In front the app tells by its own cards; asked to, it leaves them in the Notification Center too.
        // Kept awake out of sight, they are all there is.
        Task {
            for await news in app.chats.news.stream where !app.front || app.prefs.notifyOpen {
                if !app.front, news.kind != .reaction { told?[news.tag] = news.kind.chat ? news.count : (told?[news.tag] ?? 0) + 1 }
                await show(news, quiet: app.front)
            }
        }
    }

    /// The system asks once.
    func ask() async { _ = try? await center.requestAuthorization(options: [.alert, .sound, .badge]) }

    // MARK: Keeping up with the app

    func heard(_ unread: Unread) { counts = Self.counts(unread) }

    private static func counts(_ u: Unread) -> [String: Int] {
        [ChatEvent.Kind.visit.rawValue: u.visits, ChatEvent.Kind.comment.rawValue: u.comments, ChatEvent.Kind.videoComment.rawValue: u.videoComments]
    }

    /// The app is left: what it showed is known, and the next look is asked for.
    func left() {
        guard let chats = app.chats.all, !app.uid.isEmpty else { return }
        told = Dictionary(chats.map { ($0.uid, $0.unread) }) { a, _ in a }.merging(counts) { a, _ in a }
        schedule()
    }

    /// When it comes is the system's choice; it learns when the app is used.
    private func schedule() {
        let next = BGAppRefreshTaskRequest(identifier: Self.task)
        next.earliestBeginDate = .now.addingTimeInterval(900)
        try? BGTaskScheduler.shared.submit(next)
    }

    /// The number on the icon and the widget; what was read, here or elsewhere, is no news any more.
    func mark(_ unread: Int, read: [String] = []) {
        if !read.isEmpty { clear(read) }
        if unread == marked { return }
        marked = unread
        Shared.defaults.set(unread, forKey: Outside.unread)
        center.setBadgeCount(unread)
        WidgetCenter.shared.reloadTimelines(ofKind: Outside.unread)
    }

    func clear(_ tags: [String]) { center.removeDeliveredNotifications(withIdentifiers: tags + tags.map { "react" + $0 }) }

    /// Signed out.
    func clear() {
        (told, counts) = (nil, [:])
        center.removeAllDeliveredNotifications()
        BGTaskScheduler.shared.cancelAllTaskRequests()
        mark(0)
    }

    // MARK: Looking

    /// One look at the site from the background: the system's refresh runs it, and so will a push once there is one.
    func check() async {
        if app.front || app.uid.isEmpty && !app.site.cachedUid() { return }
        schedule()
        await attempt {
            try await app.wake()
            let unread = try await app.site.chat.unread(active: false)
            let (known, counts) = (told, Self.counts(unread))
            // What the connection tells while this waits is in `told` at once: nothing is told twice, nor forgotten at the end.
            if known != nil {
                for u in unread.chats where u.n > told?[u.uid] ?? 0 {
                    guard let c = try await app.chats.latest(userUid: u.userUid), u.n > told?[u.uid] ?? 0 else { continue }
                    told?[u.uid] = u.n
                    await show(ChatNews(c, count: u.n), quiet: false)
                }
                for (tag, n) in counts where n > told?[tag] ?? 0 {
                    told?[tag] = n
                    let kind: ChatNews.Kind = tag == ChatEvent.Kind.visit.rawValue ? .visit : tag == ChatEvent.Kind.comment.rawValue ? .testimonial : .videoComment
                    await show(ChatNews(kind: kind, tag: tag, userUid: app.uid, name: n == 1 ? "1 \(kind.title.lowercased())" : "\(n) \(kind.title.lowercased())s", text: "", avatar: ""), quiet: false)
                }
            }
            // Read elsewhere.
            let still = Set(unread.chats.map(\.uid))
            for c in await app.db.all() where c.unread > 0 && !still.contains(c.uid) && told?[c.uid] == known?[c.uid] { await app.db.clearUnread(c.uid) }
            // Opened meanwhile: the app itself keeps count again.
            if app.front { return }
            let since = (told ?? [:]).filter { $0.value != known?[$0.key] }
            told = Dictionary(unread.chats.map { ($0.uid, $0.n) }) { a, _ in a }.merging(counts) { a, _ in a }.merging(since, uniquingKeysWith: max)
            mark(unread.chats.reduce(0) { $0 + $1.n })
        }
    }

    /// Discreet mode: only what kind it is, without a sound. With the app lock on, nothing can be answered from outside.
    private func show(_ n: ChatNews, quiet: Bool) async {
        var picture: Data?
        if n.kind.chat, !app.prefs.discreet { picture = try? await app.pictures.load(n.avatar, pixels: 256, hazy: false).image.jpegData(compressionQuality: 0.85) }
        // Read after the wait: from here to the end nothing can change it.
        let discreet = app.prefs.discreet
        let content = UNMutableNotificationContent()
        content.title = discreet ? n.kind.title : n.name
        if !discreet { content.body = n.text }
        if n.count > 1 { content.subtitle = "\(n.count) new" }
        if !quiet, !discreet, app.prefs.chatSound, n.kind != .visit { content.sound = .default }
        if quiet || n.kind == .visit { content.interruptionLevel = .passive }
        content.threadIdentifier = n.tag
        content.categoryIdentifier = n.kind.chat && !discreet && !app.lock.on ? "chat" : "plain"
        content.userInfo = ["kind": n.kind.rawValue, "chat": n.tag, "user": n.userUid, "name": n.name, "text": n.text, "avatar": n.avatar, "count": n.count]
        let id = n.kind == .reaction ? "react" + n.tag : n.tag
        // At the right edge. In the app icon's place it would take an entitlement only the paid developer program gives.
        if !discreet, let picture {
            // The system takes the file away with it.
            let file = URL.temporaryDirectory.appending(path: "\(UUID()).jpg")
            try? picture.write(to: file)
            if let sender = try? UNNotificationAttachment(identifier: "", url: file) { content.attachments = [sender] }
        }
        post(id, content)
    }

    /// Discreet mode went on or off: what the Notification Center holds is told anew, in the same order.
    func retell() async {
        for old in await center.deliveredNotifications().sorted(by: { $0.date < $1.date }) {
            let about = old.request.content.userInfo
            guard let kind = (about["kind"] as? String).flatMap(ChatNews.Kind.init), let tag = about["chat"] as? String, let user = about["user"] as? String,
                  let name = about["name"] as? String, let text = about["text"] as? String, let avatar = about["avatar"] as? String, let count = about["count"] as? Int else { continue }
            // One that came in discreet mode has the censored picture's link; the chat has the plain one by now.
            let now = app.chats.all?.first { $0.uid == tag }?.avatar ?? avatar
            await show(ChatNews(kind: kind, tag: tag, userUid: user, name: name, text: text, avatar: now, count: count), quiet: true)
        }
    }

    private func post(_ id: String, _ content: UNNotificationContent) { center.add(UNNotificationRequest(identifier: id, content: content, trigger: nil)) }

    // MARK: What the user does with one

    nonisolated func userNotificationCenter(_ center: UNUserNotificationCenter, willPresent notification: UNNotification, withCompletionHandler done: @escaping (UNNotificationPresentationOptions) -> Void) { done(.list) }

    nonisolated func userNotificationCenter(_ center: UNUserNotificationCenter, didReceive response: UNNotificationResponse, withCompletionHandler done: @escaping () -> Void) {
        let about = response.notification.request.content.userInfo
        guard let kind = (about["kind"] as? String).flatMap(ChatNews.Kind.init), let chat = about["chat"] as? String, let user = about["user"] as? String else { return done() }
        let (action, text) = (response.actionIdentifier, (response as? UNTextInputNotificationResponse)?.userText.trimmed.nonEmpty)
        // The system insists on its answer on the main thread, or ends the app.
        nonisolated(unsafe) let answered = done
        Task { @MainActor in
            await act(action, kind, chat, user, text)
            answered()
        }
    }

    private func act(_ action: String, _ kind: ChatNews.Kind, _ chat: String, _ user: String, _ text: String?) async {
        switch action {
        case "reply", "read": await answer(chat, user, text)
        case UNNotificationDefaultActionIdentifier: app.arrival = .news(kind, user)
        default: break
        }
    }

    /// Its messages read, and `text` sent; one that fails waits in the chat for a tap.
    private func answer(_ chat: String, _ user: String, _ text: String?) async {
        // Turned on since the notification came.
        if app.lock.on { return post(chat, note("Unlock the app first", chat, user)) }
        let time = BackgroundTime()
        defer { time.end() }
        var sent = text == nil
        await attempt {
            try await app.wake()
            // With the connection, as the app would: the other member's ticks and the message itself reach them by it.
            try await app.connected {
                if let last = try await app.site.chat.base(chat).messages.filter({ $0.senderUid == user }).map(\.id).max() { await app.site.chat.markRead(user, last) }
                await app.db.clearUnread(chat)
                told?[chat] = 0
                clear([chat])
                if let text { sent = await app.chats.outbox(chat).reply(text) }
            }
        }
        if !sent { post(chat, note("Not sent", chat, user)) }
    }

    private func note(_ title: String, _ chat: String, _ user: String) -> UNNotificationContent {
        let content = UNMutableNotificationContent()
        content.title = title
        content.categoryIdentifier = "plain"
        content.userInfo = ["kind": ChatNews.Kind.message.rawValue, "chat": chat, "user": user]
        return content
    }
}
