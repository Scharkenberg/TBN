package tbn.core

enum class Presence { Online, Recent, Offline }

data class Member(
    val uid: String,
    val name: String,
    val age: String,
    val city: String,
    val avatar: String,
    val photos: Int,
    val presence: Presence,
    val premium: Boolean,
    val certified: Boolean,
    val favorite: Boolean,
    val pumping: String,
    val mobility: String,
    val presentation: String,
    val lastSeen: String,
    val availableNow: Boolean = false,
    val isNew: Boolean = false,
)

enum class MemberMode(val value: Int, val label: String) { Suggested(0, "Suggested"), Online(1, "Online"), New(4, "New"), All(2, "All"), Favorites(-1, "Favourites") }

data class MemberFilter(
    val keyword: String = "",
    val mode: MemberMode = MemberMode.Suggested,
    val pumping: Set<String> = emptySet(),
    val mobility: Set<String> = emptySet(),
    val minAge: Int = 18,
    val maxAge: Int = 99,
    val city: String = "",
    val country: String = "",
    val username: String = "",
    /** Favourites mode: members who favourited me instead of my favourites. */
    val favoritesOf: Boolean = false,
) {
    val narrowed get() = pumping.size in 1..2 || mobility.size == 1 || minAge != 18 || maxAge != 99 || city.isNotEmpty() || username.isNotEmpty()
}

interface Members {
    suspend fun search(filter: MemberFilter): List<String>
    suspend fun cards(uids: List<String>): List<Member>
    /** First page of the last default search, from disk, for painting before the network answers. */
    suspend fun cached(): List<Member>
    suspend fun photos(uid: String): List<Photo>
}
