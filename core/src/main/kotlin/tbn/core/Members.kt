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

data class MemberFilter(
    val keyword: String = "",
    val onlineOnly: Boolean = false,
    val pumping: String = "",
    val mobility: String = "both",
    val minAge: Int = 18,
    val maxAge: Int = 99,
)

interface Members {
    suspend fun search(filter: MemberFilter): List<String>
    suspend fun cards(uids: List<String>): List<Member>
    suspend fun photos(uid: String): List<Photo>
}
