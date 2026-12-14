package tbn.core

data class Photo(val uid: String, val url: String, val video: Boolean)

data class Comment(
    val id: String,
    val userUid: String,
    val name: String,
    val age: String,
    val avatar: String,
    val text: String,
    val ago: String,
    val rating: Int,
)

data class Profile(
    val member: Member,
    val serology: String,
    val socials: List<String>,
    val photos: List<Photo>,
    val comments: List<Comment>,
    val moreComments: Boolean,
    val self: Boolean,
)

interface Profiles {
    suspend fun profile(uid: String): Profile
    suspend fun moreComments(uid: String, start: Int): Pair<List<Comment>, Boolean>
    suspend fun toggleFavorite(uid: String): Boolean
    suspend fun canComment(uid: String): Boolean
    suspend fun comment(uid: String, text: String)
}
