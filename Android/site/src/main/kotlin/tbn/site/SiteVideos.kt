package tbn.site

import java.io.File
import kotlinx.coroutines.async
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException
import org.jsoup.Jsoup
import org.jsoup.nodes.Element
import tbn.core.Event
import tbn.core.key
import tbn.core.Moment
import tbn.core.Video
import tbn.core.VideoDetails
import tbn.core.VideoFilter
import tbn.core.Videos

const val VIDEO_BATCH = 30

class SiteVideos(private val s: Session, private val socket: Socket, private val cache: File, private val moments: Moments) : Videos {
    /** The last search, so its first page of cards can be kept for the next start. */
    @Volatile
    private var last: Pair<VideoFilter, String>? = null

    @Serializable
    private class Card(val uid: String, val html: String)

    override suspend fun search(filter: VideoFilter): List<String> = find(filter).also { last = filter to it.firstOrNull().orEmpty() }

    private suspend fun find(filter: VideoFilter): List<String> = parsing {
        s.post(
            "api/videos/search",
            "action" to "user_videos_search", "keyword" to filter.keyword, "order" to filter.order, "visited" to filter.visited,
            "minAge" to filter.minAge, "maxAge" to filter.maxAge,
        ).getValue("videos_list").decode<List<String>>()
    }

    /** The first page of the last search for [filter], as kept on disk; empty when another search was kept or none. */
    override suspend fun cached(filter: VideoFilter): List<Video> = withContext(Dispatchers.IO) {
        if (!cache.exists()) return@withContext emptyList()
        val (key, body) = cache.readText().split('\n', limit = 2).takeIf { it.size == 2 } ?: return@withContext emptyList()
        if (key != filter.key()) return@withContext emptyList()
        try {
            json.decodeFromString<List<Card>>(body).toVideos(cache.lastModified())
        } catch (e: SerializationException) {
            emptyList()
        }
    }

    /** Cards with empty markup are dropped, so a batch can come back shorter. */
    override suspend fun cards(uids: List<String>): List<Video> {
        val cards = fetch(uids)
        // The first page of a search is kept, so the grid shows at once on the next start and updates in place.
        last?.let { (filter, first) ->
            if (uids.firstOrNull() == first) withContext(Dispatchers.IO) { cache.writeText(filter.key() + "\n" + json.encodeToString(cards)) }
        }
        return cards.toVideos()
    }

    private suspend fun fetch(uids: List<String>): List<Card> = parsing {
        s.post("api/videos/get_cards", "action" to "user_videos_getCards", "uids" to uids, "week_uid" to "").getValue("cards").decode()
    }

    private suspend fun List<Card>.toVideos(now: Long = System.currentTimeMillis()): List<Video> = moments.read(now) { at ->
        filter { it.html.isNotEmpty() }
            .map { card ->
                val e = Jsoup.parseBodyFragment(card.html).selectFirst(".uv_card").need("Video")
                val thumb = backgroundUrl(e.select(".thumbsCtn").attr("style"))
                val (stats, posted) = stats(e, card.uid, at)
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
                    stats = stats,
                    posted = posted,
                )
            }
    }

    /** "3 grades • 115 views • 5 months ago": the counts, and when it was posted. */
    private fun stats(e: Element, uid: String, at: (String, String) -> Moment?): Pair<String, Moment?> {
        val line = e.select(".uv_details").text()
        val posted = at("video$uid", line.substringAfterLast('•')) ?: return line.replace('•', '·') to null
        return line.substringBeforeLast('•', "").trim().replace('•', '·') to posted
    }

    fun reset() {
        last = null
        cache.delete()
    }

    /** Video links by uuid for ten minutes: a preview and the play that follows ask once, not twice. */
    private val sources = object : LinkedHashMap<String, Pair<Long, String>>(32, 0.75f, true) {
        override fun removeEldestEntry(e: MutableMap.MutableEntry<String, Pair<Long, String>>) = size > 32
    }

    override suspend fun source(uuid: String): String {
        synchronized(sources) { sources[uuid] }?.let { (at, url) -> if (System.currentTimeMillis() - at < 600_000) return url }
        return videoSource(s, uuid).also { synchronized(sources) { sources[uuid] = System.currentTimeMillis() to it } }
    }

    /** The comments, and the own grade from the video's popin (its rating form starts at the grade given), fetched together. */
    override suspend fun details(uid: String): VideoDetails = parsing {
        val form = async { Jsoup.parse(s.get("version5/popins/user_video.php?overlay&uid=$uid&v=1")).selectFirst("#user_video_popin_form") }
        val r = s.post("api/videos/get_comments", "action" to "user_video_get_comments", "uid" to uid)
        val f = form.await()
        val (line, comments) = moments.read { at -> stats(Jsoup.parseBodyFragment(r.str("html_note")).body(), uid, at) to parseComments(Jsoup.parseBodyFragment(r.str("html_comments")).body(), at) }
        VideoDetails(
            stats = line.first,
            posted = line.second,
            commentsTitle = r.str("titleV5"),
            comments = comments,
            mine = f?.let(::stars) ?: 0,
            myComment = f?.select("textarea[name=comment]")?.text().orEmpty(),
        )
    }

    /** The site's search matches the uploader name; other hits are filtered out page by page. Not kept as the grid's last search. */
    override suspend fun byUploader(video: Video): List<Video> {
        val out = mutableListOf<Video>()
        for (batch in find(VideoFilter(keyword = video.userName)).filter { it != video.uid }.chunked(VIDEO_BATCH)) {
            out += fetch(batch).toVideos().filter { it.userUid == video.userUid }
            if (out.size >= VIDEO_BATCH) break
        }
        return out.take(VIDEO_BATCH)
    }

    override suspend fun report(video: Video, type: String, message: String, photosAreMine: Boolean?) =
        sendAlert(s, video.userUid, type, message, photosAreMine, video.uid)

    // The site's page never sends its other call, user_video_add_visit: the timer for it names a function that is not there.
    override suspend fun watched(uid: String, seconds: Double) {
        s.post("api/videos/record_time", "action" to "user_video_record_time", "uid" to uid, "time" to seconds)
    }

    override suspend fun rate(video: Video, note: Int, comment: String) {
        val r = s.post("actions.php", "action" to "user_videos_set_note", "uid" to video.uid, "note" to note, "comment" to comment).done()
        socket.notify(video.userUid, Event.VIDEO_COMMENT, r)
    }
}