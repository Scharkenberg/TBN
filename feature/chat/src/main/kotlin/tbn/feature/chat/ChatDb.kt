package tbn.feature.chat

import android.content.Context
import androidx.room.Dao
import androidx.room.Database
import androidx.room.Entity
import androidx.room.Index
import androidx.room.MapColumn
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.Room
import androidx.room.Transaction
import androidx.room.RoomDatabase
import androidx.room.Upsert
import kotlinx.coroutines.flow.Flow
import tbn.core.Conversation
import tbn.core.Message

@Entity
data class ConversationEntity(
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
    val flash: Boolean = false,
)

/** When a thread was last opened; kept apart so server upserts of the conversation row do not reset it. */
@Entity
data class OpenedEntity(@PrimaryKey val uid: String, val at: Long)

@Entity(indices = [Index("conversationUid", "date")])
data class MessageEntity(
    @PrimaryKey val postId: String,
    val id: Long,
    val conversationUid: String,
    val senderUid: String,
    val date: Long,
    val text: String,
    val type: String,
    val read: Boolean,
    val photoUrl: String,
    val quote: String,
    val deleted: Boolean,
    val mediaRef: String,
    val video: Boolean,
    val expiring: Boolean,
    val viewed: Boolean,
    val audio: String = "",
    val reacts: String = "",
    val position: String = "",
)

fun Conversation.entity() = ConversationEntity(uid, userUid, name, age, avatar, preview, lastMessageUid, lastDate, unread, online, lastFromMe, lastRead, flash)
fun Message.entity() = MessageEntity(postId, id, conversationUid, senderUid, date, text, type, read, photoUrl, quote, deleted, mediaRef, video, expiring, viewed, audio, reacts, position)
fun MessageEntity.core() = Message(id, conversationUid, senderUid, date, text, type, read, postId, photoUrl, quote, deleted, mediaRef, video, expiring, viewed, audio, reacts, position)

@Dao
interface ChatDao {
    @Query("DELETE FROM ConversationEntity WHERE uid = :uid")
    suspend fun deleteConversation(uid: String)

    @Query("SELECT * FROM ConversationEntity ORDER BY lastDate DESC")
    fun conversations(): Flow<List<ConversationEntity>>

    @Query("SELECT uid, lastMessageUid FROM ConversationEntity")
    suspend fun lastMessageUids(): Map<@MapColumn("uid") String, @MapColumn("lastMessageUid") String>

    @Query("SELECT * FROM ConversationEntity WHERE uid = :uid")
    suspend fun conversation(uid: String): ConversationEntity?

    @Query("SELECT * FROM ConversationEntity WHERE userUid = :userUid")
    suspend fun conversationWith(userUid: String): ConversationEntity?

    @Upsert
    suspend fun upsertConversations(c: List<ConversationEntity>)

    @Query("UPDATE ConversationEntity SET unread = :unread, online = :online, lastDate = :lastDate WHERE uid = :uid AND (unread != :unread OR online != :online OR lastDate != :lastDate)")
    suspend fun updateHead(uid: String, unread: Int, online: Boolean, lastDate: Long)

    /** One transaction, so observers see a single change; rows whose values match are not written. */
    @Transaction
    suspend fun updateHeads(heads: List<tbn.core.ConversationHead>) = heads.forEach { updateHead(it.uid, it.unread, it.online, it.lastDate) }

    @Upsert
    suspend fun opened(o: OpenedEntity)

    /** Drops cached messages of threads not opened since [before]; the conversation list stays. */
    @Query("DELETE FROM MessageEntity WHERE conversationUid NOT IN (SELECT uid FROM OpenedEntity WHERE at >= :before)")
    suspend fun pruneMessages(before: Long)

    @Query("UPDATE ConversationEntity SET online = :online WHERE userUid = :userUid")
    suspend fun setOnline(userUid: String, online: Boolean)

    @Query("SELECT * FROM MessageEntity WHERE conversationUid = :uid ORDER BY date DESC, id DESC LIMIT :limit")
    fun messages(uid: String, limit: Int): Flow<List<MessageEntity>>

    @Upsert
    suspend fun upsertMessages(m: List<MessageEntity>)

    @Query("UPDATE MessageEntity SET read = 1 WHERE conversationUid = :uid AND senderUid = :sender AND id <= :upTo")
    suspend fun markRead(uid: String, sender: String, upTo: Long)

    @Query("UPDATE MessageEntity SET viewed = 1 WHERE postId = :postId")
    suspend fun markViewed(postId: String)
}

@Database(entities = [ConversationEntity::class, MessageEntity::class, OpenedEntity::class], version = 6, exportSchema = false)
abstract class ChatDb : RoomDatabase() {
    abstract fun dao(): ChatDao

    companion object {
        @Volatile
        private var db: ChatDb? = null

        fun get(context: Context) = db ?: synchronized(this) {
            db ?: Room.databaseBuilder(context.applicationContext, ChatDb::class.java, "chat.db").fallbackToDestructiveMigration(true).build().also { db = it }
        }
    }
}
