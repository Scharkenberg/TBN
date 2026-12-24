package tbn.core

data class Video(
    val uid: String,
    val uuid: String,
    val userUid: String,
    val title: String,
    val duration: String,
    val thumb: String,
    val userName: String,
    val userAge: String,
    /** 0 to 5 stars. */
    val rating: Int,
    /** The site's line under the title: grades, views. */
    val stats: String,
    val posted: Moment?,
)

data class VideoFilter(
    val keyword: String = "",
    val order: String = "dates",
    val visited: String = "all",
    val minAge: Int = 18,
    val maxAge: Int = 99,
)

/** [mine] is the own grade (0 when none) and [myComment] its text, as the site's rating form holds them. */
class VideoDetails(val stats: String, val posted: Moment?, val commentsTitle: String, val comments: List<Comment>, val mine: Int = 0, val myComment: String = "")

interface Videos {
    suspend fun search(filter: VideoFilter): List<String>
    /** The first page last seen for [filter], from disk; empty when none is kept. */
    suspend fun cached(filter: VideoFilter): List<Video>
    suspend fun cards(uids: List<String>): List<Video>
    suspend fun source(uuid: String): String
    suspend fun details(uid: String): VideoDetails
    /** How far the user has watched, in seconds; the site keeps it with the video. */
    suspend fun watched(uid: String, seconds: Double)
    suspend fun rate(video: Video, note: Int, comment: String)
    suspend fun byUploader(video: Video): List<Video>
    suspend fun report(video: Video, type: String, message: String, photosAreMine: Boolean?)
}