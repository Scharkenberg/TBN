package tbn.core

import kotlinx.coroutines.flow.Flow

data class ConversationHead(
    val uid: String,
    val userUid: String,
    val lastMessageUid: String,
    val lastSenderUid: String,
    val lastDate: Long,
    val unread: Int,
    val online: Boolean,
)

data class Conversation(
    val uid: String,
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
)

data class Message(
    val id: Long,
    val conversationUid: String,
    val senderUid: String,
    val date: Long,
    val text: String,
    val type: String,
    val read: Boolean,
    val postId: String,
    val photoUrl: String,
    val quote: String,
    val deleted: Boolean,
    val mediaRef: String,
    val video: Boolean,
    val expiring: Boolean,
    val viewed: Boolean,
    val audio: String = "",
)

class Thread(val messages: List<Message>, val hasMore: Boolean, val presence: Presence)

data class ChatEvent(val type: String, val userUid: String, val lastMessageId: Long, val postId: String)

class Counters(val chat: Int, val visits: Int, val unread: Map<String, Int>, val comments: Int = 0, val videoComments: Int = 0)

interface Chat {
    val myUid: String
    suspend fun heads(): List<ConversationHead>
    suspend fun cards(heads: List<ConversationHead>): List<Conversation>
    suspend fun base(conversationUid: String): Thread
    suspend fun previous(conversationUid: String, oldest: Message): Thread
    suspend fun newer(conversationUid: String, newest: Message): List<Message>
    suspend fun send(conversationUid: String, userUid: String, text: String, replyTo: Message?)
    suspend fun sendMedia(conversationUid: String, userUid: String, mediaUids: List<String>, expiring: Boolean)
    suspend fun mediaUrl(conversationUid: String, userUid: String, message: Message): String
    suspend fun delete(conversationUid: String, userUid: String, message: Message)
    suspend fun archive(conversationUid: String)
    suspend fun openWith(userUid: String): String
    /** active = the user is looking at the app; background callers pass false so the site does not see activity. */
    suspend fun counters(active: Boolean): Counters
    suspend fun typing(userUid: String)
    suspend fun markRead(userUid: String, lastMessageId: Long)
    fun notifications(): Flow<ChatEvent>
    val connected: Flow<Boolean>
}
