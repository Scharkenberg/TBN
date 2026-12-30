import Foundation
import Synchronization

private let paris: Calendar = {
    var c = Calendar(identifier: .gregorian)
    c.timeZone = TimeZone(identifier: "Europe/Paris")!
    return c
}()

/// Server dates are Paris local time ("2026-12-30 02:05:00"); 0 when missing.
func serverTime(_ s: String) -> Int {
    let n = s.split { !$0.isNumber }.compactMap { Int($0) }
    guard n.count >= 6, n[0] > 0, let d = paris.date(from: DateComponents(year: n[0], month: n[1], day: n[2], hour: n[3], minute: n[4], second: n[5])) else { return 0 }
    return Int(d.timeIntervalSince1970) * 1000
}

private let ago = Pattern(#"(\d+) (second|minute|hour|day|week|month|year)s? ago"#)
private let units = [
    "second": 1_000, "minute": 60_000, "hour": 3_600_000, "day": dayMs, "week": 7 * dayMs, "month": dayMs * 30_437 / 1000, "year": dayMs * 365,
]

/// The window the site's words stand for when read at `at`; nil when they tell no time.
func moment(_ words: String, _ at: Int) -> Moment? {
    if let m = ago.first(in: words) {
        let (n, unit) = (Int(m[1])!, units[m[2]]!)
        // Calendar months and years are not all as long as the average.
        let slack = unit > 7 * dayMs ? 2 * dayMs : 0
        return Moment(from: at - (n + 1) * unit - slack, to: at - n * unit + slack)
    }
    let words = words.lowercased()
    let today = Int(paris.startOfDay(for: Date(timeIntervalSince1970: Double(at) / 1000)).timeIntervalSince1970) * 1000
    if words.contains("yesterday") { return Moment(from: today - dayMs, to: today) }
    if words.contains("today") { return Moment(from: today, to: at) }
    if words.contains("now") { return Moment(from: at, to: at) }
    return nil
}

private let cssURL = Pattern(#"url\(["']?([^"')]+)"#)
private let cssWidth = Pattern(#"width:\s*(\d+)"#)

func backgroundURL(_ style: String) -> String { cssURL.first(in: style)?[1] ?? "" }

/// The uuid a video thumbnail URL carries (`…/video-thumb/<uuid>_…`); what `Session.videoSource` takes.
func videoUuid(_ thumb: String) -> String { thumb.after("video-thumb/").before("_") }

/// What this session's looks at each member left open of when they were last online.
let seenBefore = Mutex<[String: Moment]>([:])

extension HTML {
    var presence: Presence { hasClass("online") ? .online : hasClass("last24h") ? .recent : .offline }

    /// A star bar's width as 0 to 5 stars.
    var stars: Int { (cssWidth.first(in: all(".stars .bar").attr("style")).flatMap { Int($0[1]) } ?? 0) / 20 }

    /// Last online, narrowed by earlier looks while they fit what the site says now: a time once read in minutes stays when the
    /// site moves on to hours, and whoever was seen online left no earlier than that.
    private func lastSeen(_ at: Int) -> Moment? {
        let uid = attr("data-user-uid")
        if presence == .online {
            seenBefore.withLock { $0[uid] = Moment(from: at, to: at + dayMs) }
            return nil
        }
        guard let m = moment(all(".last_connection_date").text, at) else { return nil }
        // A profile page's own card may carry no uid.
        if uid.isEmpty { return m }
        return seenBefore.withLock {
            let narrowed = $0[uid]?.and(m) ?? m
            $0[uid] = narrowed
            return narrowed
        }
    }

    /// `at`: when the markup came from the site; a page kept on disk says "ago" from then.
    func member(at: Int = now) throws -> Member {
        let name = try need(first(".uc_name"), "Member")
        let picture = all(".uc_avatar img").attr("src")
        let mobility = all(".uc_pref.mobility").text
        return Member(
            uid: attr("data-user-uid"),
            name: name.all(".pseudo").label,
            age: name.all(".age").text,
            city: all(".uc_loc .uc_city").text,
            avatar: picture.isEmpty ? backgroundURL(all(".ac_avatar").attr("style")) : picture,
            presence: presence,
            premium: hasClass("is_premium") || hasClass("true_premium"),
            certified: hasClass("is_certified"),
            favorite: hasClass("is_favorite"),
            pumping: all(".uc_pref.pumping").text,
            // The site writes one of them lower case ("hosts", "visits"), the pair capitalised: one way everywhere.
            mobility: mobility.prefix(1).uppercased() + mobility.dropFirst(),
            presentation: all(".uc_presentation .pTxt").text,
            availableNow: hasClass("dispo_now"),
            isNew: hasClass("is_new"),
            rank: Rank(moderator: hasClass("is_moderator"), boosted: hasClass("is_boosted")),
            seen: lastSeen(at)
        )
    }

    func comments(_ moments: Moments) -> [Comment] {
        all(".comment_card").map {
            Comment(
                id: $0.attr("data-id"),
                userUid: $0.attr("data-user-uid"),
                name: $0.all(".pseudo").label,
                age: $0.all(".age").text,
                avatar: backgroundURL($0.all(".cc_avatar").attr("style")),
                text: $0.all(".cc_message2, .cc_message").text,
                at: moments.at($0.attr("data-type") + $0.attr("data-id"), $0.all(".cc_date").text),
                rating: $0.stars,
                deletable: $0.first(".delete_comment_card") != nil
            )
        }
    }
}

/// What several parts of the site layer ask alike.
extension Session {
    func photos(_ uid: String) async throws -> [Photo] {
        try await post("api/medias/get_photos_list", ["action": "v5_get_photos_list", "user_uid": uid])["list"].array
            .map { Photo(uid: $0["uid"].string, url: $0["path"].string, video: $0["type"].string == "video") }
    }

    /// The gallery popin's full-size signed URLs, in its order; `query` as the site sends it, e.g. "uid=self&type=private".
    func largePhotos(_ query: String) async throws -> [(uid: String, url: String)] {
        HTML(try await get("version5/popins/user_galerie.php?\(query)")).all("[data-uid][data-filePath]").map { ($0.attr("data-uid"), $0.attr("data-filePath")) }
    }

    func videoSource(_ uuid: String) async throws -> String {
        let r = try await post("api/videos/get_html_player", ["action": "video_getHTMLplayer", "uuid": uuid])
        return try need(HTML(r["html"].string).first("video source"), "Video").attr("src")
    }

    /// `more` is an object on the site: more[usurpation_owner], more[video_uid].
    func alert(_ uid: String, _ type: String, _ message: String, photosAreMine: Bool?, videoUid: String? = nil) async throws {
        var fields: Fields = ["action": "send_alert", "uid": uid, "type": type, "message": message]
        if type == stolenPhotos { fields.fields.append(("more[usurpation_owner]", photosAreMine == false ? "other" : "self")) }
        if let videoUid { fields.fields.append(("more[video_uid]", videoUid)) }
        try await post("actions.php", fields).done()
    }

    /// Favorites ("favoris") and blocklist ("blacklist"); filter: "to" = mine, "from" = of me.
    func listIds(_ type: String, _ filter: String, _ keyword: String = "") async throws -> [String] {
        try await post("actions.php", ["action": "v5_favoritesDisplay_getList", "type": type, "filter": filter, "keyword": keyword])["resultList"].string
            .split(separator: ",").map(String.init)
    }
}
