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
    )
}

class SiteProfiles(private val s: Session) : Profiles {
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

    /** tako/toka are one-time values written into the flash popin's script, so the popin is fetched right before sending. */
    override suspend fun flash(uid: String, textId: String) {
        val js = flashForm(uid).select("script").joinToString("\n") { it.data() }
        val tako = Regex("datas\\.tako\\s*=\\s*\"?(\\w+)").find(js)!!.groupValues[1]
        val toka = Regex("datas\\.toka\\s*=\\s*\"(\\w+)\"").find(js)!!.groupValues[1]
        s.post("api/chat/send_flash", "action" to "send_flash", "text_id" to textId, "uid" to uid, "tako" to tako, "toka" to toka, "fp" to s.fingerprint())
    }

    override suspend fun block(uid: String) {
        s.post("actions.php", "action" to "send_block", "to_user_uid" to uid, "length" to 12)
    }

    override suspend fun report(uid: String, type: String, message: String, photosAreMine: Boolean?) {
        s.post(
            "actions.php", "action" to "send_alert", "uid" to uid, "type" to type, "message" to message,
            "more" to when (photosAreMine) { true -> "self"; false -> "other"; null -> "" }, "url" to "",
        )
    }
}
