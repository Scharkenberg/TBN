package tbn.site

import java.io.File
import java.io.IOException
import kotlin.math.cos
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import org.jsoup.Jsoup
import tbn.core.distanceKm
import tbn.core.MapUser
import tbn.core.Member
import tbn.core.MemberFilter
import tbn.core.MemberMap
import tbn.core.MemberMode

/** The site's answer per map area stops near 570 members: an answer this large is taken as cut short. */
private const val CAP = 540
/** The widest ring, in degrees each way (about 220 km); members beyond it are placed one by one, up to [ONE_BY_ONE]. */
private const val MAX_HALF = 2.0
/** The ring learned before a first page is shown (about 55 km, complete); the rest follows in the background. */
private const val QUICK_HALF = 0.5
/** How long learned positions are kept between sessions: members move, but not that much in half a day. */
private const val KEEP_MS = 12 * 3_600_000L
/** At most this many members are placed one by one, after the rings. */
private const val ONE_BY_ONE = 24
/** Map requests per call: a first page gets [QUICK_BOXES], the background placing [BOXES]; saved positions make later calls cheap. */
private const val QUICK_BOXES = 8
private const val BOXES = 32

class SiteMap(private val s: Session, private val cacheDir: File, private val members: SiteMembers, private val profiles: SiteProfiles) : MemberMap {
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

    override fun knownCenter() = members.knownCenter()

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

    /** Every member's position found so far this session, and the half-size in degrees of the square around the own
     * location that is known completely. */
    private val positions = HashMap<String, Pair<Double, Double>>()
    private var covered = 0.0
    /** Asked one by one and found hidden: not asked again this session. */
    private val unplaced = HashSet<String>()
    private var coveredAround: Pair<Double, Double>? = null
    private val positionsLock = Mutex()

    /**
     * Distances by uid, from positions on the site's map. The area around the own location is learned in rings
     * (±0.5°, ±1°, ±2°, ±4°), each only while some of [wanted] is still unplaced; an area the site answers at its cap
     * (about 570) is split in four until every member in it is seen, so the coverage is complete and the order the same
     * every time. Kept for the session (moving on resets it); [refresh] starts over.
     */
    override suspend fun distances(refresh: Boolean, wanted: Collection<String>, quick: Boolean): Map<String, Double> = positionsLock.withLock {
        val (lat, lng) = center() ?: return@withLock emptyMap()
        if (coveredAround == null && !refresh) restore(lat, lng)
        val moved = coveredAround?.let { (a, b) -> distanceKm(a, b, lat, lng) > 5 } ?: false
        if (refresh || moved) {
            positions.clear()
            unplaced.clear()
            covered = 0.0
        }
        coveredAround = lat to lng
        // Longitude degrees shrink towards the poles: the same ground distance east-west as north-south.
        val stretch = 1 / cos(Math.toRadians(lat)).coerceAtLeast(0.2)
        // Rings while many are unplaced; the last few are asked one by one (their own location), cheaper than a wide ring.
        val reach = if (quick) QUICK_HALF else MAX_HALF
        val budget = java.util.concurrent.atomic.AtomicInteger(if (quick) QUICK_BOXES else BOXES)
        while (covered < reach && budget.get() > 0 && (covered == 0.0 || wanted.count { it !in positions } > ONE_BY_ONE)) {
            val inner = covered
            val outer = if (covered == 0.0) 0.5 else covered * 2
            val (s, n) = lat - outer to lat + outer
            val (w, e) = lng - outer * stretch to lng + outer * stretch
            val boxes = if (inner == 0.0) listOf(doubleArrayOf(s, w, n, e)) else {
                val (si, ni) = lat - inner to lat + inner
                val (wi, ei) = lng - inner * stretch to lng + inner * stretch
                // The ring as four strips: below, above, and the two sides between them.
                listOf(doubleArrayOf(s, w, si, e), doubleArrayOf(ni, w, n, e), doubleArrayOf(si, w, ni, wi), doubleArrayOf(si, ei, ni, e))
            }
            val left = budget.get()
            coroutineScope { boxes.map { async { complete(it, 0, budget) } }.awaitAll() }.forEach { positions += it }
            // A ring cut short by the budget is not counted as covered: the next call goes on from it.
            if (budget.get() <= 0 && left > 0) break
            covered = outer
        }
        val missing = if (quick) emptyList() else wanted.filter { it !in positions && it !in unplaced }.take(ONE_BY_ONE)
        if (missing.isNotEmpty()) {
            val gate = Semaphore(8)
            coroutineScope {
                missing.map { uid -> async { gate.withPermit { uid to runCatching { profiles.location(uid) }.getOrNull() } } }.awaitAll()
            }.forEach { (uid, at) -> if (at != null) positions[uid] = at else unplaced += uid }
        }
        if (!quick) save(lat, lng)
        // The user is at the own location: 0, whatever the map shows (an approximate position is set off on purpose).
        positions.mapValues { (uid, at) -> if (uid == s.myUid) 0.0 else distanceKm(lat, lng, at.first, at.second) } + (s.myUid to 0.0)
    }

    /** Signed out: nothing of this account's map stays. */
    fun reset() {
        positions.clear()
        unplaced.clear()
        covered = 0.0
        coveredAround = null
        saved.delete()
    }

    /** Positions kept on disk for [KEEP_MS]: a cold start sorts at once and only adds what is missing. */
    private val saved = File(cacheDir, "positions.txt")

    private suspend fun save(lat: Double, lng: Double) = withContext(Dispatchers.IO) {
        saved.writeText(buildString {
            append(System.currentTimeMillis()).append(' ').append(lat).append(' ').append(lng).append(' ').append(covered).append('\n')
            unplaced.forEach { append(it).append(' ') }
            append('\n')
            positions.forEach { (uid, at) -> append(uid).append(' ').append(at.first).append(' ').append(at.second).append('\n') }
        })
    }

    /** What the last session learned, when recent and around the same place; otherwise nothing. */
    private suspend fun restore(lat: Double, lng: Double) = withContext(Dispatchers.IO) {
        if (!saved.exists()) return@withContext
        val lines = saved.readLines()
        val head = lines.firstOrNull()?.split(' ')?.takeIf { it.size == 4 } ?: return@withContext
        val at = head[0].toLongOrNull() ?: return@withContext
        if (System.currentTimeMillis() - at > KEEP_MS || distanceKm(head[1].toDouble(), head[2].toDouble(), lat, lng) > 5) return@withContext
        lines.getOrNull(1)?.split(' ')?.filterTo(unplaced) { it.isNotEmpty() }
        lines.drop(2).forEach { l -> l.split(' ').takeIf { it.size == 3 }?.let { positions[it[0]] = it[1].toDouble() to it[2].toDouble() } }
        covered = head[3].toDouble()
        coveredAround = lat to lng
    }

    /** Every member in the box: split in four while the site's answer is at its cap. */
    private suspend fun complete(b: DoubleArray, depth: Int, budget: java.util.concurrent.atomic.AtomicInteger): Map<String, Pair<Double, Double>> {
        if (budget.getAndDecrement() <= 0) return emptyMap()
        val found = users(b[0], b[1], b[2], b[3], MemberFilter(mode = MemberMode.All)).associate { it.uid to (it.lat to it.lng) }
        if (found.size < CAP || depth >= 3 || budget.get() < 4) return found
        val (mLat, mLng) = (b[0] + b[2]) / 2 to (b[1] + b[3]) / 2
        val quarters = listOf(
            doubleArrayOf(b[0], b[1], mLat, mLng), doubleArrayOf(b[0], mLng, mLat, b[3]),
            doubleArrayOf(mLat, b[1], b[2], mLng), doubleArrayOf(mLat, mLng, b[2], b[3]),
        )
        return found + coroutineScope { quarters.map { async { complete(it, depth + 1, budget) } }.awaitAll() }.fold(emptyMap()) { a, m -> a + m }
    }

    override suspend fun favorites(of: Boolean) = s.listIds("favoris", if (of) "from" else "to", "").toSet()

    /** The member card the Members list shows (same fields: last seen, bio, badges); the map's thinner card if that fails. */
    override suspend fun info(uid: String): Member =
        members.cards(listOf(uid), keep = false).firstOrNull() ?: parseMember(Jsoup.parseBodyFragment(s.post("api/map/user_infos", "action" to "map_user_infos", "uid" to uid).str("card")).selectFirst(".map_card").need("Member"))
}