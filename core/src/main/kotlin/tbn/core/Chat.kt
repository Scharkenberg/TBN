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
)

class Thread(val messages: List<Message>, val hasMore: Boolean)

data class ChatEvent(val type: String, val userUid: String, val lastMessageId: Long)

class Counters(val total: Int, val chat: Int, val unread: Map<String, Int>)

interface Chat {
    val myUid: String
    suspend fun heads(): List<ConversationHead>
    suspend fun cards(heads: List<ConversationHead>): List<Conversation>
    suspend fun base(conversationUid: String): Thread
    suspend fun previous(conversationUid: String, oldest: Message): Thread
    suspend fun newer(conversationUid: String, newest: Message): List<Message>
    suspend fun send(conversationUid: String, userUid: String, text: String, replyTo: Message?)
    suspend fun delete(conversationUid: String, userUid: String, message: Message)
    suspend fun archive(conversationUid: String)
    suspend fun openWith(userUid: String): String
    suspend fun counters(): Counters
    suspend fun typing(userUid: String)
    suspend fun markRead(userUid: String, lastMessageId: Long)
    fun notifications(): Flow<ChatEvent>
}
