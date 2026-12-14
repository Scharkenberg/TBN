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
    /** The site shows a delete control on this card (own profile, or own testimonial). */
    val deletable: Boolean = false,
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
    suspend fun videoUrl(photo: Photo): String
    /** Full-size signed URLs by photo uid, for the fullscreen viewer only. */
    suspend fun largePhotos(uid: String): Map<String, String>
    /** Predefined flash texts (id to label) as the site offers them for this member. */
    suspend fun flashTexts(uid: String): List<Pair<String, String>>
    suspend fun flash(uid: String, textId: String)
    suspend fun block(uid: String)
    suspend fun report(uid: String, type: String, message: String, photosAreMine: Boolean?)
    /** uid: the member whose profile shows the testimonial. */
    suspend fun deleteComment(id: String, uid: String)
    /** Map position as the site shows it in the member's position popin; null when hidden. */
    suspend fun position(uid: String): Pair<Double, Double>?
    /** Link to the own profile, for sharing. */
    suspend fun shareLink(): String
}

val reportTypes = listOf(
    "prostitution" to "Prostitution", "mineur" to "Minor", "drogue" to "Drugs", "haine" to "Hate speech", "menace" to "Threat",
    "publicite" to "Advertising", "zoophilie" to "Zoophilia", "pedophilie" to "Paedophilia", "usurpation" to "Stolen photos",
    "arnaque" to "Scam", "autre" to "Other",
)
