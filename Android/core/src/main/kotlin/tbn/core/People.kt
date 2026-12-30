package tbn.core

enum class ListKind(val label: String) { Visits("Visits"), Blocked("Blocklist") }

data class Listed(
    val id: String,
    val uid: String,
    val name: String,
    val age: String,
    val avatar: String,
    val city: String,
    val presence: Presence,
    val at: Moment?,
    val unread: Boolean,
)

interface People {
    /** The last list of each kind this session: shown at once when the list opens again. */
    val shown: MutableMap<ListKind, List<Listed>>

    suspend fun ids(kind: ListKind): List<String>
    suspend fun cards(kind: ListKind, ids: List<String>): List<Listed>
    suspend fun remove(kind: ListKind, item: Listed)

    /** Everything in the list counted as seen, as the site's "read all": its unread count back to zero. */
    suspend fun markSeen(kind: ListKind)
}