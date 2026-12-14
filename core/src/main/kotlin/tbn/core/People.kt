package tbn.core

enum class ListKind(val label: String) {
    Visits("Visits"),
    Favorites("My favourites"),
    FavoriteOf("Favourited me"),
    Blocked("Blocked"),
}

data class Listed(
    val id: String,
    val uid: String,
    val name: String,
    val age: String,
    val avatar: String,
    val city: String,
    val presence: Presence,
    val ago: String,
    val unread: Boolean,
)

interface People {
    suspend fun ids(kind: ListKind): List<String>
    suspend fun cards(kind: ListKind, ids: List<String>): List<Listed>
    suspend fun remove(kind: ListKind, item: Listed)
    suspend fun readAllVisits()
}
