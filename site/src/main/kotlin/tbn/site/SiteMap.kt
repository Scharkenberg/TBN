package tbn.site

import java.io.File
import java.io.IOException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import org.jsoup.Jsoup
import tbn.core.MapUser
import tbn.core.Member
import tbn.core.MemberMap

class SiteMap(private val s: Session, private val cacheDir: File, private val members: SiteMembers) : MemberMap {
    override suspend fun style(dark: Boolean): String {
        val file = File(cacheDir, if (dark) "map_dark.json" else "map_light.json")
        val fresh = withContext(Dispatchers.IO) { file.exists() && System.currentTimeMillis() - file.lastModified() < DAY_MS }
        if (fresh) return withContext(Dispatchers.IO) { file.readText() }
        return try {
            s.get("version5/_css/map_style.php?s=${if (dark) "map_dark3" else "map_light3"}&v=2").also { withContext(Dispatchers.IO) { file.writeText(it) } }
        } catch (e: IOException) {
            // Offline: an old style beats none.
            withContext(Dispatchers.IO) { if (file.exists()) file.readText() else throw e }
        }
    }

    @Serializable
    private class User(val uid: String, val icon: String, val lat: Double, val lng: Double, val avatar: String = "")

    override suspend fun center() = members.center()

    override suspend fun users(south: Double, west: Double, north: Double, east: Double): List<MapUser> =
        s.post(
            "api/map/bound_users",
            "action" to "map_bound_users2", "south_lat" to south, "south_lng" to west, "north_lat" to north, "north_lng" to east,
            "online" to 0, "minAge" to 18, "maxAge" to 99, "pumping" to "", "mobility" to "both",
        ).getValue("users_list").decode<List<User>>().map { MapUser(it.uid, it.icon, it.lat, it.lng, it.avatar) }

    override suspend fun info(uid: String): Member =
        parseMember(Jsoup.parseBodyFragment(s.post("api/map/user_infos", "action" to "map_user_infos", "uid" to uid).str("card")).selectFirst(".map_card").need("Member"))
}