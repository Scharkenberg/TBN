import Foundation
import Observation

/// Look, layout and prompts, kept on this device.
@MainActor @Observable
final class Preferences {
    private static var defaults: UserDefaults { .standard }
    private static func flag(_ key: String, _ standard: Bool = false) -> Bool { defaults.object(forKey: key) as? Bool ?? standard }
    private func keep(_ value: Any?, _ key: String) { Self.defaults.set(value, forKey: key) }

    var theme: ThemeChoice = Preferences.defaults.string(forKey: "theme").flatMap { ThemeChoice(rawValue: $0) } ?? .system { didSet { keep(theme.rawValue, "theme") } }
    var effects: Bool = Preferences.flag("effects", true) { didSet { keep(effects, "effects") } }
    var membersAsList: Bool = Preferences.flag("members_list") { didSet { keep(membersAsList, "members_list") } }
    /// Where map avatars crowd, favorites win the space.
    var mapFavoritesFirst: Bool = Preferences.flag("map_favorites_first") { didSet { keep(mapFavoritesFirst, "map_favorites_first") } }
    /// The site's "daltonien" setting: presence colours become blue and orange.
    var colorblind: Bool = Preferences.flag("colorblind") { didSet { keep(colorblind, "colorblind") } }
    /// The site's "Sound notifications" setting, mirrored: off makes the app's notifications silent too.
    var chatSound: Bool = Preferences.flag("chat_sound", true) { didSet { keep(chatSound, "chat_sound") } }
    /// The site's discreet mode, mirrored: pictures blurred, map avatars off, notifications silent and anonymous.
    var discreet: Bool = Preferences.flag("discreet") { didSet { keep(discreet, "discreet") } }
    /// Whoever's full profile is opened sees the visit. Cards never tell.
    var showVisits: Bool = Preferences.flag("show_visits") { didSet { keep(showVisits, "show_visits") } }
    /// System notifications also while the app is open, silently, beside its own.
    var notifyOpen: Bool = Preferences.flag("notify_open") { didSet { keep(notifyOpen, "notify_open") } }
    /// Live messages: what keeps the app awake after it was left.
    var awake: StayAwake.Choice = Preferences.defaults.string(forKey: "awake").flatMap { StayAwake.Choice(rawValue: $0) } ?? .off { didSet { keep(awake.rawValue, "awake") } }
    /// As the site lists them: the moderators' chats first, then the boosted.
    var moderatorsFirst: Bool = Preferences.flag("moderators_first", true) { didSet { keep(moderatorsFirst, "moderators_first") } }
    var boostedFirst: Bool = Preferences.flag("boosted_first", true) { didSet { keep(boostedFirst, "boosted_first") } }
    /// Chats pinned on this device only (conversation uids).
    var pinned: Set<String> = Set(Preferences.defaults.stringArray(forKey: "pinned_chats") ?? []) { didSet { keep(Array(pinned), "pinned_chats") } }
    var videoFilter: VideoFilter = Preferences.defaults.data(forKey: "video_filter").flatMap { try? JSONDecoder().decode(VideoFilter.self, from: $0) } ?? VideoFilter() {
        didSet {
            var kept = videoFilter
            kept.keyword = ""
            keep(try? JSONEncoder().encode(kept), "video_filter")
        }
    }
    /// The members' and the map's, one and the same.
    var memberFilter: MemberFilter = Preferences.defaults.data(forKey: "member_filter").flatMap { try? JSONDecoder().decode(MemberFilter.self, from: $0) } ?? MemberFilter() {
        didSet {
            // The keyword only until the app closes.
            var kept = memberFilter
            kept.keyword = ""
            keep(try? JSONEncoder().encode(kept), "member_filter")
        }
    }
}
