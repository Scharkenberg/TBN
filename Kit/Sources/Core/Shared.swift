import Foundation

/// What the app shares with its extensions. Installed without the group (signed another way), the app keeps to itself and they find nothing.
enum Shared {
    static let id = "group.dev.Scharkenberg.TB"
    private static let there = FileManager.default.containerURL(forSecurityApplicationGroupIdentifier: id) != nil

    /// The app's own files (the chat cache, the learned times), in no backup.
    static let folder: URL = {
        var folder = URL.applicationSupportDirectory.appending(path: "Own", directoryHint: .isDirectory)
        try? FileManager.default.createDirectory(at: folder, withIntermediateDirectories: true)
        var values = URLResourceValues()
        values.isExcludedFromBackup = true
        try? folder.setResourceValues(values)
        return folder
    }()

    static var defaults: UserDefaults { there ? UserDefaults(suiteName: id) ?? .standard : .standard }
    static var cookies: HTTPCookieStorage { there ? .sharedCookieStorage(forGroupContainerIdentifier: id) : .shared }
}

/// Kinds of the widget and the control, the same on both sides.
enum Outside {
    static let unread = "unread"
    static let available = "available"
    /// The widget's link into the app.
    static let chats = URL(string: "twoballoons://chats")!
}
