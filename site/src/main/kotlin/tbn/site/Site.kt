package tbn.site

import org.jsoup.Jsoup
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
                editable = e.attr("type") != "hidden" && e.attr("name") !in setOf("email", "new_abango", "city_search"),
            )
        }

class Site(dir: File) : Account {
    val session = Session(File(dir, "cookies.txt"))
    val socket = Socket(session)
    val members = SiteMembers(session)
    val chat = SiteChat(session, socket)
    val map = SiteMap(session)
    val videos = SiteVideos(session, socket)
    val profiles = SiteProfiles(session)
    val people = SitePeople(session)
    val albums = SiteAlbums(session)

    override suspend fun resume(): Boolean {
        session.refreshTokens()
        session.myUid = session.post("api/users/update_status", "action" to "u_up3", "date" to 0, "first" to true, "user_uid" to "", "get_al" to "", "inactif" to 0)
            .str("user_uid")
        return session.myUid.isNotEmpty()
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
            listOf<Pair<String, Any>>("action" to "user_informations_update", "new_abango" to "", "new_abango_confirm" to "", "phone" to "", "mobile" to "") +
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

    override suspend fun availableNow(): Boolean =
        session.post("api/users/update_status", "action" to "u_up3", "date" to 0, "first" to true, "user_uid" to session.myUid, "get_al" to "", "inactif" to 0)
            .str("dispo_now") == "1"

    override suspend fun setAvailableNow(on: Boolean) {
        val r = session.post("actions.php", "action" to "setDispoNow", "status" to if (on) 1 else 0)
        check(r.str("complete") == "1") { "dispo: $r" }
    }
}
