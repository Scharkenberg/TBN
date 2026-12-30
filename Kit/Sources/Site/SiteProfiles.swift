import Foundation
import Synchronization

private let popinLat = Pattern(#"this\.lat\s*=\s*(-?[\d.]+)"#)
private let popinLng = Pattern(#"this\.lng\s*=\s*(-?[\d.]+)"#)
private let number = Pattern(#"\d+"#)
private let pseudo = Pattern(#"user_pseudo\s*=\s*"([^"]*)""#)
private let tako = Pattern(#"datas\.tako\s*=\s*"?(\w+)"#)
private let toka = Pattern(#"datas\.toka\s*=\s*"(\w+)""#)

final class SiteProfiles: Sendable {
    private struct State {
        /// The last profiles seen this session, the newest last: one opened again shows at once and is updated in place.
        var seen: [Profile] = []
        /// The flash popin read for the texts, kept for the send that follows (its one-time values are still unused).
        var flashForms: [String: (at: Int, html: String)] = [:]
    }

    private let s: Session
    private let socket: Socket
    private let moments: Moments
    /// Takes the linked accounts of each profile opened.
    private let keepSocials: @Sendable (String, [Social]) async -> Void
    private let state = Mutex(State())
    let favoriteChanged = Flow<FavoriteChange>()

    init(_ session: Session, _ socket: Socket, _ moments: Moments, keepSocials: @escaping @Sendable (String, [Social]) async -> Void) {
        s = session
        self.socket = socket
        self.moments = moments
        self.keepSocials = keepSocials
    }

    func seen(_ uid: String) -> Profile? { state.withLock { $0.seen.last { $0.member.uid == uid } } }

    func keep(_ p: Profile) {
        state.withLock {
            $0.seen.removeAll { $0.member.uid == p.member.uid }
            $0.seen = $0.seen.suffix(23) + [p]
        }
    }

    func reset() { state.withLock { $0 = State() } }

    func profile(_ uid: String) async throws -> Profile {
        // The list has the profile picture only small and cut; the gallery starts with its original, under its own uid.
        async let gallery = s.largePhotos("uid=\(uid)")
        async let listed = s.photos(uid)
        let page = try await s.get("version5/user_profil.php?overlay&uid=\(uid)&v=1")
        let (original, photos) = try await (gallery.first, listed)
        let (profile, socials) = try read(page, uid, original, photos)
        await keepSocials(uid, socials)
        return profile
    }

    private func read(_ page: String, _ uid: String, _ original: (uid: String, url: String)?, _ photos: [Photo]) throws -> (Profile, [Social]) {
        let card = try need(HTML(page).first(".u_card"), "Profile")
        var member = try card.member()
        member.uid = uid
        let comments = card.comments(moments)
        let networks: [String: Social.Network] = ["uc_twitter_name": .x, "uc_instagram_name": .instagram, "uc_snapchat_name": .snapchat]
        let socials = card.all(".uc_sns a[href^=https://]").compactMap { a in networks[a.attr("class")].map { Social(network: $0, name: a.text, url: a.attr("href")) } }
        // The heading carries the total ("12 testimonies"): more exist exactly when it exceeds those shown.
        let total = card.first(".uc_comments_title").flatMap { number.first(in: $0.ownText) }.flatMap { Int($0[0]) } ?? 0
        let serology = card.all(".uc_pref.serologie").text
        let keys = tako.first(in: page).flatMap { a in toka.first(in: page).map { Profile.VisitKeys(tako: a[1], toka: $0[1]) } }
        let newPicture = original.flatMap { o in photos.contains { $0.uid == o.uid } ? nil : o.url }
        return (Profile(
            member: member,
            // The value without the site's label ("Serology: …").
            serology: serology.contains(": ") ? serology.after(": ") : serology,
            socials: socials,
            photos: photos.map { $0.uid == "profile" ? Photo(uid: $0.uid, url: newPicture ?? $0.url, video: $0.video) : $0 },
            comments: comments,
            moreComments: total > comments.count,
            own: card.hasClass("self"),
            commentCount: max(total, comments.count),
            visitKeys: keys
        ), socials)
    }

    /// Tells the member that the user opened the profile just read; reading it reports nothing.
    func visit(_ p: Profile) async throws {
        let keys = try need(p.visitKeys, "Visit")
        let r = try await s.post("api/users/record_visit", ["action": "user_record_visit", "uid": p.member.uid, "tako": keys.tako, "toka": keys.toka, "f": "g"]).done()
        await socket.notify(p.member.uid, .visit, r)
    }

    func moreComments(_ uid: String, from start: Int) async throws -> (comments: [Comment], more: Bool) {
        let r = try await s.post("actions.php", ["action": "ucard_loadMoreComments", "user_uid": uid, "startIndex": start])
        return (HTML(r["cards_html"].string).comments(moments), r["has_more"].string == "1")
    }

    @discardableResult
    func toggleFavorite(_ uid: String) async throws -> Bool {
        // "status" only says the toggle went through; "is_favorite" is what the member now is, as the site's own script reads it.
        let on = try await s.post("actions.php", ["action": "send_favorite", "to_uid": uid]).done()["is_favorite"].int > 0
        favoriteChanged.send(FavoriteChange(uid: uid, on: on))
        return on
    }

    func canComment(_ uid: String) async throws -> Bool {
        try await s.post("api/users/get_comments_form", ["action": "ucard_loadCommentsForm", "user_uid": uid])["can_comment"].string == "1"
    }

    func comment(_ uid: String, _ text: String) async throws {
        let r = try await s.post("actions.php", ["action": "addComment", "uid": uid, "message": text]).done()
        // As the site's page does: the member hears of it at once.
        await socket.notify(uid, .comment, .object(r.object.filter { $0.key.hasSuffix("_notify") }))
    }

    func videoURL(_ photo: Photo) async throws -> String { try await s.videoSource(need(videoUuid(photo.url).nonEmpty, "Video")) }

    private func flashForm(_ uid: String, keep: Bool) async throws -> HTML {
        let kept = state.withLock { $0.flashForms.removeValue(forKey: uid) }
        let form = if let kept, now - kept.at < 60_000 { kept.html } else { try await s.get("version5/popins/confirm_flash.php?uid=\(uid)") }
        if keep { state.withLock { $0.flashForms[uid] = (now, form) } }
        return HTML(form)
    }

    func flashTexts(_ uid: String) async throws -> [Choice] {
        try await flashForm(uid, keep: true).all("[data-value]").map { Choice(id: $0.attr("data-value"), label: $0.text) }
    }

    /// tako and toka are one-time values in the popin's script.
    func flash(_ uid: String, _ textId: String) async throws {
        let js = try await flashForm(uid, keep: false).all("script").map(\.data).joined(separator: "\n")
        let me = try pseudo.need(js, "Flash")
        let (a, b) = (try tako.need(js, "Flash"), try toka.need(js, "Flash"))
        let r = try await s.post("api/chat/send_flash", ["action": "send_flash", "text_id": textId, "uid": uid, "tako": a, "toka": b, "fp": s.fingerprint]).done()
        await socket.notify(uid, .flash, .object(r.object.merging(["user_pseudo": .string(me), "user_uid": .string(s.uid.value)]) { $1 }))
    }

    func block(_ uid: String) async throws {
        try await s.post("actions.php", ["action": "send_block", "to_user_uid": uid, "length": 12]).done()
        await socket.notify(uid, .blocked)
        // The same for the app itself: their chat goes from either side.
        socket.events.send(ChatEvent(kind: .blocked, userUid: uid))
    }

    func report(_ uid: String, _ type: String, _ message: String, photosAreMine: Bool?) async throws {
        try await s.alert(uid, type, message, photosAreMine: photosAreMine)
    }

    /// `uid`: the member whose profile shows the testimonial.
    func deleteComment(_ id: String, on uid: String) async throws {
        try await s.post("actions.php", ["action": "remove_comment", "id": id, "card_user_uid": uid]).done()
    }

    /// nil when hidden or premium-only. The popin only shows a small map: asking it leaves no trace with the member.
    func location(_ uid: String) async throws -> Place? {
        let js = try await s.get("version5/popins/user_position.php?uid=\(uid)")
        guard let lat = popinLat.first(in: js).flatMap({ Double($0[1]) }), let lng = popinLng.first(in: js).flatMap({ Double($0[1]) }) else { return nil }
        return Place(lat: lat, lng: lng)
    }

    func shareLink() async throws -> String { try need(await s.post("actions.php", ["action": "get_share_link"])["link"].string.nonEmpty, "Link") }
}

extension String {
    var nonEmpty: String? { isEmpty ? nil : self }
}
