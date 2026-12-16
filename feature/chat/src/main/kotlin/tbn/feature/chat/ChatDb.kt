package tbn.feature.chat

import android.content.Context
import androidx.room.AutoMigration
import androidx.room.Dao
import androidx.room.Database
import androidx.room.Entity
import androidx.room.Index
import androidx.room.MapColumn
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.Transaction
import androidx.room.Upsert
import kotlinx.coroutines.flow.Flow
import tbn.core.Conversation
import tbn.core.ConversationHead
import tbn.core.Message
import tbn.design.smileysAsText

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
    val flash: Boolean,
    val lastSeen: Long = 0,
)

/** A chat partner's city from their member card ("" without one), and when it was read. Apart, like [OpenedEntity]. */
@Entity
data class PlaceEntity(@PrimaryKey val userUid: String, val city: String, val at: Long)

/** Kept apart so server upserts of the conversation row do not reset it. */
@Entity
data class OpenedEntity(@PrimaryKey val uid: String, val at: Long)

// By id for paging (what the site pages by), by date for showing (ids do not always follow time).
@Entity(indices = [Index("conversationUid", "id"), Index("conversationUid", "date")])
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
    val audio: String,
    val reacts: String,
    val location: String,
)

/** What a message is when it is not plain text: one wording for the thread, the notifications and the peek; "" for text. */
fun MessageEntity.kind() = when {
    deleted -> "Message deleted"
    audio.isNotEmpty() -> VOICE_MESSAGE
    location.isNotEmpty() -> "Location"
    expiring -> "View once"
    mediaRef.isNotEmpty() -> if (video) "Video" else "Photo"
    else -> ""
}

const val VOICE_MESSAGE = "Voice message"

/** One line for notifications and descriptions: what the message is, or its text with smileys as emoji. */
fun MessageEntity.summary() = kind().ifEmpty { text.smileysAsText() }

fun Conversation.toEntity() = ConversationEntity(uid, userUid, name, age, avatar, preview, lastMessageUid, lastDate, unread, online, lastFromMe, lastRead, flash, lastSeen)
fun Message.toEntity() = MessageEntity(postId, id, conversationUid, senderUid, date, text, type, read, photoUrl, quote, deleted, mediaRef, video, expiring, viewed, audio, reacts, location)
fun MessageEntity.toMessage() = Message(id, conversationUid, senderUid, date, text, type, read, postId, photoUrl, quote, deleted, mediaRef, video, expiring, viewed, audio, reacts, location)

@Dao
interface ChatDao {
    @Query("SELECT * FROM ConversationEntity ORDER BY lastDate DESC")
    fun conversations(): Flow<List<ConversationEntity>>

    @Query("SELECT * FROM ConversationEntity WHERE uid = :uid")
    fun conversationFlow(uid: String): Flow<ConversationEntity?>

    // A row without a preview counts as changed, so its card is read again (a smiley-only message once read as blank).
    @Query("SELECT uid, CASE WHEN preview = '' THEN '' ELSE lastMessageUid END AS lastMessageUid FROM ConversationEntity")
    suspend fun lastMessageUids(): Map<@MapColumn("uid") String, @MapColumn("lastMessageUid") String>

    @Query("SELECT * FROM ConversationEntity WHERE uid = :uid")
    suspend fun conversation(uid: String): ConversationEntity?

    @Query("SELECT * FROM ConversationEntity WHERE userUid = :userUid")
    suspend fun conversationWith(userUid: String): ConversationEntity?

    @Upsert
    suspend fun upsertConversations(c: List<ConversationEntity>)

    @Query("UPDATE ConversationEntity SET unread = :unread, online = :online, lastDate = :lastDate WHERE uid = :uid AND (unread != :unread OR online != :online OR lastDate != :lastDate)")
    suspend fun updateHead(uid: String, unread: Int, online: Boolean, lastDate: Long)

    /** One transaction, one observer update. */
    @Transaction
    suspend fun updateHeads(heads: List<ConversationHead>) = heads.forEach { updateHead(it.uid, it.unread, it.online, it.lastDate) }

    @Query("SELECT uid FROM ConversationEntity")
    suspend fun uids(): List<String>

    @Query("DELETE FROM ConversationEntity WHERE uid = :uid")
    suspend fun deleteConversationRow(uid: String)

    @Query("DELETE FROM MessageEntity WHERE conversationUid = :uid")
    suspend fun deleteMessages(uid: String)

    @Query("DELETE FROM OpenedEntity WHERE uid = :uid")
    suspend fun deleteOpened(uid: String)

    @Transaction
    suspend fun deleteConversation(uid: String) {
        deleteConversationRow(uid)
        deleteMessages(uid)
        deleteOpened(uid)
    }

    /** Drops conversations the server no longer lists. */
    @Transaction
    // The difference is taken in Kotlin: NOT IN (:keep) binds one variable each and fails past 999 on Android 10 and older.
    suspend fun keepOnly(keep: List<String>) = (uids() - keep.toSet()).forEach { deleteConversation(it) }

    @Query("UPDATE ConversationEntity SET unread = 0 WHERE uid = :uid")
    suspend fun clearUnread(uid: String)

    @Query("UPDATE ConversationEntity SET lastRead = 1 WHERE uid = :uid")
    suspend fun markListRead(uid: String)

    @Upsert
    suspend fun opened(o: OpenedEntity)

    @Query("SELECT * FROM PlaceEntity")
    suspend fun places(): List<PlaceEntity>

    @Upsert
    suspend fun upsertPlaces(p: List<PlaceEntity>)

    /** Drops cached messages of threads not opened since [before]; the conversation list stays. */
    @Query("DELETE FROM MessageEntity WHERE conversationUid NOT IN (SELECT uid FROM OpenedEntity WHERE at >= :before)")
    suspend fun pruneMessages(before: Long)

    // Shown by time: ids do not always grow with it (some threads run backwards by id), which put them upside down.
    // newest/oldest stay by id: they are what the site pages from.
    @Query("SELECT * FROM MessageEntity WHERE conversationUid = :uid ORDER BY date DESC, id DESC LIMIT :limit")
    fun messages(uid: String, limit: Int): Flow<List<MessageEntity>>

    @Query("SELECT * FROM MessageEntity WHERE conversationUid = :uid AND mediaRef != '' AND deleted = 0 ORDER BY date DESC, id DESC")
    suspend fun media(uid: String): List<MessageEntity>

    @Query("SELECT COUNT(*) FROM MessageEntity WHERE conversationUid = :uid")
    suspend fun count(uid: String): Int

    @Query("SELECT * FROM MessageEntity WHERE conversationUid = :uid ORDER BY id DESC LIMIT 1")
    suspend fun newest(uid: String): MessageEntity?

    @Query("SELECT * FROM MessageEntity WHERE conversationUid = :uid ORDER BY id ASC LIMIT 1")
    suspend fun oldest(uid: String): MessageEntity?

    @Query("SELECT * FROM MessageEntity WHERE postId = :postId LIMIT 1")
    suspend fun message(postId: String): MessageEntity?

    @Query("DELETE FROM MessageEntity WHERE conversationUid = :uid AND date < :date")
    suspend fun deleteOlder(uid: String, date: Long)

    @Query("SELECT postId FROM MessageEntity WHERE postId IN (:postIds) AND viewed = 1")
    suspend fun viewedAmong(postIds: List<String>): List<String>

    @Upsert
    suspend fun upsertRaw(m: List<MessageEntity>)

    /** Server copies never lower a local "viewed". */
    @Transaction
    suspend fun upsertMessages(m: List<MessageEntity>) {
        val viewed = viewedAmong(m.map { it.postId }).toSet()
        upsertRaw(m.map { if (it.postId in viewed) it.copy(viewed = true) else it })
    }

    @Query("UPDATE MessageEntity SET read = 1 WHERE conversationUid = :uid AND senderUid = :sender AND id <= :upTo")
    suspend fun markRead(uid: String, sender: String, upTo: Long)

    @Query("UPDATE MessageEntity SET viewed = 1 WHERE postId = :postId")
    suspend fun markViewed(postId: String)

    @Query("UPDATE MessageEntity SET deleted = 1 WHERE postId = :postId")
    suspend fun setDeleted(postId: String)

    @Query("UPDATE MessageEntity SET reacts = :reacts WHERE postId = :postId")
    suspend fun setReacts(postId: String, reacts: String)
}

/**
 * The chat cache, which is also the chat list at a cold start. Its schema is exported to `schemas/` (kept in git), and
 * each new version declares how it migrates (an `AutoMigration`, or a `Migration` where columns are renamed), so an
 * update keeps the cache. Versions before 9 had no exported schema: they alone are dropped, once.
 */
@Database(
    entities = [ConversationEntity::class, MessageEntity::class, OpenedEntity::class, PlaceEntity::class], version = 10, exportSchema = true,
    autoMigrations = [AutoMigration(from = 9, to = 10)],
)
abstract class ChatDb : RoomDatabase() {
    abstract fun dao(): ChatDao

    companion object {
        const val NAME = "chat.db"

        @Volatile
        private var db: ChatDb? = null

        fun get(context: Context) = db ?: synchronized(this) {
            db ?: Room.databaseBuilder(context.applicationContext, ChatDb::class.java, NAME)
                .fallbackToDestructiveMigrationFrom(true, 1, 2, 3, 4, 5, 6, 7, 8)
                .build().also { db = it }
        }
    }
}