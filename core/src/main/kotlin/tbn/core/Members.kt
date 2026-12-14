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
)

interface Members {
    suspend fun search(): List<String>
    suspend fun cards(uids: List<String>): List<Member>
}
