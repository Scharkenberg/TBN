package tbn.core

import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey
import java.io.File
import kotlinx.coroutines.flow.Flow

data class ConversationHead(
    val uid: String,
    val userUid: String,
    val lastMessageUid: String,
    val lastSenderUid: String,
    val lastDate: Long,
    val unread: Int,
    val online: Boolean,
    /** When the other member was last online, exact; 0 when unknown. */
    val lastSeen: Long = 0,
)

/** Also the chat cache's row (its table keeps the name it always had). */
@Entity(tableName = "ConversationEntity")
data class Conversation(
    @PrimaryKey val uid: String,
    val userUid: String,
    val name: String,
    val age: String,
    val avatar: String,
    val preview: String,
    val lastMessageUid: String,
    val lastDate: Long,
    val unread: Int,
    val online: Boolean,
    val lastFromMe: Boolean,
    val lastRead: Boolean,
    val flash: Boolean,
    val lastSeen: Long = 0,
)

// By id for paging (what the site pages by), by date for showing (ids do not always follow time).
@Entity(tableName = "MessageEntity", indices = [Index("conversationUid", "id"), Index("conversationUid", "date")])
data class Message(
    val id: Long,
    val conversationUid: String,
    val senderUid: String,
    val date: Long,
    val text: String,
    val type: String,
    val read: Boolean,
    @PrimaryKey val postId: String,
    val photoUrl: String,
    val quote: String,
    val deleted: Boolean,
    val mediaRef: String,
    val video: Boolean,
    val expiring: Boolean,
    val viewed: Boolean,
    val audio: String,
    /** "sender,receiver" reaction ids, 0 = none. */
    val reacts: String,
    /** "lat,lng" */
    val location: String,
)

/** The site's eight reactions, by id. */
val reactions = listOf(1 to "🔥", 2 to "🍆", 3 to "💦", 4 to "👅", 5 to "🤤", 6 to "😱", 7 to "🍑", 8 to "👍")

fun myReaction(reacts: String, ownMessage: Boolean): Int =
    reacts.split(',').getOrNull(if (ownMessage) 0 else 1)?.toIntOrNull() ?: 0

class MessagePage(val messages: List<Message>, val hasMore: Boolean, val presence: Presence)

/** Socket event types (`notificationsUpdated.type`). */
object Event {
    const val MESSAGE = "chat_message_sent"
    const val FLASH = "flash_sent"
    const val DELETED = "chat_message_deleted"
    const val READ = "chat_read"
    const val WRITING = "chat_writing"
    const val SHORT_READ = "chat_short_read"
    const val REACT = "chat_new_react"
    const val VISIT = "visit"
    const val COMMENT = "comment_sent"
    const val VIDEO_COMMENT = "video_comment_sent"
}

/** reacts: the new reacts string of [postId] for [Event.REACT]. */
data class ChatEvent(val type: String, val userUid: String, val lastMessageId: Long, val postId: String, val reacts: String)

class Unread(val chat: Int, val visits: Int, val byConversation: Map<String, Int>, val comments: Int, val videoComments: Int)

interface Chat {
    val myUid: String
    val events: Flow<ChatEvent>
    /** Members whose chat was changed from here (a message, a flash, a removal): no event tells of those. */
    val touched: Flow<String>
    val connected: Flow<Boolean>
    /** [name]: only the conversations with members so named, a fraction of the whole list. */
    suspend fun heads(name: String = ""): List<ConversationHead>
    suspend fun cards(heads: List<ConversationHead>): List<Conversation>
    suspend fun base(conversationUid: String): MessagePage
    suspend fun previous(conversationUid: String, oldest: Message): MessagePage
    suspend fun newer(conversationUid: String, newest: Message): List<Message>
    suspend fun send(conversationUid: String, userUid: String, text: String, replyTo: Message?)
    suspend fun sendMedia(conversationUid: String, userUid: String, mediaUids: List<String>, expiring: Boolean)
    suspend fun mediaUrl(conversationUid: String, userUid: String, message: Message): String
    /** Tells the sender a view-once item was opened. */
    suspend fun markViewed(userUid: String, message: Message)
    suspend fun delete(conversationUid: String, userUid: String, message: Message)
    suspend fun archive(conversationUid: String)
    suspend fun openWith(userUid: String): String
    /** active = false: a background check, not counted as activity. */
    suspend fun unread(active: Boolean): Unread
    /** reactId 0 takes the reaction back; returns the new reacts string. */
    suspend fun react(conversationUid: String, userUid: String, message: Message, reactId: Int): String
    suspend fun translate(conversationUid: String, message: Message, self: Boolean): String
    /** Quick replies, id to text. */
    suspend fun predefined(): List<Pair<String, String>>
    suspend fun usePredefined(id: String, userUid: String): String
    suspend fun sendLocation(conversationUid: String, userUid: String, lat: Double, lng: Double)
    suspend fun sendAudio(conversationUid: String, userUid: String, file: File)
    suspend fun typing(userUid: String)
    suspend fun markRead(userUid: String, lastMessageId: Long)
}