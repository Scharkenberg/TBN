package tbn.site

import kotlinx.coroutines.async
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.jsoup.Jsoup
import org.jsoup.nodes.Document
import tbn.core.Social
import tbn.core.ChatEvent
import tbn.core.Comment
import tbn.core.Event
import tbn.core.favoriteChanged
import tbn.core.Photo
import tbn.core.Profile
import tbn.core.Profiles
import tbn.core.SiteError

private val popinLat = Regex("this\\.lat\\s*=\\s*(-?[\\d.]+)")
private val number = Regex("\\d+")
private val pseudo = Regex("user_pseudo\\s*=\\s*\"([^\"]*)\"")
private val popinLng = Regex("this\\.lng\\s*=\\s*(-?[\\d.]+)")

private val tako = Regex("datas\\.tako\\s*=\\s*\"?(\\w+)")
private val toka = Regex("datas\\.toka\\s*=\\s*\"(\\w+)\"")

private val networks = mapOf(
    "uc_twitter_name" to Social.Network.X, "uc_instagram_name" to Social.Network.Instagram, "uc_snapchat_name" to Social.Network.Snapchat,
)

class SiteProfiles(
    private val s: Session, private val socket: Socket, private val moments: Moments, private val keepSocials: suspend (String, List<Social>) -> Unit,
) : Profiles {
    override val seen = object : LinkedHashMap<String, Profile>(32, 0.75f, true) {
        override fun removeEldestEntry(e: MutableMap.MutableEntry<String, Profile>) = size > 24
    }

    override suspend fun profile(uid: String): Profile = parsing {
        // The list has the profile picture only small and cut; the gallery starts with its original, under its own uid.
        val gallery = async { largePhotos(s, "uid=$uid") }
        val photos = async { memberPhotos(s, uid) }
        val page = s.get("version5/user_profil.php?overlay&uid=$uid&v=1")
        val card = Jsoup.parseBodyFragment(page).selectFirst(".u_card").need("Profile")
        val comments = moments.read { parseComments(card, it) }
        val socials = card.select(".uc_sns a[href^=https://]").mapNotNull { a -> networks[a.className()]?.let { Social(it, a.text(), a.attr("href")) } }
        keepSocials(uid, socials)
        // The heading carries the total ("12 testimonies"): more exist exactly when it exceeds those shown.
        val total = card.selectFirst(".uc_comments_title")?.ownText()?.let { number.find(it)?.value?.toIntOrNull() } ?: 0
        Profile(
            member = parseMember(card).copy(uid = uid),
            socials = socials,
            // The value without the site's label ("Serology: …").
            serology = card.select(".uc_pref.serologie").text().substringAfter(": "),
            photos = photos.await().let { list ->
                val original = gallery.await().entries.firstOrNull()?.takeIf { first -> list.none { it.uid == first.key } }?.value
                list.map { if (it.uid == "profile" && original != null) it.copy(url = original) else it }
            },
            comments = comments,
            moreComments = total > comments.size,
            self = card.hasClass("self"),
            commentCount = maxOf(total, comments.size),
            visitKeys = tako.find(page)?.let { a -> toka.find(page)?.let { b -> a.groupValues[1] to b.groupValues[1] } },
        )
    }

    /** Reading a profile reports nothing; this does. */
    override suspend fun visit(p: Profile) {
        val uid = p.member.uid
        val (a, b) = p.visitKeys ?: throw SiteError("Not available")
        val r = s.post("api/users/record_visit", "action" to "user_record_visit", "uid" to uid, "tako" to a, "toka" to b, "f" to "g").done()
        socket.notify(uid, Event.VISIT, r)
    }

    override suspend fun moreComments(uid: String, start: Int): Pair<List<Comment>, Boolean> {
        val r = s.post("actions.php", "action" to "ucard_loadMoreComments", "user_uid" to uid, "startIndex" to start)
        return moments.read { parseComments(Jsoup.parseBodyFragment(r.str("cards_html")).body(), it) } to (r.str("has_more") == "1")
    }

    override suspend fun toggleFavorite(uid: String): Boolean =
        // "status" only says the toggle went through; "is_favorite" is what the member now is, as the site's own script reads it.
        ((s.post("actions.php", "action" to "send_favorite", "to_uid" to uid).done().str("is_favorite").toIntOrNull() ?: 0) > 0).also { favoriteChanged.emit(uid to it) }

    override suspend fun canComment(uid: String): Boolean =
        s.post("api/users/get_comments_form", "action" to "ucard_loadCommentsForm", "user_uid" to uid).str("can_comment") == "1"

    override suspend fun comment(uid: String, text: String) {
        val r = s.post("actions.php", "action" to "addComment", "uid" to uid, "message" to text).done()
        // As the site's page does: the member hears of it at once.
        socket.notify(uid, Event.COMMENT, JsonObject(r.filterKeys { it.endsWith("_notify") }))
    }

    override suspend fun videoUrl(photo: Photo): String = videoSource(s, videoUuid(photo.url).ifEmpty { throw SiteError("Video not available") })

    /** The flash popin read for the texts, kept for the send that follows (its one-time values are still unused). */
    private val flashForms = HashMap<String, Pair<Long, Document>>()

    private suspend fun flashForm(uid: String, keep: Boolean): Document {
        val kept = synchronized(flashForms) { flashForms.remove(uid) }
        val form = kept?.takeIf { System.currentTimeMillis() - it.first < 60_000 }?.second ?: parsing { Jsoup.parse(s.get("version5/popins/confirm_flash.php?uid=$uid")) }
        if (keep) synchronized(flashForms) { flashForms[uid] = System.currentTimeMillis() to form }
        return form
    }

    override suspend fun flashTexts(uid: String) = flashForm(uid, keep = true).select("[data-value]").map { it.attr("data-value") to it.text().trim() }

    /** tako/toka are one-time values in the popin's script. */
    override suspend fun flash(uid: String, textId: String) {
        val js = flashForm(uid, keep = false).select("script").joinToString("\n") { it.data() }
        val me = pseudo.need(js, "Flash")
        val r = s.post("api/chat/send_flash", "action" to "send_flash", "text_id" to textId, "uid" to uid, "tako" to tako.need(js, "Flash"), "toka" to toka.need(js, "Flash"), "fp" to s.fingerprint())
            .done()
        socket.notify(uid, Event.FLASH, JsonObject(r + mapOf("user_pseudo" to JsonPrimitive(me), "user_uid" to JsonPrimitive(s.uid.value))))
    }

    override suspend fun block(uid: String) {
        s.post("actions.php", "action" to "send_block", "to_user_uid" to uid, "length" to 12).done()
        socket.notify(uid, Event.BLOCKED)
        // The same for the app itself: their chat goes from either side.
        socket.events.tryEmit(ChatEvent(Event.BLOCKED, uid))
    }

    override suspend fun report(uid: String, type: String, message: String, photosAreMine: Boolean?) = sendAlert(s, uid, type, message, photosAreMine, null)

    override suspend fun deleteComment(id: String, uid: String) {
        s.post("actions.php", "action" to "remove_comment", "id" to id, "card_user_uid" to uid).done()
    }

    /** No coordinates when hidden or premium-only. */
    override suspend fun location(uid: String): Pair<Double, Double>? {
        val js = s.get("version5/popins/user_position.php?uid=$uid")
        val lat = popinLat.find(js)?.groupValues?.get(1)?.toDoubleOrNull() ?: return null
        val lng = popinLng.find(js)?.groupValues?.get(1)?.toDoubleOrNull() ?: return null
        return lat to lng
    }

    override suspend fun shareLink(): String = s.post("actions.php", "action" to "get_share_link").str("link").ifEmpty { throw SiteError("Not available") }
}