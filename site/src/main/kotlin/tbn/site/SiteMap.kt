package tbn.site

import java.io.File
import java.io.IOException
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import org.jsoup.Jsoup
import tbn.core.distanceKm
import tbn.core.distanceLabel
import tbn.core.MapUser
import tbn.core.Member
import tbn.core.MemberFilter
import tbn.core.MemberMap
import tbn.core.MemberMode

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

    override suspend fun users(south: Double, west: Double, north: Double, east: Double, filter: MemberFilter): List<MapUser> {
        val online = when (filter.mode) {
            MemberMode.Online -> 1
            MemberMode.New -> 4
            else -> 0
        }
        return s.post(
            "api/map/bound_users",
            "action" to "map_bound_users2", "south_lat" to south, "south_lng" to west, "north_lat" to north, "north_lng" to east,
            "online" to online, "minAge" to filter.minAge, "maxAge" to filter.maxAge,
            "pumping" to if (filter.pumpingNarrowed) filter.pumping.sorted().joinToString("/") else "",
            "mobility" to (filter.mobility.singleOrNull() ?: "both"),
        ).getValue("users_list").decode<List<User>>().map { MapUser(it.uid, it.icon, it.lat, it.lng, it.avatar) }
            // Active: everyone but the plainly offline (online now, boosted, active in the last 24 h, self).
            .let { all -> if (filter.mode == MemberMode.Active) all.filter { it.icon != "offlineIcon" } else all }
    }

    private var positions: Map<String, Pair<Double, Double>>? = null
    private val positionsLock = Mutex()

    /**
     * Positions from two map areas around the own location, near (±0.5°) and wide (±2°, the site refuses much larger
     * ones): each answer is capped at about 570 members and not nearest-first, so the near one keeps the close members.
     * Then plain arithmetic per member.
     */
    override suspend fun distances(refresh: Boolean): Map<String, String> = positionsLock.withLock {
        val (lat, lng) = center() ?: return@withLock emptyMap()
        val known = positions.takeUnless { refresh } ?: coroutineScope {
            val all = MemberFilter(mode = MemberMode.All)
            val wide = async { users(lat - 2, lng - 3.2, lat + 2, lng + 3.2, all) }
            val near = users(lat - 0.5, lng - 0.8, lat + 0.5, lng + 0.8, all)
            (wide.await() + near).associate { it.uid to (it.lat to it.lng) }
        }.also { positions = it }
        known.mapValues { (_, at) -> distanceLabel(distanceKm(lat, lng, at.first, at.second)) }
    }

    override suspend fun favorites(of: Boolean) = s.listIds("favoris", if (of) "from" else "to", "").toSet()

    override suspend fun info(uid: String): Member =
        parseMember(Jsoup.parseBodyFragment(s.post("api/map/user_infos", "action" to "map_user_infos", "uid" to uid).str("card")).selectFirst(".map_card").need("Member"))
}