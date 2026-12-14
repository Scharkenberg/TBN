package tbn.site

import org.jsoup.parser.Parser
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import org.jsoup.Jsoup
import tbn.core.Chat
import tbn.core.Conversation
import tbn.core.ConversationHead
import tbn.core.Counters
import tbn.core.Message
import tbn.core.Presence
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

private val positionMarkup = Regex("\\[position:([\\w.\\-]+),([\\w.\\-]+)\\s*]")

private val mediaMarkup = Regex("\\[(photo|short|video|shortVideo):([\\w.\\-]+)\\s*\\|([\\w.\\-]+)\\s*]")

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
        val post_id: String, val photo_url: String = "", val deleted: Int = 0, val status: String = "", val reacts: String = "",
    )

    @Serializable
    private class Messages(val messages_list: List<Msg>, val haveMoreMessage: Int = 0, val other_user_status: String = "")

    @Serializable
    private class StatusConv(val uid: String, val notifications: Int)

    @Serializable
    private class Status(val visits_notify: Int, val chat_notify_total: Int, val conversations: List<StatusConv>, val comments_notify: Int = 0, val videos_comments_notify: Int = 0, val dispo_now: Int = 0)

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
            val receipt = e.select(".dic_read_infos")
            Conversation(
                uid = h.uid,
                userUid = h.userUid,
                name = Parser.unescapeEntities(e.select(".pseudo").text(), false),
                age = e.select(".age").text(),
                avatar = backgroundUrl(e.select(".dic_avatar").attr("style")),
                preview = Parser.unescapeEntities(e.selectFirst(".dic_message")!!.apply { select(".dic_read_infos").remove() }.text(), false),
                lastMessageUid = h.lastMessageUid,
                lastDate = h.lastDate,
                unread = h.unread,
                online = h.online,
                lastFromMe = h.lastSenderUid == s.myUid,
                lastRead = receipt.isNotEmpty() && !receipt.hasClass("not_read"),
                flash = e.select(".dic_message .m_type_flash").isNotEmpty(),
            )
        }
    }

    private fun Msg.toMessage(conversationUid: String): Message {
        val media = mediaMarkup.find(message)
        val position = positionMarkup.find(message)
        val body = Jsoup.parseBodyFragment(message.replace(mediaMarkup, "").replace(positionMarkup, "").replace(Regex("\\[audio:[^\\]]*]"), "")).body()
        val quote = body.select("q").text()
        body.select("q").remove()
        val kind = media?.groupValues?.get(1).orEmpty()
        return Message(
            id, conversationUid, user_uid, serverTime(date), body.text(), type, read == 1, post_id, photo_url, quote, deleted == 1,
            mediaRef = media?.let { "${it.groupValues[2]}|${it.groupValues[3]}" }.orEmpty(),
            video = kind.endsWith("ideo"),
            expiring = kind.startsWith("short"),
            viewed = status == "read",
            audio = Regex("\\[audio:[^|\\]]*\\|([\\w.\\-]+)\\s*]").find(message)?.let { "https://www.theblowers.com/files/chat_audio_messages/${it.groupValues[1]}.mp3" }.orEmpty(),
            reacts = reacts.takeIf { it != "0,0" }.orEmpty(),
            position = position?.let { "${it.groupValues[1]},${it.groupValues[2]}" }.orEmpty(),
        )
    }

    private fun Messages.toThread(uid: String) = Thread(
        messages_list.map { it.toMessage(uid) }, haveMoreMessage == 1,
        when (other_user_status) {
            "online" -> Presence.Online
            "24h_online" -> Presence.Recent
            else -> Presence.Offline
        },
    )

    override suspend fun base(conversationUid: String) =
        s.decode<Messages>(s.post("api/chat/load_base_messages", "uid" to conversationUid, "base" to 1)).toThread(conversationUid)

    override suspend fun previous(conversationUid: String, oldest: Message) =
        s.decode<Messages>(
            s.post("api/chat/load_previous_messages", "uid" to conversationUid, "previous" to 1, "last_message_id" to oldest.id, "last_message_post_id" to oldest.postId)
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

    override suspend fun sendMedia(conversationUid: String, userUid: String, mediaUids: List<String>, expiring: Boolean) {
        val r = s.post("api/chat/send_medias", "uid" to conversationUid, "isShorts" to if (expiring) 1 else 0, "medias" to mediaUids)
        check(r.str("complete") == "1") { "send media: $r" }
        socket.notify(userUid, "chat_message_sent")
    }

    override suspend fun mediaUrl(conversationUid: String, userUid: String, message: Message): String {
        val id = message.mediaRef.substringAfter('|')
        if (message.video) return videoSource(s, id)
        val fileUid = when {
            id.startsWith("9kojin7-") -> id.substringAfterLast('-')
            id.startsWith("mdm55555mdm") -> id.substringAfterLast('_')
            else -> id
        }
        val self = if (message.senderUid == s.myUid) 1 else 0
        val html = s.getAsync(
            "version5/popins/user_galerie.php?conversation_uid=$conversationUid&file_id=${message.postId}&files_uids=$fileUid" +
                "&shorts=${if (message.expiring) 1 else 0}&ids=${message.postId}&self=$self"
        )
        val url = Jsoup.parse(html).selectFirst("[data-post_id=${message.postId}][data-filePath]")!!.attr("data-filePath")
        if (message.expiring && self == 0) socket.notify(userUid, "chat_short_read", buildJsonObject { put("post_id", message.postId) })
        return url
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

    override suspend fun counters(active: Boolean): Counters {
        val st = s.decode<Status>(
            s.post("api/users/update_status", "action" to "u_up3", "date" to 0, "first" to false, "user_uid" to s.myUid, "get_al" to "", "inactif" to if (active) 0 else 1)
        )
        s.dispoNow = st.dispo_now == 1
        return Counters(st.chat_notify_total, st.visits_notify, st.conversations.associate { it.uid to it.notifications }, st.comments_notify, st.videos_comments_notify)
    }

    override suspend fun react(conversationUid: String, userUid: String, message: Message, reactId: Int): String {
        val r = s.post("actions.php", "action" to "chat_sendReact", "post_id" to message.postId, "react_id" to reactId, "conv_uid" to conversationUid)
        check(r.str("complete") == "1") { "react: $r" }
        val reacts = r["newReacts"]?.let { (it as? kotlinx.serialization.json.JsonPrimitive)?.content }.orEmpty()
        socket.notify(userUid, "chat_new_react", buildJsonObject {
            put("post_id", message.postId); put("react_id", reactId); put("conv_uid", conversationUid); put("newReacts", reacts)
            put("destination", if (message.senderUid == s.myUid) "self" else "other"); put("type", "message")
        })
        return reacts
    }

    override suspend fun translate(conversationUid: String, message: Message, self: Boolean): String {
        val r = s.post("actions.php", "action" to "translate", "post_id" to message.postId, "uid" to conversationUid, "mess" to message.text, "self" to if (self) 1 else 0)
        return r.str("translation")
    }

    override suspend fun predefined() = s.post("actions.php", "action" to "getPredefMessages").getValue("messages").jsonArray.map {
        val o = it.jsonObject
        o.str("id") to Jsoup.parseBodyFragment(o.str("texte")).text()
    }

    override suspend fun usePredefined(id: String, userUid: String): String =
        Jsoup.parseBodyFragment(s.post("actions.php", "action" to "usePredefMessage", "id" to id, "user_uid" to userUid).str("message_html")).text()

    override suspend fun sendPosition(conversationUid: String, userUid: String, lat: Double, lng: Double) {
        val r = s.post("api/chat/send_position", "uid" to conversationUid, "lat" to lat, "lng" to lng)
        check(r.str("complete") == "1") { "position: ${r["error_message"] ?: r}" }
        socket.notify(userUid, "chat_message_sent")
    }

    /** As the site's recorder: the file is the request body, then an [audio:conversation|file] message. */
    override suspend fun sendAudio(conversationUid: String, userUid: String, file: java.io.File) {
        val r = s.postBytes("api/chat/recordAudioMessage?uid=$conversationUid", file.readBytes(), "audio/mpeg")
        check(r.str("complete") == "1") { "audio: $r" }
        send(conversationUid, userUid, "[audio:$conversationUid|${r.str("file_uid")}]", null)
    }

    override suspend fun typing(userUid: String) = socket.notify(userUid, "chat_writing")

    override suspend fun markRead(userUid: String, lastMessageId: Long) =
        socket.notify(userUid, "chat_read", buildJsonObject { put("last_message_id", lastMessageId) })

    override fun notifications() = socket.events
    override val connected get() = socket.connected
}
