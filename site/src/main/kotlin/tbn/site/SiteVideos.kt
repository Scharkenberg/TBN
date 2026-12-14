package tbn.site

import kotlinx.serialization.Serializable
import org.jsoup.Jsoup
import tbn.core.Video
import tbn.core.Videos

class SiteVideos(private val s: Session) : Videos {
    @Serializable
    private class Card(val uid: String, val html: String)

    override suspend fun search(): List<String> = s.decode(
        s.post(
            "api/videos/search",
            "action" to "user_videos_search", "keyword" to "", "order" to "dates", "visited" to "all", "minAge" to 18, "maxAge" to 99,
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
                    title = e.select(".uv_title").text(),
                    duration = e.select(".duration").text(),
                    thumb = thumb,
                    userName = e.select(".uc_user .pseudo").text(),
                    userAge = e.select(".uc_user .age").text(),
                    online = e.select(".uc_user").hasClass("online"),
                )
            }

    override suspend fun source(uuid: String): String =
        Jsoup.parseBodyFragment(s.post("api/videos/get_html_player", "action" to "video_getHTMLplayer", "uuid" to uuid).str("html"))
            .selectFirst("video source")!!.attr("src")
}
