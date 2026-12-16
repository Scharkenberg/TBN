package tbn.site

import java.util.Calendar
import java.util.TimeZone
import kotlinx.serialization.Serializable
import org.jsoup.Jsoup
import org.jsoup.nodes.Element
import org.jsoup.parser.Parser
import org.jsoup.select.Elements
import tbn.core.Comment
import tbn.core.Member
import tbn.core.Photo
import tbn.core.Presence
import tbn.core.STOLEN_PHOTOS
import tbn.core.SiteError

const val DAY_MS = 86_400_000L

private val paris = TimeZone.getTimeZone("Europe/Paris")

/** Server dates are Paris local time; 0 when missing. */
/** One Calendar per thread for [serverTime], which runs per message and per card. */
private val parisCalendar = ThreadLocal.withInitial { Calendar.getInstance(paris) }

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

private val minutesAgo = Regex(" minutes? ago")
private val hoursAgo = Regex(" hours? ago")
private val daysAgo = Regex(" days? ago")

private val agoMinutes = Regex("(\\d+) (minute|second)s? ago")

/** The moment [s] names, where it is in minutes or seconds ("online 23 minutes ago"); 0 for hours, days or nothing. */
private fun seenAt(s: String): Long = agoMinutes.find(s)?.let { m ->
    val n = m.groupValues[1].toLong()
    System.currentTimeMillis() - if (m.groupValues[2] == "minute") n * 60_000 else n * 1000
} ?: 0

private fun shortSeen(s: String) = s.removePrefix("online ").replace(minutesAgo, " min").replace(hoursAgo, " h").replace(daysAgo, " d")
    .replace("currently online", "Online")

fun parseMember(e: Element): Member {
    val name = e.selectFirst(".uc_name").need("Member")
    val seen = e.select(".last_connection_date").text()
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
        mobility = e.select(".uc_pref.mobility").text(),
        presentation = e.select(".uc_presentation .pTxt").text(),
        lastSeen = seen,
        lastSeenShort = shortSeen(seen),
        availableNow = e.hasClass("dispo_now"),
        isNew = e.hasClass("is_new"),
        distance = e.select(".uc_loc .distance").text(),
        seenAt = seenAt(seen),
    )
}

/** A star bar's width as 0 to 5 stars. */
fun stars(e: Element) = cssWidth.find(e.select(".stars .bar").attr("style"))?.groupValues?.get(1)?.toInt()?.div(20) ?: 0

fun parseComments(root: Element) = root.select(".comment_card").map {
    Comment(
        id = it.attr("data-id"),
        userUid = it.attr("data-user-uid"),
        name = it.select(".pseudo").label(),
        age = it.select(".age").text(),
        avatar = backgroundUrl(it.select(".cc_avatar").attr("style")),
        text = it.select(".cc_message2, .cc_message").text(),
        ago = it.select(".cc_date").text(),
        rating = stars(it),
        deletable = it.select(".delete_comment_card").isNotEmpty(),
    )
}

@Serializable
private class PhotoJson(val path: String, val uid: String, val type: String)

suspend fun memberPhotos(s: Session, uid: String): List<Photo> =
    s.post("api/medias/get_photos_list", "action" to "v5_get_photos_list", "user_uid" to uid).getValue("list").decode<List<PhotoJson>>()
        .map { Photo(it.uid, it.path, it.type == "video") }

/** The gallery popin's full-size ("large") signed URLs by photo uid; [query] as the site sends it, e.g. "uid=self&type=private". */
suspend fun largePhotos(s: Session, query: String): Map<String, String> =
    Jsoup.parse(s.get("version5/popins/user_galerie.php?$query")).select("[data-uid][data-filePath]")
        .associate { it.attr("data-uid") to it.attr("data-filePath") }

suspend fun videoSource(s: Session, uuid: String): String =
    Jsoup.parseBodyFragment(s.post("api/videos/get_html_player", "action" to "video_getHTMLplayer", "uuid" to uuid).str("html"))
        .selectFirst("video source").need("Video").attr("src")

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
