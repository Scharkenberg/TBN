package tbn.site

import java.io.File
import kotlinx.coroutines.async
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.Serializable
import kotlinx.serialization.Transient
import org.jsoup.Jsoup
import tbn.core.Member
import tbn.core.MemberFilter
import tbn.core.MemberMode
import tbn.core.Members
import tbn.core.Photo

/** Any non-empty country is accepted; the city alone decides. */
private const val COUNTRY = "FR"

class SiteMembers(private val s: Session, private val cache: File) : Members {
    @Serializable
    private class SearchResult(val uids: List<String>, val has_boosted: Int = 0, val lat: Double? = null, val lng: Double? = null, @Transient val split: Int = -1)

    /** Assigned once per finished search and read once per cards() call, so the two never mix. */
    @Volatile
    private var last: Pair<MemberFilter, SearchResult>? = null

    /** Completed by the first finished search: [center] waits for it rather than searching on its own. */
    @Volatile
    private var searched = CompletableDeferred<Unit>()

    /** The first page last seen for [filter] (one kept, keyed by the filter), for an instant grid that then updates in place. */
    override suspend fun cached(filter: MemberFilter): List<Member> = withContext(Dispatchers.IO) {
        if (!cache.exists()) return@withContext emptyList()
        val (key, order, html) = cache.readText().split('\n', limit = 3).takeIf { it.size == 3 } ?: return@withContext emptyList()
        if (key != filter.toString()) emptyList() else inOrder(html, order.split(','))
    }

    /** Searches running now: [center] waits for one rather than racing it, and asks itself when none runs. */
    private val running = java.util.concurrent.atomic.AtomicInteger()

    override suspend fun search(filter: MemberFilter): List<List<String>> {
        running.incrementAndGet()
        val result = try {
            query(filter)
        } finally {
            running.decrementAndGet()
        }
        last = filter to result
        searched.complete(Unit)
        return if (result.split < 0) listOf(result.uids) else listOf(result.uids.take(result.split), result.uids.drop(result.split))
    }

    private suspend fun query(filter: MemberFilter): SearchResult = when (filter.mode) {
        MemberMode.Favorites -> SearchResult(s.listIds("favoris", if (filter.favoritesOf) "from" else "to", filter.keyword))
        // The site has no such list: its Online list (all online now), then Suggested's members active earlier today.
        MemberMode.Active -> coroutineScope {
            val online = async { siteSearch(filter.copy(mode = MemberMode.Online)) }
            val suggested = siteSearch(filter.copy(mode = MemberMode.Suggested))
            val now = online.await()
            val seen = now.uids.toSet()
            SearchResult(now.uids + suggested.uids.filter { it !in seen }, suggested.has_boosted, suggested.lat, suggested.lng, split = now.uids.size)
        }
        else -> siteSearch(filter)
    }

    private suspend fun siteSearch(filter: MemberFilter): SearchResult =
        s.post(
            "api/search/users",
            "action" to "user_search4", "minAge" to filter.minAge, "maxAge" to filter.maxAge, "city" to filter.city, "country" to COUNTRY,
            "city_search" to filter.city, "postcode" to "",
            "pumping" to if (filter.pumpingNarrowed) filter.pumping.sorted().joinToString("/") else "",
            "mobility" to (filter.mobility.singleOrNull() ?: "both"), "keyword" to filter.keyword,
            "pseudo" to filter.username, "online" to filter.mode.value!!, "trips" to "", "count" to 1, "display" to "mosaic",
        ).decode<SearchResult>()

    override suspend fun cards(uids: List<String>, keep: Boolean): List<Member> {
        // Also without a search (a single member for the map's card): the site then needs no list context.
        val (filter, result) = last ?: (null to null)
        val r = s.post(
            "api/search/ucards",
            "action" to "user_search4_get_cards", "currentIndex" to (result?.uids?.indexOf(uids.first()) ?: 0).coerceAtLeast(0),
            "uids" to uids, "has_boosted" to (result?.has_boosted ?: 0), "first_uid" to (result?.uids?.getOrElse(1) { "" } ?: ""),
        )
        val html = r.str("h")
        if (keep && result != null && uids.first() == result.uids.firstOrNull()) withContext(Dispatchers.IO) { cache.writeText(filter.toString() + "\n" + uids.joinToString(",") + "\n" + html) }
        return withContext(Dispatchers.Default) { inOrder(html, uids) }
    }

    /** The cards in [uids]' order: the site returns them in its own, which undid the ranking within every page. */
    private fun inOrder(html: String, uids: List<String>): List<Member> {
        val byUid = Jsoup.parseBodyFragment(html).select(".u_card[data-user-uid]").map(::parseMember).associateBy { it.uid }
        return uids.mapNotNull { byUid[it] }
    }

    override suspend fun photos(uid: String): List<Photo> = memberPhotos(s, uid)

    /**
     * Own location from the last search. While a search runs it waits for that one (a search of its own at the same time
     * would race it); with none running, one default search (not kept) at once.
     */
    suspend fun center(): Pair<Double, Double>? {
        if (last?.second?.lat == null && running.get() > 0) withTimeoutOrNull(15_000) { searched.await() }
        val r = last?.second?.takeIf { it.lat != null } ?: query(MemberFilter())
        return (r.lat ?: return null) to (r.lng ?: return null)
    }

    /** The own location from the last search, if one ran. */
    fun knownCenter(): Pair<Double, Double>? = last?.second?.let { r -> (r.lat ?: return null) to (r.lng ?: return null) }

    fun reset() {
        last = null
        searched = CompletableDeferred()
        cache.delete()
    }
}
