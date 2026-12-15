package tbn.site

import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.serialization.Serializable
import org.jsoup.Jsoup
import tbn.core.Event
import tbn.core.Video
import tbn.core.VideoDetails
import tbn.core.VideoFilter
import tbn.core.Videos

const val VIDEO_BATCH = 30

class SiteVideos(private val s: Session, private val socket: Socket) : Videos {
    @Serializable
    private class Card(val uid: String, val html: String)

    override suspend fun search(filter: VideoFilter): List<String> =
        s.post(
            "api/videos/search",
            "action" to "user_videos_search", "keyword" to filter.keyword, "order" to filter.order, "visited" to filter.visited,
            "minAge" to filter.minAge, "maxAge" to filter.maxAge,
        ).getValue("videos_list").decode()

    /** Cards with empty markup are dropped, so a batch can come back shorter. */
    override suspend fun cards(uids: List<String>): List<Video> =
        s.post("api/videos/get_cards", "action" to "user_videos_getCards", "uids" to uids, "week_uid" to "").getValue("cards").decode<List<Card>>()
            .filter { it.html.isNotEmpty() }
            .map { card ->
                val e = Jsoup.parseBodyFragment(card.html).selectFirst(".uv_card").need("Video")
                val thumb = backgroundUrl(e.select(".thumbsCtn").attr("style"))
                Video(
                    uid = card.uid,
                    uuid = videoUuid(thumb),
                    userUid = e.attr("data-user-uid"),
                    title = e.select(".uv_title").text(),
                    duration = e.select(".duration").text(),
                    thumb = thumb,
                    userName = e.select(".uc_user .pseudo").label(),
                    userAge = e.select(".uc_user .age").text(),
                    rating = stars(e),
                    stats = e.select(".uv_details").text(),
                )
            }

    override suspend fun source(uuid: String): String = videoSource(s, uuid)

    /** The comments, and the own grade from the video's popin (its rating form starts at the grade given), fetched together. */
    override suspend fun details(uid: String): VideoDetails = coroutineScope {
        val form = async { Jsoup.parse(s.get("version5/popins/user_video.php?overlay&uid=$uid&v=1")).selectFirst("#user_video_popin_form") }
        val r = s.post("api/videos/get_comments", "action" to "user_video_get_comments", "uid" to uid)
        val f = form.await()
        VideoDetails(
            summary = Jsoup.parseBodyFragment(r.str("html_note")).text(),
            commentsTitle = r.str("titleV5"),
            comments = parseComments(Jsoup.parseBodyFragment(r.str("html_comments")).body()),
            mine = f?.let(::stars) ?: 0,
            myComment = f?.select("textarea[name=comment]")?.text().orEmpty(),
        )
    }

    /** The site's search matches the uploader name; other hits are filtered out page by page. */
    override suspend fun byUploader(video: Video): List<Video> {
        val out = mutableListOf<Video>()
        for (batch in search(VideoFilter(keyword = video.userName)).filter { it != video.uid }.chunked(VIDEO_BATCH)) {
            out += cards(batch).filter { it.userUid == video.userUid }
            if (out.size >= VIDEO_BATCH) break
        }
        return out.take(VIDEO_BATCH)
    }

    override suspend fun report(video: Video, type: String, message: String, photosAreMine: Boolean?) =
        sendAlert(s, video.userUid, type, message, photosAreMine, video.uid)

    override suspend fun rate(video: Video, note: Int, comment: String) {
        val r = s.post("actions.php", "action" to "user_videos_set_note", "uid" to video.uid, "note" to note, "comment" to comment).done()
        socket.notify(video.userUid, Event.VIDEO_COMMENT, r)
    }
}