package tbn.core

/** An account elsewhere that a member shows on their profile; [url] as the site links it. */
data class Social(val network: Network, val name: String, val url: String) {
    enum class Network(val label: String) { X("X"), Instagram("Instagram"), Snapchat("Snapchat") }
}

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
    val availableNow: Boolean,
    val isNew: Boolean,
    /** [MODERATOR], [BOOSTED] or 0. */
    val rank: Int = 0,
    /** Last online; null while online or when the site does not say. */
    val seen: Moment? = null,
)

/** [value]: the search's `online` parameter; null where the app builds the list (Active) or asks elsewhere (Favorites). */
enum class MemberMode(val value: Int?, val label: String) {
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
    /** The matching uids as ranked groups: the own card and the boosted, then all others (Active: online now, then active earlier today). */
    suspend fun search(filter: MemberFilter): List<List<String>>
    /** [keep] false: a status refresh, not kept as the first page. */
    suspend fun cards(uids: List<String>, keep: Boolean = true): List<Member>
    /** One member as now, for the card: last seen, bio, badges. */
    suspend fun card(uid: String): Member
    /** First page of the last default search, from disk. */
    suspend fun cached(filter: MemberFilter): List<Member>
    suspend fun photos(uid: String): List<Photo>
}