package tbn.site

import java.io.File
import java.io.IOException
import java.util.concurrent.atomic.AtomicInteger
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
import tbn.core.MapStatus
import tbn.core.MapUser
import tbn.core.Member
import tbn.core.MemberFilter
import tbn.core.MemberMap
import tbn.core.MemberMode

// Positions are learned in rings around the own location, doubling from ±0.5° to ±2°; an area answered at the site's
// cap is split in four. A first page gets 8 map requests, the background 32; the last few members are asked one by one.
private const val CAP = 540
private const val MAX_HALF = 2.0
private const val QUICK_HALF = 0.5
private const val KEEP_MS = 12 * 3_600_000L
private const val ONE_BY_ONE = 24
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

    override suspend fun users(south: Double, west: Double, north: Double, east: Double, filter: MemberFilter): List<MapUser> = parsing {
        val online = when (filter.mode) {
            MemberMode.Online -> 1
            MemberMode.New -> 4
            else -> 0
        }
        s.post(
            "api/map/bound_users",
            "action" to "map_bound_users2", "south_lat" to south, "south_lng" to west, "north_lat" to north, "north_lng" to east,
            "online" to online, "minAge" to filter.minAge, "maxAge" to filter.maxAge,
            "pumping" to if (filter.pumpingNarrowed) filter.pumping.sorted().joinToString("/") else "",
            "mobility" to (filter.mobility.singleOrNull() ?: "both"),
        ).getValue("users_list").decode<List<User>>().map { MapUser(it.uid, statusOf(it.icon), it.lat, it.lng, it.avatar) }
            // Active: everyone but the plainly offline (online now, boosted, active in the last 24 h, self).
            .let { all -> if (filter.mode == MemberMode.Active) all.filter { it.status != MapStatus.Offline } else all }
            .let { all -> all.filter { it.uid != s.uid.value && it.status != MapStatus.Self } + listOfNotNull(own(all)) }
    }

    /** The own marker as last learned; forgotten when the own position changes. */
    @Volatile private var self: MapUser? = null

    fun forgetSelf() {
        self = null
    }

    /**
     * The own marker in every answer: the site leaves it out under some filters (Online, New, age, mobility) and may send
     * it without a picture. Its place is the site's own (an approximate position set off on purpose), else the popin's,
     * else the search centre; its picture the own member card's, asked once.
     */
    private suspend fun own(answer: List<MapUser>): MapUser? {
        val uid = s.uid.value.ifEmpty { return null }
        val known = self
        val seen = answer.firstOrNull { it.status == MapStatus.Self || it.uid == uid }
        val base = seen ?: known ?: (locationOf(uid) ?: center())?.let { (lat, lng) -> MapUser(uid, MapStatus.Self, lat, lng, "") } ?: return null
        val avatar = base.avatar.ifEmpty { known?.avatar ?: ownAvatar(uid) }
        return base.copy(uid = uid, status = MapStatus.Self, avatar = avatar).also { self = it }
    }

    private suspend fun ownAvatar(uid: String) = try {
        members.cards(listOf(uid), keep = false).firstOrNull()?.avatar.orEmpty()
    } catch (e: IOException) {
        ""
    } catch (e: IllegalStateException) {
        ""
    }

    /** Positions found so far; [covered]: half-size in degrees of the square around the own location known completely. */
    private val positions = HashMap<String, Pair<Double, Double>>()
    private var covered = 0.0
    /** Asked one by one and found hidden: not asked again. */
    private val unplaced = HashSet<String>()
    private var coveredAround: Pair<Double, Double>? = null
    /** Learned or dropped something since the last save: the chat list and every card ask often, mostly for nothing new. */
    private var dirty = false
    /** The last answer, while nothing it came from has changed: thousands of distances for a card that asks for one. */
    private var answer: Map<String, Double>? = null

    private fun learned() {
        dirty = true
        answer = null
    }

    private val positionsLock = Mutex()

    /** Distances by uid; rings are learned while members of [wanted] are unplaced, kept until the own location moves 5 km. */
    override suspend fun distances(refresh: Boolean, wanted: Collection<String>, quick: Boolean): Map<String, Double> = parsing { positionsLock.withLock {
        val (lat, lng) = center() ?: return@withLock emptyMap()
        if (coveredAround != lat to lng) answer = null
        if (coveredAround == null && !refresh) restore(lat, lng)
        val moved = coveredAround?.let { (a, b) -> distanceKm(a, b, lat, lng) > 5 } ?: false
        if (refresh || moved) {
            learned()
            positions.clear()
            unplaced.clear()
            covered = 0.0
        }
        coveredAround = lat to lng
        // Longitude degrees shrink towards the poles: the same ground distance east-west as north-south.
        val stretch = 1 / cos(Math.toRadians(lat)).coerceAtLeast(0.2)
        // Rings while many are unplaced; the last few are asked one by one (their own location), cheaper than a wide ring.
        val reach = if (quick) QUICK_HALF else MAX_HALF
        val budget = AtomicInteger(if (quick) QUICK_BOXES else BOXES)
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
            learned()
            coroutineScope { boxes.map { async { complete(it, 0, budget) } }.awaitAll() }.forEach { positions += it }
            // A ring cut short by the budget is not counted as covered: the next call goes on from it.
            if (budget.get() <= 0 && left > 0) break
            covered = outer
        }
        val missing = if (quick) emptyList() else wanted.filter { it !in positions && it !in unplaced }.take(ONE_BY_ONE)
        if (missing.isNotEmpty()) {
            learned()
            val gate = Semaphore(8)
            coroutineScope {
                missing.map { uid -> async { gate.withPermit { uid to locationOf(uid) } } }.awaitAll()
            }.forEach { (uid, at) -> if (at != null) positions[uid] = at else unplaced += uid }
        }
        if (!quick && dirty) {
            save(lat, lng)
            dirty = false
        }
        // The user is at the own location: 0, whatever the map shows (an approximate position is set off on purpose).
        answer ?: (positions.mapValues { (uid, at) -> if (uid == s.uid.value) 0.0 else distanceKm(lat, lng, at.first, at.second) } + (s.uid.value to 0.0)).also { answer = it }
    } }

    // user_position.php only shows a small map (its script makes no request): asking it leaves no trace with the member.
    private suspend fun locationOf(uid: String) = try {
        profiles.location(uid)
    } catch (e: IOException) {
        null
    } catch (e: IllegalStateException) {
        null
    }

    /** Signed out: nothing of this account's map stays. */
    suspend fun reset() = positionsLock.withLock {
        positions.clear()
        unplaced.clear()
        covered = 0.0
        coveredAround = null
        answer = null
        self = null
        saved.delete()
    }

    /** Positions kept on disk for [KEEP_MS]: a cold start sorts at once and only adds what is missing. */
    private val saved = File(cacheDir, "positions.txt")

    private suspend fun save(lat: Double, lng: Double) = withContext(Dispatchers.IO) {
        // Written beside and renamed: a cut-short file never replaces a whole one.
        val part = File(cacheDir, "positions.part")
        part.writeText(buildString {
            append(System.currentTimeMillis()).append(' ').append(lat).append(' ').append(lng).append(' ').append(covered).append('\n')
            unplaced.forEach { append(it).append(' ') }
            append('\n')
            positions.forEach { (uid, at) -> append(uid).append(' ').append(at.first).append(' ').append(at.second).append('\n') }
        })
        part.renameTo(saved)
    }

    /** What the last session learned, when recent and around the same place; a file that does not parse is dropped. */
    private suspend fun restore(lat: Double, lng: Double) = withContext(Dispatchers.IO) {
        if (!saved.exists()) return@withContext
        try {
            val lines = saved.readLines()
            val head = lines.first().split(' ')
            if (System.currentTimeMillis() - head[0].toLong() > KEEP_MS || distanceKm(head[1].toDouble(), head[2].toDouble(), lat, lng) > 5) return@withContext
            val found = lines.drop(2).filter { it.isNotEmpty() }.associate { l -> l.split(' ').let { it[0] to (it[1].toDouble() to it[2].toDouble()) } }
            positions += found
            lines.getOrNull(1)?.split(' ')?.filterTo(unplaced) { it.isNotEmpty() }
            covered = head[3].toDouble()
            coveredAround = lat to lng
        } catch (e: RuntimeException) {
            saved.delete()
        }
    }

    /** Every member in the box: split in four while the site's answer is at its cap. */
    private suspend fun complete(b: DoubleArray, depth: Int, budget: AtomicInteger): Map<String, Pair<Double, Double>> {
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

    /** The Members card (last seen, bio, badges); the map's own card, which lacks them, only if that comes back empty. */
    override suspend fun info(uid: String): Member = members.cards(listOf(uid), keep = false).firstOrNull() ?: mapCard(uid)

    private suspend fun mapCard(uid: String): Member = parsing {
        val card = s.post("api/map/user_infos", "action" to "map_user_infos", "uid" to uid).str("card")
        parseMember(Jsoup.parseBodyFragment(card).selectFirst(".map_card").need("Member"))
    }
}

private fun statusOf(icon: String) = when (icon) {
    "onlineIcon", "boostedIcon" -> MapStatus.Online
    "offline24Icon" -> MapStatus.Today
    "selfIcon" -> MapStatus.Self
    else -> MapStatus.Offline
}
