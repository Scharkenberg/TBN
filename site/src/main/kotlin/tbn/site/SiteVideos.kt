package tbn.site

import kotlinx.serialization.Serializable
import org.jsoup.Jsoup
import tbn.core.Video
import tbn.core.VideoDetails
import tbn.core.VideoFilter
import tbn.core.Videos

suspend fun videoSource(s: Session, uuid: String): String =
    Jsoup.parseBodyFragment(s.post("api/videos/get_html_player", "action" to "video_getHTMLplayer", "uuid" to uuid).str("html"))
        .selectFirst("video source")!!.attr("src")

class SiteVideos(private val s: Session, private val socket: Socket) : Videos {
    @Serializable
    private class Card(val uid: String, val html: String)

    override suspend fun search(filter: VideoFilter): List<String> = s.decode(
        s.post(
            "api/videos/search",
            "action" to "user_videos_search", "keyword" to filter.keyword, "order" to filter.order, "visited" to filter.visited,
            "minAge" to filter.minAge, "maxAge" to filter.maxAge,
        ).getValue("videos_list")
    )

    override suspend fun cards(uids: List<String>): List<Video> =
        s.decode<List<Card>>(s.post("api/videos/get_cards", "action" to "user_videos_getCards", "uids" to uids, "week_uid" to "").getValue("cards"))
            .filter { it.html.isNotEmpty() }
            .map { card ->
                val e = Jsoup.parseBodyFragment(card.html).selectFirst(".uv_card")!!
                val thumb = backgroundUrl(e.select(".thumbsCtn").attr("style"))
                Video(
                    uid = card.uid,
                    uuid = thumb.substringAfter("video-thumb/").substringBefore('_'),
                    userUid = e.attr("data-user-uid"),
                    title = e.select(".uv_title").text(),
                    duration = e.select(".duration").text(),
                    thumb = thumb,
                    userName = e.select(".uc_user .pseudo").text(),
                    userAge = e.select(".uc_user .age").text(),
                    online = e.select(".uc_user").hasClass("online"),
                )
            }

    override suspend fun source(uuid: String): String = videoSource(s, uuid)

    override suspend fun details(uid: String): VideoDetails {
        val r = s.post("api/videos/get_comments", "action" to "user_video_get_comments", "uid" to uid)
        return VideoDetails(
            summary = Jsoup.parseBodyFragment(r.str("html_note")).text(),
            commentsTitle = r.str("titleV5"),
            comments = parseComments(Jsoup.parseBodyFragment(r.str("html_comments")).body()),
        )
    }

    override suspend fun byUploader(video: Video): List<Video> {
        val uids = search(VideoFilter(keyword = video.userName)).filter { it != video.uid }.take(30)
        return if (uids.isEmpty()) emptyList() else cards(uids).filter { it.userUid == video.userUid }
    }

    override suspend fun report(video: Video, type: String, message: String, photosAreMine: Boolean?) =
        sendAlert(s, video.userUid, type, message, photosAreMine, video.uid)

    override suspend fun rate(video: Video, note: Int, comment: String) {
        val r = s.post("actions.php", "action" to "user_videos_set_note", "uid" to video.uid, "note" to note, "comment" to comment)
        check(r.str("complete") == "1") { "rate: $r" }
        socket.notify(video.userUid, "video_comment_sent", r)
    }
}
