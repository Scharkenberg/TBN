package tbn.site

import org.jsoup.Jsoup
import kotlinx.serialization.json.jsonPrimitive
import tbn.core.SessionExpired
import tbn.core.Account
import tbn.core.Field
import java.io.File

private fun readForm(html: String, selector: String): List<Field> =
    Jsoup.parse(html).select("$selector input[name], $selector textarea[name], $selector select[name]")
        .filter { it.attr("type") !in setOf("submit", "checkbox", "radio") }
        .map { e ->
            Field(
                name = e.attr("name"),
                label = e.closest(".line")?.selectFirst("label")?.text() ?: e.attr("placeholder").ifEmpty { e.attr("name") },
                value = when (e.tagName()) {
                    "select" -> e.selectFirst("option[selected]")?.attr("value") ?: e.selectFirst("option")!!.attr("value")
                    "textarea" -> e.wholeText()
                    else -> e.attr("value")
                },
                options = e.select("option").map { it.attr("value") to it.text() },
                multiline = e.tagName() == "textarea",
                editable = e.attr("type") != "hidden" && e.attr("name") != "city_search",
                secret = e.attr("type") == "password",
            )
        }

class Site(private val dir: File, private val cacheDir: File? = null) : Account {
    val session = Session(File(dir, "cookies.txt"), cacheDir)
    val socket = Socket(session)
    val members = SiteMembers(session, cacheDir?.let { File(it, "members.html") })
    val chat = SiteChat(session, socket)
    val map = SiteMap(session, cacheDir)
    val videos = SiteVideos(session, socket)
    val profiles = SiteProfiles(session, socket)
    val people = SitePeople(session)
    val albums = SiteAlbums(session)

    private val uidFile = File(dir, "uid")

    /** Stored uid from the last successful resume: lets the UI paint from cache before the network answers. */
    fun cachedUid(): Boolean {
        if (!uidFile.exists() || !File(dir, "cookies.txt").exists()) return false
        session.myUid = uidFile.readText()
        return session.myUid.isNotEmpty()
    }

    /** Offline with a stored session: start on cached data with the last known uid. */
    override suspend fun resume(active: Boolean): Boolean {
        try {
            session.refreshTokens()
            session.myUid = session.post("api/users/update_status", "action" to "u_up3", "date" to 0, "first" to active, "user_uid" to "", "get_al" to "", "inactif" to if (active) 0 else 1)
                .str("user_uid")
        } catch (e: SessionExpired) {
            session.myUid = ""
        } catch (e: tbn.core.SiteError) {
            // update_status answers {"error":1} without a signed-in session (fresh install, or a jar missing the login cookie).
            if (e.message != "1") throw e
            session.myUid = ""
        } catch (e: java.io.IOException) {
            session.myUid = if (uidFile.exists()) uidFile.readText() else throw e
        }
        if (session.myUid.isEmpty()) uidFile.delete() else uidFile.writeText(session.myUid)
        return session.myUid.isNotEmpty()
    }

    /** actions.php unsubscribe with the one-time t from the confirm_delete2 popin, as settings.js does. */
    override suspend fun deleteAccount(reason: String) {
        val js = Jsoup.parse(session.getAsync("version5/popins/confirm_delete2.php")).select("script").joinToString("\n") { it.data() }
        fun literal(key: String) = Regex("datas\\.$key\\s*=\\s*[\"']?([^\"';]*)").find(js)?.groupValues?.get(1)?.trim().orEmpty()
        session.post("actions.php", "action" to "unsubscribe", "t" to literal("t"), "raison" to reason, "precision" to "", "deleted" to literal("deleted").ifEmpty { "1" })
    }

    override suspend fun logout() {
        socket.stop()
        session.cookies.clear()
        session.myUid = ""
        uidFile.delete()
    }

    override suspend fun login(email: String, password: String) {
        session.login(email, password)
        check(resume())
    }

    override suspend fun profileForm() = readForm(session.getAsync("en/edit-profile"), "#inscription_form")

    override suspend fun saveProfile(values: Map<String, String>) {
        val keys = listOf(
            "pseudo", "email", "city", "country", "postcode", "pumping", "mobility", "serologie", "presentation", "age",
            "twitter_name", "snapchat_name", "instagram_name",
        )
        val r = session.post(
            "api/users/update",
            listOf<Pair<String, Any>>("action" to "user_informations_update", "new_abango" to values["new_abango"].orEmpty(), "new_abango_confirm" to values["new_abango"].orEmpty(), "phone" to "", "mobile" to "") +
                keys.map { it to values.getValue(it) } + session.proof(),
        )
        check(r.str("complete") == "1") { "save profile: $r" }
    }

    override suspend fun settingsForm() = readForm(session.getAsync("en/edit-profile/reglages"), "#reglages_form")

    override suspend fun saveSettings(values: Map<String, String>) {
        val keys = listOf("notify", "show_premium", "can_relance", "daltonien", "lang_id", "chat_sound", "third_party_cookies")
        val r = session.post("actions.php", listOf<Pair<String, Any>>("action" to "user_reglages_update", "can_mail" to 0) + keys.filter { it in values }.map { it to values.getValue(it) })
        check(r.str("complete") == "1") { "save settings: $r" }
    }

    override suspend fun availableNow(): Boolean = session.dispoNow ?: fetchAvailableNow()

    private suspend fun fetchAvailableNow(): Boolean =
        session.post("api/users/update_status", "action" to "u_up3", "date" to 0, "first" to true, "user_uid" to session.myUid, "get_al" to "", "inactif" to 0)
            .str("dispo_now") == "1"

    /**
     * The site marks invisible and discreet mode as body classes on every page (the own card's presence class depends on the
     * session and is not reliable); one page read serves both for five minutes.
     */
    private var bodySeen: Pair<Long, Set<String>>? = null

    private suspend fun bodyClasses(): Set<String> {
        bodySeen?.let { (at, v) -> if (System.currentTimeMillis() - at < 300_000) return v }
        val page = session.getAsync("en/edit-profile/reglages")
        val body = Regex("<body[^>]*class=\"([^\"]*)\"").find(page)!!.groupValues[1]
        return body.split(' ').toSet().also { bodySeen = System.currentTimeMillis() to it }
    }

    private fun remember(name: String, on: Boolean) {
        bodySeen = bodySeen?.let { (at, v) -> at to if (on) v + name else v - name }
    }

    override suspend fun invisible(): Boolean = "invisible" in bodyClasses()

    override suspend fun setInvisible(on: Boolean) {
        val r = session.post("actions.php", "action" to if (on) "set_invisible" else "set_visible")
        check(r.str("complete") == "1") { "visibility: $r" }
        remember("invisible", on)
    }

    override suspend fun discreet(): Boolean = "discretMode" in bodyClasses()

    /** setDiscretMode as the site's menu sends it; the site then serves censored photo variants. */
    override suspend fun setDiscreet(on: Boolean) {
        session.post("actions.php", "action" to "setDiscretMode", "dstatus" to if (on) 1 else 0)
        remember("discretMode", on)
    }

    override suspend fun toggleHideAge(): String {
        val r = session.post("actions.php", "action" to "switch_hideAge")
        check(r["complete"]?.jsonPrimitive?.content == "1") { r["error_message"]?.jsonPrimitive?.content ?: "Premium only" }
        return r.str("show_age_message")
    }

    override suspend fun locationDisplay(): String =
        Jsoup.parse(session.getAsync("version5/popins/mapSelfDisplaySetting.php")).select(".map_display_option.selected").first()!!
            .classNames().first { it in setOf("real", "approximative", "ghost") }

    override suspend fun setLocationDisplay(mode: String) {
        val r = session.post("api/map/update_self_display_mode", "mode" to mode)
        check(r.str("complete") == "1") { "display mode: $r" }
    }

    override suspend fun updateGeoloc(lat: Double, lng: Double, accuracy: Float): String {
        val r = session.post("api/users/update_geoloc", "action" to "updateGeoloc", "lat" to lat, "lng" to lng, "accuracy" to accuracy, "set_use_geoloc" to 1)
        check(r.str("complete") == "1") { "geoloc: $r" }
        return r.str("displayCity")
    }

    override suspend fun disableGeoloc() {
        session.post("actions.php", "action" to "disableGeoloc")
    }

    override suspend fun setFixedPosition(lat: Double, lng: Double): String {
        val r = session.post("actions.php", "action" to "map_record_position", "latitude" to lat, "longitude" to lng)
        check(r.str("complete") == "1") { "position: $r" }
        return r.str("city")
    }

    override suspend fun setAvailableNow(on: Boolean) {
        val r = session.post("actions.php", "action" to "setDispoNow", "status" to if (on) 1 else 0)
        check(r.str("complete") == "1") { "dispo: $r" }
        session.dispoNow = on
    }
}
