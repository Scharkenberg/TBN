package tbn.site

import java.io.File
import java.io.IOException
import kotlinx.coroutines.delay
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.jsoup.Jsoup
import tbn.core.Social
import tbn.core.Account
import tbn.core.distanceKm
import tbn.core.Field
import tbn.core.locationModes
import tbn.core.SessionExpired
import tbn.core.SiteError
import tbn.core.Switches

private const val SETTINGS_PAGE = "en/edit-profile/reglages"
private const val EDIT_PAGE = "en/edit-profile"
private const val COOKIES = "cookies.txt"
private const val UID = "uid"

private val bodyClass = Regex("<body[^>]*class=\"([^\"]*)\"")

private suspend fun readForm(html: String, selector: String): List<Field> = withContext(Dispatchers.Default) {
    Jsoup.parse(html).select("$selector input[name], $selector textarea[name], $selector select[name]")
        .filter { it.attr("type") !in setOf("submit", "checkbox", "radio") }
        .map { e ->
            Field(
                name = e.attr("name"),
                label = e.closest(".line")?.selectFirst("label")?.text() ?: e.attr("placeholder").ifEmpty { e.attr("name") },
                value = when (e.tagName()) {
                    "select" -> (e.selectFirst("option[selected]") ?: e.selectFirst("option")).need("Option").attr("value")
                    "textarea" -> e.wholeText()
                    else -> e.attr("value")
                },
                options = e.select("option").map { it.attr("value") to it.text() },
                multiline = e.tagName() == "textarea",
                editable = e.attr("type") != "hidden" && e.attr("name") != "city_search",
                secret = e.attr("type") == "password",
            )
        }
}

/** [keepSocials]: takes the linked accounts of each profile opened. */
class Site(private val dir: File, cacheDir: File, keepSocials: suspend (uid: String, List<Social>) -> Unit = { _, _ -> }) : Account {
    private val cookieFile = File(dir, COOKIES)
    private val uidFile = File(dir, UID)
    val session = Session(cookieFile, cacheDir)
    val socket = Socket(session)
    private val moments = Moments(File(dir, "moments.txt"))
    val members = SiteMembers(session, File(cacheDir, "members.html"))
    val chat = SiteChat(session, socket, members)
    val videos = SiteVideos(session, socket, File(cacheDir, "videos.json"), moments)
    val profiles = SiteProfiles(session, socket, moments, keepSocials)
    val map = SiteMap(session, cacheDir, members, profiles)
    val people = SitePeople(session, socket, moments)
    val albums = SiteAlbums(session)
    val push = SitePush(session)

    /** Lets the UI paint from cache first. */
    fun cachedUid(): Boolean {
        if (!uidFile.exists() || !cookieFile.exists()) return false
        session.uid.value = uidFile.readText()
        return session.uid.value.isNotEmpty()
    }

    override suspend fun resume(active: Boolean): Boolean = withContext(Dispatchers.IO) {
        try {
            session.refreshTokens()
            session.uid.value = session.status(first = active, active = active).str("user_uid")
        } catch (e: SessionExpired) {
            session.uid.value = ""
        } catch (e: SiteError) {
            // {"error":1} = not signed in.
            if (e.code != "1") throw e
            session.uid.value = ""
        } catch (e: IOException) {
            // Offline: last known uid.
            session.uid.value = if (uidFile.exists()) uidFile.readText() else throw e
        }
        if (session.uid.value.isEmpty()) uidFile.delete() else uidFile.writeText(session.uid.value)
        session.uid.value.isNotEmpty()
    }

    /** t is one-time, from the confirm_delete2 popin. */
    override suspend fun deleteAccount(reason: String) {
        val js = parsing { Jsoup.parse(session.get("version5/popins/confirm_delete2.php")).select("script").joinToString("\n") { it.data() } }
        fun value(key: String) = Regex("datas\\.$key\\s*=\\s*[\"']?([^\"';]+)").need(js, "Delete").trim()
        session.post("actions.php", "action" to "unsubscribe", "t" to value("t"), "raison" to reason, "precision" to "", "deleted" to value("deleted")).done()
    }

    /** What is kept in memory between writes; for when the app leaves the screen. */
    suspend fun save() = moments.save()

    override suspend fun logout() = withContext(Dispatchers.IO) {
        try {
            session.get("disconnect?disconnect=1")
        } catch (e: IOException) {
            // Best effort: the local session goes either way.
        }
        socket.reset()
        session.reset()
        members.reset()
        videos.reset()
        albums.reset()
        moments.reset()
        map.reset()
        people.shown.clear()
        profiles.seen.clear()
        forgetSeen()
        bodyClasses = null
        ageFlag = null
        uidFile.delete()
        Unit
    }

    override suspend fun login(email: String, password: String) {
        session.login(email, password)
        if (!resume()) throw SiteError("Sign-in failed")
    }

    /** Read fresh; the age flag on the same page is kept for [ageShown]. */
    override suspend fun profileForm(): List<Field> {
        val page = session.get(EDIT_PAGE, network = true)
        ageFlag = System.currentTimeMillis() to ageOf(page)
        return readForm(page, "#inscription_form")
    }

    @Volatile private var ageFlag: Pair<Long, Boolean>? = null

    private suspend fun ageOf(page: String) = withContext(Dispatchers.Default) {
        Jsoup.parse(page).selectFirst("#inscription_form .line.birthyear").need("Age").hasClass("show_age")
    }

    override suspend fun saveProfile(values: Map<String, String>) {
        val keys = listOf(
            "pseudo", "email", "city", "country", "postcode", "pumping", "mobility", "serologie", "presentation", "age",
            "twitter_name", "snapchat_name", "instagram_name",
        )
        val password = values.getValue("new_abango")
        // As the site's own save: phone always empty, the mobile fields only when the form has them.
        val mobile = values["mobile"]?.let { listOf("mobile" to it, "mobile_indicatif" to values["mobile_indicatif"].orEmpty()) } ?: listOf("mobile" to "")
        session.post(
            "api/users/update",
            listOf<Pair<String, Any>>("action" to "user_informations_update", "new_abango" to password, "new_abango_confirm" to password, "phone" to "") +
                mobile + keys.map { it to values.getValue(it) } + session.proof(),
        ).done()
    }

    /** Read fresh; without the browser push switch, which the site's save never sends. */
    override suspend fun settingsForm(): List<Field> {
        val page = session.get(SETTINGS_PAGE, network = true)
        bodyLock.withLock { bodyClasses = System.currentTimeMillis() to parseBodyClasses(page) }
        return readForm(page, "#reglages_form").filter { it.name != "pushNotifs" }
    }

    override suspend fun saveSettings(values: Map<String, String>) {
        val keys = listOf("notify", "show_premium", "can_relance", "daltonien", "lang_id", "chat_sound", "third_party_cookies")
        // can_mail 0: the site's own settings save always sends it so (the form has no such field).
        session.post("actions.php", listOf<Pair<String, Any>>("action" to "user_reglages_update", "can_mail" to 0) + keys.mapNotNull { k -> values[k]?.let { k to it } })
            .done()
    }

    override fun lastSwitches() = bodyClasses?.second.let { Switches(session.dispoNow, it?.contains("invisible"), it?.contains("user_is_premium") == true, ageFlag?.second) }

    override suspend fun availableNow(): Boolean = session.dispoNow ?: (session.status(first = false, active = false).str("dispo_now") == "1")

    /** Invisible and discreet are body classes on every page; cached 5 min. */
    @Volatile private var bodyClasses: Pair<Long, Set<String>>? = null
    private val bodyLock = Mutex()

    private fun parseBodyClasses(page: String) = bodyClass.need(page, "Settings").split(' ').toSet()

    private suspend fun currentBodyClasses(): Set<String> = bodyLock.withLock {
        bodyClasses?.let { (at, v) -> if (System.currentTimeMillis() - at < 300_000) return@withLock v }
        // Fresh, and only up to the <body> tag: the classes are all that is read.
        parseBodyClasses(session.get(SETTINGS_PAGE, network = true, until = "<body")).also { bodyClasses = System.currentTimeMillis() to it }
    }

    private suspend fun setBodyClass(name: String, on: Boolean) = bodyLock.withLock {
        bodyClasses = bodyClasses?.let { (at, v) -> at to if (on) v + name else v - name }
    }

    override suspend fun invisible(): Boolean = "invisible" in currentBodyClasses()

    override suspend fun setInvisible(on: Boolean) {
        session.post("actions.php", "action" to if (on) "set_invisible" else "set_visible").done()
        setBodyClass("invisible", on)
    }

    override suspend fun discreet(): Boolean = "discretMode" in currentBodyClasses()

    /** Returns once the site reads back the new state (it applies it a moment later), so pictures fetched next match. */
    override suspend fun setDiscreet(on: Boolean) {
        session.post("actions.php", "action" to "setDiscretMode", "dstatus" to if (on) 1 else 0).done()
        repeat(4) {
            delay(700)
            bodyLock.withLock { bodyClasses = null }
            if (("discretMode" in currentBodyClasses()) == on) return
        }
        setBodyClass("discretMode", on)
    }

    override suspend fun premium(): Boolean = "user_is_premium" in currentBodyClasses()

    override suspend fun ageShown(): Boolean = ageFlag?.takeIf { System.currentTimeMillis() - it.first < 300_000 }?.second ?: fresh()

    private suspend fun fresh() = ageOf(session.get(EDIT_PAGE, network = true)).also { ageFlag = System.currentTimeMillis() to it }

    /** The site only flips the setting: the state is read fresh first and the answer checked. */
    override suspend fun setAgeShown(show: Boolean) {
        if (fresh() == show) return
        val shown = session.post("actions.php", "action" to "switch_hideAge").done().str("show_age") == "1"
        ageFlag = System.currentTimeMillis() to shown
        if (shown != show) throw SiteError("Not accepted")
    }

    override suspend fun locationDisplay(): String = parsing {
        Jsoup.parse(session.get("version5/popins/mapSelfDisplaySetting.php")).selectFirst(".map_display_option.selected").need("Location setting")
            .classNames().firstOrNull { it in locationModes } ?: locationModes.first()
    }

    override suspend fun setLocationDisplay(mode: String) {
        session.post("api/map/update_self_display_mode", "mode" to mode).done()
    }

    /** Counts changes of the own position (device or fixed): lists and the map search again from the new place. */
    val moves = MutableStateFlow(0)

    private fun moved(at: Pair<Double, Double>) {
        map.forgetSelf()
        members.moved(at)
        moves.value++
    }

    /** Sent always (the site learns the fix is fresh); lists and the map search again only when it is 200 m or more from the last search's centre. */
    override suspend fun updateGeoloc(lat: Double, lng: Double, accuracy: Float): String {
        val from = map.knownCenter()
        return session.post("api/users/update_geoloc", "action" to "updateGeoloc", "lat" to lat, "lng" to lng, "accuracy" to accuracy, "set_use_geoloc" to 1)
            .done().str("displayCity").also { if (from == null || distanceKm(from.first, from.second, lat, lng) >= 0.2) moved(lat to lng) }
    }

    override suspend fun disableGeoloc() {
        session.post("actions.php", "action" to "disableGeoloc").done()
    }

    override suspend fun setFixedPosition(lat: Double, lng: Double): String =
        session.post("actions.php", "action" to "map_record_position", "latitude" to lat, "longitude" to lng).done().str("city").also { moved(lat to lng) }

    override suspend fun setAvailableNow(on: Boolean) {
        session.post("actions.php", "action" to "setDispoNow", "status" to if (on) 1 else 0).done()
        session.dispoNow = on
    }
}