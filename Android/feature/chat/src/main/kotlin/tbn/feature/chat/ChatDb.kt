package tbn.feature.chat

import android.content.Context
import androidx.room.AutoMigration
import androidx.room.Dao
import androidx.room.Database
import androidx.room.Embedded
import androidx.room.Entity
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.Transaction
import androidx.room.Upsert
import kotlinx.coroutines.flow.Flow
import tbn.core.Social
import tbn.core.Conversation
import tbn.core.ConversationHead
import tbn.core.Message
import tbn.design.smileysAsText

/** A chat partner's city from their member card ("" without one), and when it was read. Apart, like [OpenedEntity]. */
@Entity
data class PlaceEntity(@PrimaryKey val userUid: String, val city: String, val at: Long)

/** A member's linked account, from their profile page when it was opened. */
@Entity(primaryKeys = ["userUid", "network"])
data class SocialEntity(val userUid: String, @Embedded val social: Social)

/** Kept apart so server upserts of the conversation row do not reset it. */
@Entity
data class OpenedEntity(@PrimaryKey val uid: String, val at: Long)

/** A written message on its way, kept until the site has it: neither a closed chat nor the end of the app loses it. [since]: see [Pending]. */
@Entity
data class Unsent(@PrimaryKey val id: Long, val uid: String, val text: String, val replyTo: String, val since: Long, val at: Long)

/** What a message is when it is not plain text: one wording for the thread, the notifications and the peek; "" for text. */
fun Message.kind() = when {
    deleted -> "Message deleted"
    audio.isNotEmpty() -> VOICE_MESSAGE
    location.isNotEmpty() -> "Location"
    expiring -> if (video) "View-once video" else "View-once photo"
    mediaRef.isNotEmpty() -> if (video) "Video" else "Photo"
    else -> ""
}

const val VOICE_MESSAGE = "Voice message"

/** One line for notifications and descriptions: what the message is, or its text with smileys as emoji. */
fun Message.summary() = kind().ifEmpty { text.smileysAsText() }

@Dao
interface ChatDao {
    /** The list; a chat opened but never written in is not in it. */
    @Query("SELECT * FROM ConversationEntity WHERE lastMessageUid != '' ORDER BY lastDate DESC")
    fun conversations(): Flow<List<Conversation>>

    @Query("SELECT * FROM ConversationEntity WHERE uid = :uid")
    fun conversationFlow(uid: String): Flow<Conversation?>

    @Query("SELECT * FROM ConversationEntity")
    suspend fun all(): List<Conversation>

    @Query("SELECT COALESCE(SUM(unread), 0) FROM ConversationEntity")
    fun unreadTotal(): Flow<Int>

    @Query("SELECT * FROM ConversationEntity WHERE uid = :uid")
    suspend fun conversation(uid: String): Conversation?

    @Query("SELECT * FROM ConversationEntity WHERE userUid = :userUid")
    suspend fun conversationWith(userUid: String): Conversation?

    @Upsert
    suspend fun upsertConversations(c: List<Conversation>)

    @Query("UPDATE ConversationEntity SET unread = :unread, online = :online, lastDate = :lastDate, lastSeen = :lastSeen, rank = :rank WHERE uid = :uid AND (unread != :unread OR online != :online OR lastDate != :lastDate OR lastSeen != :lastSeen OR rank != :rank)")
    suspend fun updateHead(uid: String, unread: Int, online: Boolean, lastDate: Long, lastSeen: Long, rank: Int)

    /** One transaction, one observer update. */
    @Transaction
    suspend fun updateHeads(heads: List<ConversationHead>) = heads.forEach { updateHead(it.uid, it.unread, it.online, it.lastDate, it.lastSeen, it.rank) }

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
        deleteUnsent(uid)
    }

    @Query("SELECT * FROM Unsent ORDER BY id")
    fun unsent(): Flow<List<Unsent>>

    @Upsert
    suspend fun keepUnsent(u: Unsent)

    @Query("DELETE FROM Unsent WHERE id = :id")
    suspend fun forgetUnsent(id: Long)

    @Query("DELETE FROM Unsent WHERE uid = :uid")
    suspend fun deleteUnsent(uid: String)

    @Transaction
    suspend fun deleteConversations(uids: Collection<String>) = uids.forEach { deleteConversation(it) }

    @Query("UPDATE ConversationEntity SET favorite = :on WHERE userUid = :userUid AND favorite != :on")
    suspend fun setFavorite(userUid: String, on: Boolean)

    // Every UPDATE matches only rows it changes: an unchanged write would still invalidate the table and re-run the open
    // thread's and the list's queries.
    @Query("UPDATE ConversationEntity SET unread = 0 WHERE uid = :uid AND unread != 0")
    suspend fun clearUnread(uid: String)

    @Query("UPDATE ConversationEntity SET lastRead = 1 WHERE userUid = :userUid AND lastRead = 0")
    suspend fun markListRead(userUid: String)

    @Upsert
    suspend fun opened(o: OpenedEntity)

    @Query("SELECT * FROM PlaceEntity")
    suspend fun places(): List<PlaceEntity>

    @Upsert
    suspend fun upsertPlaces(p: List<PlaceEntity>)

    @Query("SELECT * FROM SocialEntity")
    fun socials(): Flow<List<SocialEntity>>

    @Query("DELETE FROM SocialEntity WHERE userUid = :userUid")
    suspend fun forgetSocials(userUid: String)

    @Upsert
    suspend fun upsertSocials(s: List<SocialEntity>)

    @Transaction
    suspend fun keepSocials(userUid: String, socials: List<Social>) {
        forgetSocials(userUid)
        upsertSocials(socials.map { SocialEntity(userUid, it) })
    }

    /** Drops cached messages of threads not opened since [before]; the conversation list stays. */
    @Query("DELETE FROM MessageEntity WHERE conversationUid NOT IN (SELECT uid FROM OpenedEntity WHERE at >= :before)")
    suspend fun pruneMessages(before: Long)

    // Shown by time: ids do not always grow with it (some threads run backwards by id), which put them upside down.
    // newest/oldest stay by id: they are what the site pages from.
    @Query("SELECT * FROM MessageEntity WHERE conversationUid = :uid ORDER BY date DESC, id DESC LIMIT :limit")
    fun messages(uid: String, limit: Int): Flow<List<Message>>

    @Query("SELECT * FROM MessageEntity WHERE conversationUid = :uid AND mediaRef != '' AND deleted = 0 ORDER BY date DESC, id DESC")
    fun media(uid: String): Flow<List<Message>>

    @Query("SELECT COUNT(*) FROM MessageEntity WHERE conversationUid = :uid")
    suspend fun count(uid: String): Int

    @Query("SELECT MAX(date) FROM MessageEntity WHERE conversationUid = :uid")
    suspend fun newestDate(uid: String): Long?

    @Query("SELECT * FROM MessageEntity WHERE conversationUid = :uid ORDER BY id DESC LIMIT 1")
    suspend fun newest(uid: String): Message?

    @Query("SELECT * FROM MessageEntity WHERE conversationUid = :uid AND senderUid = :sender ORDER BY date DESC, id DESC LIMIT 1")
    suspend fun newestBy(uid: String, sender: String): Message?

    @Query("SELECT * FROM MessageEntity WHERE conversationUid = :uid ORDER BY id ASC LIMIT 1")
    suspend fun oldest(uid: String): Message?

    @Query("SELECT * FROM MessageEntity WHERE postId = :postId LIMIT 1")
    suspend fun message(postId: String): Message?

    @Query("DELETE FROM MessageEntity WHERE conversationUid = :uid AND date < :date")
    suspend fun deleteOlder(uid: String, date: Long)

    /** Threads kept with censored pictures (one to view once always is): read again whole on opening. */
    @Query("DELETE FROM MessageEntity WHERE conversationUid IN (SELECT conversationUid FROM MessageEntity WHERE photoUrl LIKE '%/censored.%' AND expiring = 0)")
    suspend fun deleteCensored()

    @Query("SELECT postId FROM MessageEntity WHERE postId IN (:postIds) AND viewed = 1")
    suspend fun viewedAmong(postIds: List<String>): List<String>

    @Upsert
    suspend fun upsertRaw(m: List<Message>)

    /** Server copies never lower a local "viewed". */
    @Transaction
    suspend fun upsertMessages(m: List<Message>) {
        val viewed = viewedAmong(m.map { it.postId }).toSet()
        upsertRaw(m.map { if (it.postId in viewed) it.copy(viewed = true) else it })
    }

    @Query("UPDATE MessageEntity SET read = 1, readAt = :at WHERE conversationUid = :uid AND senderUid = :sender AND id <= :upTo AND read = 0")
    suspend fun markRead(uid: String, sender: String, upTo: Long, at: Long)

    @Query("UPDATE MessageEntity SET viewed = 1 WHERE postId = :postId AND viewed = 0")
    suspend fun markViewed(postId: String)

    @Query("UPDATE MessageEntity SET deleted = 1 WHERE postId = :postId AND deleted = 0")
    suspend fun setDeleted(postId: String)

    @Query("UPDATE MessageEntity SET reacts = :reacts WHERE postId = :postId AND reacts != :reacts")
    suspend fun setReacts(postId: String, reacts: String)
}

/**
 * The chat cache, which is also the chat list at a cold start. Its schema is exported to `schemas/` (kept in git), and
 * each new version declares how it migrates (an `AutoMigration`, or a `Migration` where columns are renamed), so an
 * update keeps the cache. Versions before 9 had no exported schema: they alone are dropped, once.
 */
@Database(
    entities = [Conversation::class, Message::class, OpenedEntity::class, PlaceEntity::class, SocialEntity::class, Unsent::class], version = 13, exportSchema = true,
    autoMigrations = [AutoMigration(from = 9, to = 10), AutoMigration(from = 10, to = 11), AutoMigration(from = 11, to = 12), AutoMigration(from = 12, to = 13)],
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