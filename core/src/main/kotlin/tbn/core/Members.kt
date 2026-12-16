package tbn.core

enum class Presence { Online, Recent, Offline }

data class Member(
    val uid: String,
    val name: String,
    val age: String,
    val city: String,
    val avatar: String,
    val presence: Presence,
    val premium: Boolean,
    val certified: Boolean,
    val favorite: Boolean,
    val pumping: String,
    val mobility: String,
    val presentation: String,
    val lastSeen: String,
    /** lastSeen for one-line rows: "12 min", "3 h", "Online". */
    val lastSeenShort: String,
    val availableNow: Boolean,
    val isNew: Boolean,
    /** The site's distance from the own location ("3 km"), empty when it has none. */
    val distance: String,
    /** When last online, to the minute, where the site says it in minutes; 0 otherwise (hours, days: only its words). */
    val seenAt: Long = 0,
)

/** value: the search's `online` parameter; Favorites uses the favorites list instead. */
enum class MemberMode(val value: Int?, val label: String) {
    /** value: the site's list; null where the app builds it (Active: online now, then active earlier today) or asks elsewhere. */
    Suggested(0, "Suggested"), Online(1, "Online"), Active(null, "Active"), New(4, "New"), All(2, "All"), Favorites(null, "Favorites"),
}

data class MemberFilter(
    val keyword: String = "",
    val mode: MemberMode = MemberMode.Suggested,
    val pumping: Set<String> = emptySet(),
    val mobility: Set<String> = emptySet(),
    val minAge: Int = 18,
    val maxAge: Int = 99,
    val city: String = "",
    val username: String = "",
    /** Favorites mode: members who added me instead of mine. */
    val favoritesOf: Boolean = false,
) {
    /** One or two pumping roles narrow the search; none or all three mean any. */
    val pumpingNarrowed get() = pumping.size in 1..2
    val narrowed get() = pumpingNarrowed || mobility.size == 1 || minAge != 18 || maxAge != 99 || city.isNotEmpty() || username.isNotEmpty()
}

interface Members {
    /** The matching uids as ranked groups: Active gives online now, then active earlier today; every other mode one group. */
    suspend fun search(filter: MemberFilter): List<List<String>>
    /** [keep] false: a status refresh, not kept as the first page. */
    suspend fun cards(uids: List<String>, keep: Boolean = true): List<Member>
    /** First page of the last default search, from disk. */
    suspend fun cached(filter: MemberFilter): List<Member>
    suspend fun photos(uid: String): List<Photo>
}