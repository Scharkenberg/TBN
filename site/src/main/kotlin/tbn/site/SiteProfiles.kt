package tbn.site

import kotlinx.serialization.Serializable
import org.jsoup.Jsoup
import org.jsoup.nodes.Element
import tbn.core.Comment
import tbn.core.Photo
import tbn.core.Profile
import tbn.core.Profiles

@Serializable
private class P(val path: String, val uid: String, val type: String)

/** send_alert as the confirm_alert popin sends it: `more` is an object (usurpation_owner, video_uid). */
suspend fun sendAlert(s: Session, uid: String, type: String, message: String, photosAreMine: Boolean?, videoUid: String?) {
    val more = listOfNotNull(
        if (type == "usurpation") "more[usurpation_owner]" to if (photosAreMine == false) "other" else "self" else null,
        videoUid?.let { "more[video_uid]" to it },
    )
    val r = s.post("actions.php", listOf<Pair<String, Any>>("action" to "send_alert", "uid" to uid, "type" to type, "message" to message) + more)
    check(r["complete"]?.let { (it as? kotlinx.serialization.json.JsonPrimitive)?.content } == "1") { "report: $r" }
}

suspend fun memberPhotos(s: Session, uid: String): List<Photo> =
    s.decode<List<P>>(s.post("api/medias/get_photos_list", "action" to "v5_get_photos_list", "user_uid" to uid).getValue("list"))
        .map { Photo(it.uid, it.path, it.type == "video") }

fun parseComments(root: Element) = root.select(".comment_card").map {
    Comment(
        id = it.attr("data-id"),
        userUid = it.attr("data-user-uid"),
        name = it.select(".pseudo").text(),
        age = it.select(".age").text(),
        avatar = backgroundUrl(it.select(".cc_avatar").attr("style")),
        text = it.select(".cc_message2, .cc_message").text(),
        ago = it.select(".cc_date").text(),
        rating = Regex("width:(\\d+)").find(it.select(".stars .bar").attr("style"))?.groupValues?.get(1)?.toInt()?.div(20) ?: 0,
        deletable = it.select(".delete_comment_card").isNotEmpty(),
    )
}

class SiteProfiles(private val s: Session, private val socket: Socket) : Profiles {
    override suspend fun profile(uid: String): Profile {
        val html = s.getAsync("version5/user_profil.php?overlay&uid=$uid&v=1")
        val card = Jsoup.parseBodyFragment(html).selectFirst(".u_card")!!
        return Profile(
            member = parseMember(card).copy(uid = uid),
            serology = card.select(".uc_pref.serologie").text(),
            socials = card.select(".uc_sns a").map { it.attr("href") },
            photos = memberPhotos(s, uid),
            comments = parseComments(card),
            moreComments = card.hasClass("hasComments") && !card.hasClass("noMore"),
            self = card.hasClass("self"),
        )
    }

    override suspend fun moreComments(uid: String, start: Int): Pair<List<Comment>, Boolean> {
        val r = s.post("actions.php", "action" to "ucard_loadMoreComments", "user_uid" to uid, "startIndex" to start)
        return parseComments(Jsoup.parseBodyFragment(r.str("cards_html")).body()) to (r.str("has_more") == "1")
    }

    override suspend fun toggleFavorite(uid: String): Boolean =
        s.post("actions.php", "action" to "send_favorite", "to_uid" to uid).str("status") == "1"

    override suspend fun canComment(uid: String): Boolean =
        s.post("api/users/get_comments_form", "action" to "ucard_loadCommentsForm", "user_uid" to uid).str("can_comment") == "1"

    override suspend fun comment(uid: String, text: String) {
        val r = s.post("actions.php", "action" to "addComment", "uid" to uid, "message" to text)
        check(r.str("complete") == "1") { "comment: ${r["error_messages"]}" }
    }

    override suspend fun videoUrl(photo: Photo): String =
        videoSource(s, Regex("video-thumb/([A-Za-z0-9-]+)_").find(photo.url)?.groupValues?.get(1) ?: photo.uid)

    override suspend fun largePhotos(uid: String): Map<String, String> =
        Jsoup.parse(s.getAsync("version5/popins/user_galerie.php?uid=$uid")).select("[data-uid][data-filePath]")
            .associate { it.attr("data-uid") to it.attr("data-filePath") }

    private suspend fun flashForm(uid: String) = Jsoup.parse(s.getAsync("version5/popins/confirm_flash.php?uid=$uid"))

    override suspend fun flashTexts(uid: String) = flashForm(uid).select("[data-value]").map { it.attr("data-value") to it.text().trim() }

    /**
     * tako/toka are one-time values written into the flash popin's script, so the popin is fetched right before sending.
     * As the popin does: complete == 1 is success, then the recipient is told over the socket (flash_sent).
     */
    override suspend fun flash(uid: String, textId: String) {
        val js = flashForm(uid).select("script").joinToString("\n") { it.data() }
        val tako = Regex("datas\\.tako\\s*=\\s*\"?(\\w+)").find(js)!!.groupValues[1]
        val toka = Regex("datas\\.toka\\s*=\\s*\"(\\w+)\"").find(js)!!.groupValues[1]
        val me = Regex("user_pseudo\\s*=\\s*\"([^\"]*)\"").find(js)?.groupValues?.get(1).orEmpty()
        val r = s.post("api/chat/send_flash", "action" to "send_flash", "text_id" to textId, "uid" to uid, "tako" to tako, "toka" to toka, "fp" to s.fingerprint())
        check(r["complete"]?.let { (it as? kotlinx.serialization.json.JsonPrimitive)?.content } == "1") { "flash: $r" }
        socket.notify(uid, "flash_sent", kotlinx.serialization.json.JsonObject(r + mapOf("user_pseudo" to kotlinx.serialization.json.JsonPrimitive(me), "user_uid" to kotlinx.serialization.json.JsonPrimitive(s.myUid))))
    }

    override suspend fun block(uid: String) {
        s.post("actions.php", "action" to "send_block", "to_user_uid" to uid, "length" to 12)
    }

    override suspend fun report(uid: String, type: String, message: String, photosAreMine: Boolean?) = sendAlert(s, uid, type, message, photosAreMine, null)

    /** confirm_remove_comment: id of the testimonial, card_user_uid = the profile it is on. */
    override suspend fun deleteComment(id: String, uid: String) {
        val r = s.post("actions.php", "action" to "remove_comment", "id" to id, "card_user_uid" to uid)
        check(r.str("complete") == "1") { "delete testimonial: $r" }
    }

    /** The user_position popin writes the position into its script; a hidden or premium-only position has no coordinates. */
    override suspend fun position(uid: String): Pair<Double, Double>? {
        val js = s.getAsync("version5/popins/user_position.php?uid=$uid")
        val lat = Regex("this\\.lat\\s*=\\s*(-?[\\d.]+)").find(js)?.groupValues?.get(1)?.toDouble() ?: return null
        val lng = Regex("this\\.lng\\s*=\\s*(-?[\\d.]+)").find(js)?.groupValues?.get(1)?.toDouble() ?: return null
        return lat to lng
    }

    override suspend fun shareLink(): String = s.post("actions.php", "action" to "get_share_link").str("link")
}
