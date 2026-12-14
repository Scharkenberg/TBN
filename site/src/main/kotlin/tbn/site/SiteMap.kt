package tbn.site

import kotlinx.serialization.Serializable
import org.jsoup.Jsoup
import tbn.core.MapUser
import tbn.core.Member
import tbn.core.MemberMap

class SiteMap(private val s: Session, private val cacheDir: java.io.File? = null) : MemberMap {
    override suspend fun style(dark: Boolean): String = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
        val file = cacheDir?.let { java.io.File(it, if (dark) "map_dark.json" else "map_light.json") }
        if (file != null && file.exists() && System.currentTimeMillis() - file.lastModified() < 86_400_000) return@withContext file.readText()
        runCatching { s.get(styleUrl(dark).removePrefix("https://www.theblowers.com/")).also { file?.writeText(it) } }
            .getOrElse { e -> if (file != null && file.exists()) file.readText() else throw e } // offline: an old style beats none
    }

    @Serializable
    private class User(val uid: String, val icon: String, val lat: Double, val lng: Double, val avatar: String = "")

    override fun styleUrl(dark: Boolean) =
        "https://www.theblowers.com/version5/_css/map_style.php?s=${if (dark) "map_dark3" else "map_light3"}&v=2"

    override suspend fun center(): Pair<Double, Double> {
        val r = s.post("api/search/users", "action" to "user_search4", "minAge" to 18, "maxAge" to 99, "mobility" to "both", "online" to 0, "count" to 1)
        return r.str("lat").toDouble() to r.str("lng").toDouble()
    }

    override suspend fun users(south: Double, west: Double, north: Double, east: Double): List<MapUser> =
        s.decode<List<User>>(
            s.post(
                "api/map/bound_users",
                "action" to "map_bound_users2", "south_lat" to south, "south_lng" to west, "north_lat" to north, "north_lng" to east,
                "online" to 0, "minAge" to 18, "maxAge" to 99, "pumping" to "", "mobility" to "both",
            ).getValue("users_list")
        ).map { MapUser(it.uid, it.icon, it.lat, it.lng, it.avatar) }

    override suspend fun info(uid: String): Member =
        parseMember(Jsoup.parseBodyFragment(s.post("api/map/user_infos", "action" to "map_user_infos", "uid" to uid).str("card")).selectFirst(".map_card")!!)
}
