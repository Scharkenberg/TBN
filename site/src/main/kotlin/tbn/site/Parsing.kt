package tbn.site

import java.util.Calendar
import java.util.TimeZone
import java.util.concurrent.ConcurrentHashMap
import kotlinx.serialization.Serializable
import org.jsoup.Jsoup
import org.jsoup.nodes.Element
import org.jsoup.parser.Parser
import org.jsoup.select.Elements
import tbn.core.Comment
import tbn.core.Member
import tbn.core.Moment
import tbn.core.Photo
import tbn.core.Presence
import tbn.core.rankOf
import tbn.core.STOLEN_PHOTOS
import tbn.core.SiteError

const val DAY_MS = 86_400_000L

private val paris = TimeZone.getTimeZone("Europe/Paris")

/** One Calendar per thread for [serverTime], which runs per message and per card. */
internal val parisCalendar = ThreadLocal.withInitial { Calendar.getInstance(paris) }

/** Server dates are Paris local time; 0 when missing. */
fun serverTime(s: String): Long {
    if (s.length < 19) return 0
    return parisCalendar.get()!!.run {
        clear()
        set(
            s.substring(0, 4).toInt(), s.substring(5, 7).toInt() - 1, s.substring(8, 10).toInt(),
            s.substring(11, 13).toInt(), s.substring(14, 16).toInt(), s.substring(17, 19).toInt(),
        )
        timeInMillis
    }
}

/** Card markup carries some text entity-encoded twice. */
fun Elements.label(): String = Parser.unescapeEntities(text(), false)

private val cssUrl = Regex("url\\([\"']?([^\"')]+)")
private val cssWidth = Regex("width:\\s*(\\d+)")

fun backgroundUrl(style: String) = cssUrl.find(style)?.groupValues?.get(1).orEmpty()

/** The uuid a video thumbnail URL carries (`…/video-thumb/<uuid>_…`); what [videoSource] takes. */
fun videoUuid(thumb: String) = thumb.substringAfter("video-thumb/", "").substringBefore('_')

fun Element.presence() = when {
    hasClass("online") -> Presence.Online
    hasClass("last24h") -> Presence.Recent
    else -> Presence.Offline
}

/** What this session's looks at each member left open of when they were last online. */
private val seenBefore = ConcurrentHashMap<String, Moment>()

internal fun forgetSeen() = seenBefore.clear()

/**
 * Last online, narrowed by earlier looks while they fit what the site says now: a time once read in minutes stays when the
 * site moves on to hours, and whoever was seen online left no earlier than that.
 */
private fun lastSeen(e: Element, now: Long): Moment? {
    val uid = e.attr("data-user-uid")
    if (e.presence() == Presence.Online) {
        seenBefore[uid] = Moment(now, now + DAY_MS)
        return null
    }
    val m = moment(e.select(".last_connection_date").text(), now) ?: return null
    // A profile page's own card may carry no uid.
    if (uid.isEmpty()) return m
    return (seenBefore[uid]?.and(m) ?: m).also { seenBefore[uid] = it }
}

/** [now]: when the markup came from the site; a page kept on disk says "ago" from then. */
fun parseMember(e: Element, now: Long = System.currentTimeMillis()): Member {
    val name = e.selectFirst(".uc_name").need("Member")
    return Member(
        uid = e.attr("data-user-uid"),
        name = name.select(".pseudo").label(),
        age = name.select(".age").text(),
        city = e.select(".uc_loc .uc_city").text(),
        avatar = e.select(".uc_avatar img").attr("src").ifEmpty { backgroundUrl(e.select(".ac_avatar").attr("style")) },
        presence = e.presence(),
        premium = e.hasClass("is_premium") || e.hasClass("true_premium"),
        certified = e.hasClass("is_certified"),
        favorite = e.hasClass("is_favorite"),
        pumping = e.select(".uc_pref.pumping").text(),
        // The site writes one of them lower case ("hosts", "visits"), the pair capitalised: one way everywhere.
        mobility = e.select(".uc_pref.mobility").text().replaceFirstChar { it.uppercase() },
        presentation = e.select(".uc_presentation .pTxt").text(),
        availableNow = e.hasClass("dispo_now"),
        isNew = e.hasClass("is_new"),
        rank = rankOf(e.hasClass("is_moderator"), e.hasClass("is_boosted")),
        seen = lastSeen(e, now),
    )
}

/** A star bar's width as 0 to 5 stars. */
fun stars(e: Element) = cssWidth.find(e.select(".stars .bar").attr("style"))?.groupValues?.get(1)?.toInt()?.div(20) ?: 0

/** [at]: from [Moments.read]. */
fun parseComments(root: Element, at: (String, String) -> Moment?) = root.select(".comment_card").map {
    Comment(
        id = it.attr("data-id"),
        userUid = it.attr("data-user-uid"),
        name = it.select(".pseudo").label(),
        age = it.select(".age").text(),
        avatar = backgroundUrl(it.select(".cc_avatar").attr("style")),
        text = it.select(".cc_message2, .cc_message").text(),
        at = at(it.attr("data-type") + it.attr("data-id"), it.select(".cc_date").text()),
        rating = stars(it),
        deletable = it.select(".delete_comment_card").isNotEmpty(),
    )
}

@Serializable
private class PhotoJson(val path: String, val uid: String, val type: String)

suspend fun memberPhotos(s: Session, uid: String): List<Photo> = parsing {
    s.post("api/medias/get_photos_list", "action" to "v5_get_photos_list", "user_uid" to uid).getValue("list").decode<List<PhotoJson>>()
        .map { Photo(it.uid, it.path, it.type == "video") }
}

/** The gallery popin's full-size ("large") signed URLs by photo uid; [query] as the site sends it, e.g. "uid=self&type=private". */
suspend fun largePhotos(s: Session, query: String): Map<String, String> = parsing {
    Jsoup.parse(s.get("version5/popins/user_galerie.php?$query")).select("[data-uid][data-filePath]")
        .associate { it.attr("data-uid") to it.attr("data-filePath") }
}

suspend fun videoSource(s: Session, uuid: String): String = parsing {
    Jsoup.parseBodyFragment(s.post("api/videos/get_html_player", "action" to "video_getHTMLplayer", "uuid" to uuid).str("html"))
        .selectFirst("video source").need("Video").attr("src")
}

/** `more` is an object on the site: more[usurpation_owner], more[video_uid]. */
suspend fun sendAlert(s: Session, uid: String, type: String, message: String, photosAreMine: Boolean?, videoUid: String?) {
    val more = listOfNotNull(
        if (type == STOLEN_PHOTOS) "more[usurpation_owner]" to if (photosAreMine == false) "other" else "self" else null,
        videoUid?.let { "more[video_uid]" to it },
    )
    s.post("actions.php", listOf<Pair<String, Any>>("action" to "send_alert", "uid" to uid, "type" to type, "message" to message) + more).done()
}

/** Favorites ("favoris") and blocklist ("blacklist"); filter: "to" = mine, "from" = of me. */
suspend fun Session.listIds(type: String, filter: String, keyword: String): List<String> =
    post("actions.php", "action" to "v5_favoritesDisplay_getList", "type" to type, "filter" to filter, "keyword" to keyword)
        .str("resultList").split(',').filter { it.isNotEmpty() }

fun Regex.need(text: String, what: String) = find(text)?.groupValues?.get(1) ?: throw SiteError("$what not available")
