package tbn.site

import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.Transient
import org.jsoup.Jsoup
import tbn.core.key
import tbn.core.Member
import tbn.core.MemberFilter
import tbn.core.MemberMode
import tbn.core.Members
import tbn.core.Photo

/** Any non-empty country is accepted; the city alone decides. */
private const val COUNTRY = "FR"

class SiteMembers(private val s: Session, private val cache: File) : Members {
    /** The boosted members' slots come first, behind the own card; one can be empty (null). */
    @Serializable
    private class SearchResult(@SerialName("uids") private val slots: List<String?>, val has_boosted: Int = 0, val lat: String = "", val lng: String = "") {
        @Transient
        val uids = slots.filterNotNull()
        fun head(own: String) = slots.take(has_boosted + if (slots.firstOrNull() == own) 1 else 0).filterNotNull()
        /** Where the search was centred; a search by name or keyword has no place ("" from the site). */
        val at get() = lat.toDoubleOrNull()?.let { a -> lng.toDoubleOrNull()?.let { a to it } }
    }

    /** A finished search: its filter, the site's answer, and the ranked groups. */
    private class Search(val filter: MemberFilter, val result: SearchResult, val groups: List<List<String>>)

    /** [head] keeps its place before the [groups]. */
    private fun ranked(filter: MemberFilter, result: SearchResult, head: List<String>, vararg groups: List<String>) =
        Search(filter, result, listOf(head) + groups.map { it - head.toSet() })

    @Volatile
    private var last: Search? = null

    /** The own location, as the last search around it gave it; one by name, keyword or city says nothing of it. */
    @Volatile
    private var centre: Pair<Double, Double>? = null

    /** Searches and the default query in [center] take turns: two at once race on the site's side. */
    private val searching = Mutex()

    /** The first page last seen for [filter], for a grid that shows at once and updates in place. */
    override suspend fun cached(filter: MemberFilter): List<Member> = withContext(Dispatchers.IO) {
        if (!cache.exists()) return@withContext emptyList()
        val (key, order, html) = cache.readText().split('\n', limit = 3).takeIf { it.size == 3 } ?: return@withContext emptyList()
        if (key != filter.key()) emptyList() else inOrder(html, order.split(','), cache.lastModified())
    }

    override suspend fun search(filter: MemberFilter): List<List<String>> = searching.withLock { query(filter).also { last = it }.groups }

    private suspend fun query(filter: MemberFilter): Search = when (filter.mode) {
        MemberMode.Favorites -> SearchResult(s.listIds("favoris", if (filter.favoritesOf) "from" else "to", filter.keyword)).let { ranked(filter, it, emptyList(), it.uids) }
        // No such list on the site: its Online list, then Suggested's members active earlier today.
        MemberMode.Active -> {
            val online = siteSearch(filter.copy(mode = MemberMode.Online))
            val now = online.uids
            val suggested = siteSearch(filter.copy(mode = MemberMode.Suggested))
            val seen = now.toSet()
            val rest = suggested.uids.filter { it !in seen }
            ranked(filter, SearchResult(now + rest, suggested.has_boosted, suggested.lat, suggested.lng), online.head(s.uid.value), now, rest)
        }
        else -> siteSearch(filter).let { ranked(filter, it, it.head(s.uid.value), it.uids) }
    }

    private suspend fun siteSearch(filter: MemberFilter): SearchResult = parsing {
        s.post(
            "api/search/users",
            "action" to "user_search4", "minAge" to filter.minAge, "maxAge" to filter.maxAge, "city" to filter.city, "country" to COUNTRY,
            "city_search" to filter.city, "postcode" to "",
            "pumping" to if (filter.pumpingNarrowed) filter.pumping.sorted().joinToString("/") else "",
            "mobility" to (filter.mobility.singleOrNull() ?: "both"), "keyword" to filter.keyword,
            "pseudo" to filter.username, "online" to filter.mode.value!!, "trips" to "", "count" to 1, "display" to "mosaic",
        ).decode<SearchResult>().also { r -> if (filter.city.isEmpty()) r.at?.let { centre = it } }
    }

    override suspend fun cards(uids: List<String>, keep: Boolean): List<Member> {
        // Without a search (the map's card) the site needs no list context.
        val search = last
        val listed = search?.result?.uids.orEmpty()
        val r = s.post(
            "api/search/ucards",
            "action" to "user_search4_get_cards", "currentIndex" to listed.indexOf(uids.first()).coerceAtLeast(0),
            "uids" to uids, "has_boosted" to (search?.result?.has_boosted ?: 0), "first_uid" to listed.getOrElse(1) { "" },
        )
        val html = r.str("h")
        if (keep && search != null && uids.first() == listed.firstOrNull()) withContext(Dispatchers.IO) {
            cache.writeText(search.filter.key() + "\n" + uids.joinToString(",") + "\n" + html)
        }
        return withContext(Dispatchers.Default) { inOrder(html, uids) }
    }

    /** The cards in [uids]' order (the site answers in its own). */
    private fun inOrder(html: String, uids: List<String>, now: Long = System.currentTimeMillis()): List<Member> {
        val byUid = Jsoup.parseBodyFragment(html).select(".u_card[data-user-uid]").map { parseMember(it, now) }.associateBy { it.uid }
        return uids.mapNotNull { byUid[it] }
    }

    /** The map's own card, which lacks last seen, bio and badges, only if the search's comes back empty. */
    override suspend fun card(uid: String) = cards(listOf(uid), keep = false).firstOrNull() ?: mapCard(uid)

    private suspend fun mapCard(uid: String): Member = parsing {
        val card = s.post("api/map/user_infos", "action" to "map_user_infos", "uid" to uid).str("card")
        parseMember(Jsoup.parseBodyFragment(card).selectFirst(".map_card").need("Member"))
    }

    override suspend fun photos(uid: String): List<Photo> = memberPhotos(s, uid)

    /** The default search was asked for the own location and had none: an account without one is not asked again until it changes. */
    @Volatile
    private var asked = false

    /** The own location; when not known yet, from one default search, after any search under way. */
    suspend fun center(): Pair<Double, Double>? =
        centre ?: if (asked) null else searching.withLock { centre ?: siteSearch(MemberFilter()).at.also { asked = true } }

    /** The own location, if a search told it already. */
    fun knownCenter() = centre

    /** The own location changed to [at]; the next search says where the site has it. */
    fun moved(at: Pair<Double, Double>) {
        centre = at
        asked = false
    }

    fun reset() {
        last = null
        centre = null
        asked = false
        cache.delete()
    }
}
