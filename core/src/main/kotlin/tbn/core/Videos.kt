package tbn.core

data class Video(
    val uid: String,
    val uuid: String,
    val title: String,
    val duration: String,
    val thumb: String,
    val userName: String,
    val userAge: String,
    val online: Boolean,
)

interface Videos {
    suspend fun search(): List<String>
    suspend fun cards(uids: List<String>): List<Video>
    suspend fun source(uuid: String): String
}
