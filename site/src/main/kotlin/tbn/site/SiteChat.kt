package tbn.site

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.jsoup.Jsoup
import tbn.core.Chat
import tbn.core.Conversation
import tbn.core.ConversationHead
import tbn.core.Counters
import tbn.core.Message
import tbn.core.Thread
import java.util.Calendar
import java.util.TimeZone

private val paris = TimeZone.getTimeZone("Europe/Paris")

fun serverTime(s: String): Long = Calendar.getInstance(paris).run {
    clear()
    set(s.substring(0, 4).toInt(), s.substring(5, 7).toInt() - 1, s.substring(8, 10).toInt(),
        s.substring(11, 13).toInt(), s.substring(14, 16).toInt(), s.substring(17, 19).toInt())
    timeInMillis
}

class SiteChat(private val s: Session, private val socket: Socket) : Chat {
    override val myUid get() = s.myUid

    @Serializable
    private class Head(
        val uid: String, val other_user_uid: String, val lastMessageUid: String, val lastMessageSenderUid: String,
        val lastMessageDate: String, val notifications: Int, val is_online: Int,
    )

    @Serializable
    private class Card(val uid: String, val html: String)

    @Serializable
    private class Msg(
        val id: Long, val user_uid: String, val date: String, val message: String, val type: String, val read: Int,
        val post_id: String, val photo_url: String = "", val deleted: Int = 0,
    )

    @Serializable
    private class Messages(val messages_list: List<Msg>, val haveMoreMessage: Int = 0)

    @Serializable
    private class StatusConv(val uid: String, val notifications: Int)

    @Serializable
    private class Status(val total_notify: Int, val chat_notify_total: Int, val conversations: List<StatusConv>)

    override suspend fun heads(): List<ConversationHead> =
        s.decode<List<Head>>(s.post("api/chat/get_conversations", "action" to "get_conversations", "order" to "date", "keyword" to "").getValue("conversations"))
            .map { ConversationHead(it.uid, it.other_user_uid, it.lastMessageUid, it.lastMessageSenderUid, serverTime(it.lastMessageDate), it.notifications, it.is_online == 1) }

    override suspend fun cards(heads: List<ConversationHead>): List<Conversation> = heads.chunked(30).flatMap { batch ->
        val byUid = batch.associateBy { it.uid }
        val cards = s.decode<List<Card>>(
            s.post(
                "api/chat/get_conversations_cards",
                "action" to "get_conversations_cards",
                "uids" to batch.map { it.uid },
                "users_uids" to batch.map { it.userUid },
                "messages_uids" to batch.map { it.lastMessageUid },
                "notifications" to batch.map { it.unread },
                "sender_uids" to batch.map { it.lastSenderUid },
            ).getValue("cards")
        )
        cards.map { card ->
            val h = byUid.getValue(card.uid)
            val e = Jsoup.parseBodyFragment(card.html).selectFirst(".di_card")!!
            Conversation(
                uid = h.uid,
                userUid = h.userUid,
                name = e.select(".pseudo").text(),
                age = e.select(".age").text(),
                avatar = backgroundUrl(e.select(".dic_avatar").attr("style")),
                preview = e.selectFirst(".dic_message")!!.apply { select(".dic_read_infos").remove() }.text(),
                lastMessageUid = h.lastMessageUid,
                lastDate = h.lastDate,
                unread = h.unread,
                online = h.online,
            )
        }
    }

    private fun Msg.toMessage(conversationUid: String): Message {
        val body = Jsoup.parseBodyFragment(message.replace(Regex("\\[(photo|short|audio):[^\\]]*]"), "")).body()
        val quote = body.select("q").text()
        body.select("q").remove()
        return Message(id, conversationUid, user_uid, serverTime(date), body.text(), type, read == 1, post_id, photo_url, quote, deleted == 1)
    }

    private fun Messages.toThread(uid: String) = Thread(messages_list.map { it.toMessage(uid) }, haveMoreMessage == 1)

    override suspend fun base(conversationUid: String) =
        s.decode<Messages>(s.post("api/chat/load_base_messages", "uid" to conversationUid, "base" to 1)).toThread(conversationUid)

    override suspend fun previous(conversationUid: String, oldest: Message) =
        s.decode<Messages>(
            s.post("api/chat/load_previous_messages", "uid" to conversationUid, "previous" to 1, "last_message_id" to oldest.id, "last_message_post_id" to "")
        ).toThread(conversationUid)

    override suspend fun newer(conversationUid: String, newest: Message) =
        s.decode<Messages>(s.post("api/chat/load_new_messages", "uid" to conversationUid, "new" to 1, "last_message_id" to newest.id))
            .messages_list.map { it.toMessage(conversationUid) }

    override suspend fun send(conversationUid: String, userUid: String, text: String, replyTo: Message?) {
        val message = if (replyTo == null) text else "[q=${replyTo.postId}]$text"
        val r = s.post("api/chat/send_message", "uid" to conversationUid, "message" to message, "type" to "text", "post_id" to 0)
        check(r.str("complete") == "1") { "send: ${r["errors_list"]}" }
        socket.notify(userUid, "chat_message_sent")
    }

    override suspend fun delete(conversationUid: String, userUid: String, message: Message) {
        val uri = message.photoUrl.substringAfter("chat-photo/").substringBefore('/').replaceFirst('_', '/')
        val r = s.post("api/chat/delete_message", "post_id" to message.postId, "uid" to conversationUid, "uri" to if (message.photoUrl.isEmpty()) "" else uri)
        check(r.str("complete") == "1") { "delete: $r" }
        socket.notify(userUid, "chat_message_deleted")
    }

    override suspend fun archive(conversationUid: String) {
        val r = s.post("actions.php", "action" to "conversation_archive", "uid" to conversationUid)
        check(r.str("complete") == "1") { "archive: $r" }
    }

    override suspend fun openWith(userUid: String): String =
        Jsoup.parse(s.getAsync("version5/chat_conversation.php?overlay&vars=0|$userUid")).selectFirst("form.chat_conversation_form")!!.attr("data-uid")

    override suspend fun counters(): Counters {
        val st = s.decode<Status>(
            s.post("api/users/update_status", "action" to "u_up3", "date" to 0, "first" to true, "user_uid" to s.myUid, "get_al" to "", "inactif" to 0)
        )
        return Counters(st.total_notify, st.chat_notify_total, st.conversations.associate { it.uid to it.notifications })
    }

    override suspend fun typing(userUid: String) = socket.notify(userUid, "chat_writing")

    override suspend fun markRead(userUid: String, lastMessageId: Long) =
        socket.notify(userUid, "chat_read", buildJsonObject { put("last_message_id", lastMessageId) })

    override fun notifications() = socket.events
}
