package tbn.core

import kotlinx.coroutines.flow.MutableSharedFlow

/** Every favorite set or cleared, as (member uid, now a favorite), wherever it was toggled: lists and cards follow at once. */
val favoriteChanged = MutableSharedFlow<Pair<String, Boolean>>(extraBufferCapacity = 16)

data class Photo(val uid: String, val url: String, val video: Boolean)

data class Comment(
    val id: String,
    /** The writer's uid; their name links to their profile. */
    val userUid: String,
    val name: String,
    val age: String,
    val avatar: String,
    val text: String,
    val at: Moment?,
    val rating: Int,
    /** The site shows a delete control on this card. */
    val deletable: Boolean,
)

data class Profile(
    val member: Member,
    val serology: String,
    /** The site tells them on the profile page only; cards show those of profiles opened before. */
    val socials: List<Social>,
    val photos: List<Photo>,
    val comments: List<Comment>,
    val moreComments: Boolean,
    val self: Boolean,
    /** All testimonials, as the site's heading counts them; at least those loaded. */
    val commentCount: Int = 0,
    /** The one-time values of the page it was read from, for [Profiles.visit]. */
    val visitKeys: Pair<String, String>? = null,
)

interface Profiles {
    /** The last profiles seen this session: one opened again shows at once and is updated in place. */
    val seen: MutableMap<String, Profile>

    suspend fun profile(uid: String): Profile
    /** Tells the member that the user opened the [profile] just read. */
    suspend fun visit(p: Profile)
    suspend fun moreComments(uid: String, start: Int): Pair<List<Comment>, Boolean>
    suspend fun toggleFavorite(uid: String): Boolean
    suspend fun canComment(uid: String): Boolean
    suspend fun comment(uid: String, text: String)
    suspend fun videoUrl(photo: Photo): String
    /** id to label. */
    suspend fun flashTexts(uid: String): List<Pair<String, String>>
    suspend fun flash(uid: String, textId: String)
    suspend fun block(uid: String)
    suspend fun report(uid: String, type: String, message: String, photosAreMine: Boolean?)
    /** uid: the member whose profile shows the testimonial. */
    suspend fun deleteComment(id: String, uid: String)
    /** null when hidden. */
    suspend fun location(uid: String): Pair<Double, Double>?
    suspend fun shareLink(): String
}

const val STOLEN_PHOTOS = "usurpation"

val reportTypes = listOf(
    "prostitution" to "Prostitution", "mineur" to "Minor", "drogue" to "Drugs", "haine" to "Hate speech", "menace" to "Threat",
    "publicite" to "Advertising", "zoophilie" to "Zoophilia", "pedophilie" to "Pedophilia", STOLEN_PHOTOS to "Stolen photos",
    "arnaque" to "Scam", "autre" to "Other",
)