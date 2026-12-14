package tbn.feature.chat

import android.content.Context
import androidx.room.Dao
import androidx.room.Database
import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.Room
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
)

@Entity(indices = [Index("conversationUid", "id")])
data class MessageEntity(
    @PrimaryKey val id: Long,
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

fun Conversation.entity() = ConversationEntity(uid, userUid, name, age, avatar, preview, lastMessageUid, lastDate, unread, online)
fun Message.entity() = MessageEntity(id, conversationUid, senderUid, date, text, type, read, postId, photoUrl, quote, deleted)
fun MessageEntity.core() = Message(id, conversationUid, senderUid, date, text, type, read, postId, photoUrl, quote, deleted)

@Dao
interface ChatDao {
    @Query("DELETE FROM ConversationEntity WHERE uid = :uid")
    suspend fun deleteConversation(uid: String)

    @Query("SELECT * FROM ConversationEntity ORDER BY lastDate DESC")
    fun conversations(): Flow<List<ConversationEntity>>

    @Query("SELECT uid, lastMessageUid FROM ConversationEntity")
    suspend fun lastMessageUids(): Map<@androidx.room.MapColumn("uid") String, @androidx.room.MapColumn("lastMessageUid") String>

    @Query("SELECT * FROM ConversationEntity WHERE uid = :uid")
    suspend fun conversation(uid: String): ConversationEntity

    @Query("SELECT * FROM ConversationEntity WHERE userUid = :userUid")
    suspend fun conversationWith(userUid: String): ConversationEntity?

    @Upsert
    suspend fun upsertConversations(c: List<ConversationEntity>)

    @Query("UPDATE ConversationEntity SET unread = :unread, online = :online, lastDate = :lastDate WHERE uid = :uid")
    suspend fun updateHead(uid: String, unread: Int, online: Boolean, lastDate: Long)

    @Query("SELECT * FROM MessageEntity WHERE conversationUid = :uid ORDER BY id DESC")
    fun messages(uid: String): Flow<List<MessageEntity>>

    @Upsert
    suspend fun upsertMessages(m: List<MessageEntity>)

    @Query("UPDATE MessageEntity SET read = 1 WHERE conversationUid = :uid AND senderUid = :sender AND id <= :upTo")
    suspend fun markRead(uid: String, sender: String, upTo: Long)
}

@Database(entities = [ConversationEntity::class, MessageEntity::class], version = 2, exportSchema = false)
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
