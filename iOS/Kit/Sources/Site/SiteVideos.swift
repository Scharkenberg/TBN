import Foundation
import Synchronization

private let videoBatch = 30

final class SiteVideos: Sendable {
    private struct State {
        /// The last search and its first result, so its first page of cards can be kept for the next start.
        var last: (filter: VideoFilter, first: String?)?
        /// Video links by uuid for ten minutes: a preview and the play that follows ask once, not twice.
        var sources: [String: (at: Int, url: String)] = [:]
    }

    private let s: Session
    private let socket: Socket
    private let cache: URL
    private let moments: Moments
    private let state = Mutex(State())

    init(_ session: Session, _ socket: Socket, _ moments: Moments, cache: URL) {
        s = session
        self.socket = socket
        self.moments = moments
        self.cache = cache
    }

    func search(_ filter: VideoFilter) async throws -> [String] {
        let uids = try await find(filter)
        state.withLock { $0.last = (filter, uids.first) }
        return uids
    }

    private func find(_ f: VideoFilter) async throws -> [String] {
        try await s.post("api/videos/search", [
            "action": "user_videos_search", "keyword": f.keyword, "order": f.order, "visited": f.visited, "minAge": f.minAge, "maxAge": f.maxAge,
        ]).need("videos_list").array.map(\.string)
    }

    /// The first page last seen for `filter`, from disk; empty when none is kept.
    func cached(_ filter: VideoFilter) async -> [Video] {
        let parts = ((try? String(contentsOf: cache, encoding: .utf8)) ?? "").split(separator: "\n", maxSplits: 1).map(String.init)
        guard parts.count == 2, parts[0] == filter.key, let written = cache.modified, let cards = try? JSON(parsing: parts[1]) else { return [] }
        return videos(cards, at: written)
    }

    /// Cards with empty markup are dropped, so a batch can come back shorter.
    func cards(_ uids: [String]) async throws -> [Video] {
        let cards = try await fetch(uids)
        // The first page of a search is kept, so the grid shows at once on the next start and updates in place.
        if let last = state.withLock({ $0.last }), let first = uids.first, first == last.first {
            try? Data("\(last.filter.key)\n\(cards.encoded)".utf8).write(to: cache, options: .atomic)
        }
        return videos(cards)
    }

    private func fetch(_ uids: [String]) async throws -> JSON {
        try await s.post("api/videos/get_cards", ["action": "user_videos_getCards", "uids": uids, "week_uid": ""]).need("cards")
    }

    private func videos(_ cards: JSON, at: Int = now) -> [Video] {
        cards.array.compactMap { card in
            guard let e = HTML(card["html"].string).first(".uv_card") else { return nil }
            let uid = card["uid"].string
            let thumb = backgroundURL(e.all(".thumbsCtn").attr("style"))
            let (stats, posted) = self.stats(e, uid, at)
            return Video(
                uid: uid,
                uuid: videoUuid(thumb),
                userUid: e.attr("data-user-uid"),
                title: e.all(".uv_title").text,
                duration: e.all(".duration").text,
                thumb: thumb,
                userName: e.all(".uc_user .pseudo").label,
                userAge: e.all(".uc_user .age").text,
                rating: e.stars,
                stats: stats,
                posted: posted
            )
        }
    }

    /// "3 grades • 115 views • 5 months ago": the counts, and when it was posted.
    private func stats(_ e: HTML, _ uid: String, _ at: Int = now) -> (String, Moment?) {
        let parts = e.all(".uv_details").text.split(separator: "•").map { $0.trimmingCharacters(in: .whitespaces) }
        guard let last = parts.last, let posted = moments.at("video\(uid)", last, at) else { return (parts.joined(separator: " • "), nil) }
        return (parts.dropLast().joined(separator: " • "), posted)
    }

    func source(_ uuid: String) async throws -> String {
        if let known = state.withLock({ $0.sources[uuid] }), now - known.at < 600_000 { return known.url }
        let url = try await s.videoSource(uuid)
        state.withLock {
            $0.sources = $0.sources.filter { now - $0.value.at < 600_000 }
            $0.sources[uuid] = (now, url)
        }
        return url
    }

    /// The comments, and the own grade from the video's popin (its rating form starts at the grade given), fetched together.
    func details(_ uid: String) async throws -> VideoDetails {
        async let popin = s.get("version5/popins/user_video.php?overlay&uid=\(uid)&v=1")
        let r = try await s.post("api/videos/get_comments", ["action": "user_video_get_comments", "uid": uid])
        let form = HTML(try await popin).first("#user_video_popin_form")
        let (stats, posted) = self.stats(HTML(r["html_note"].string), uid)
        return VideoDetails(
            stats: stats, posted: posted, commentsTitle: r["titleV5"].string, comments: HTML(r["html_comments"].string).comments(moments),
            mine: form?.stars ?? 0, myComment: form?.all("textarea[name=comment]").text ?? ""
        )
    }

    /// The site's search matches the uploader's name; other hits are filtered out page by page. Not kept as the grid's last search.
    func byUploader(_ video: Video) async throws -> [Video] {
        var out: [Video] = []
        for batch in try await find(VideoFilter(keyword: video.userName)).filter({ $0 != video.uid }).chunked(videoBatch) {
            out += videos(try await fetch(batch)).filter { $0.userUid == video.userUid }
            if out.count >= videoBatch { break }
        }
        return Array(out.prefix(videoBatch))
    }

    func report(_ video: Video, _ type: String, _ message: String, photosAreMine: Bool?) async throws {
        try await s.alert(video.userUid, type, message, photosAreMine: photosAreMine, videoUid: video.uid)
    }

    /// How far the user has watched, in seconds; the site keeps it with the video.
    func watched(_ uid: String, seconds: Double) async throws { try await s.post("api/videos/record_time", ["action": "user_video_record_time", "uid": uid, "time": seconds]) }

    func rate(_ video: Video, _ note: Int, _ comment: String) async throws {
        let r = try await s.post("actions.php", ["action": "user_videos_set_note", "uid": video.uid, "note": note, "comment": comment]).done()
        await socket.notify(video.userUid, .videoComment, r)
    }

    func reset() {
        state.withLock { $0 = State() }
        try? FileManager.default.removeItem(at: cache)
    }
}
