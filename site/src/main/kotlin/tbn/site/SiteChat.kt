package tbn.site

import java.io.File
import java.io.IOException
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.Serializable
import org.jsoup.Jsoup
import org.jsoup.select.Elements
import org.jsoup.nodes.TextNode
import tbn.core.Chat
import tbn.core.Conversation
import tbn.core.ConversationHead
import tbn.core.Event
import tbn.core.Message
import tbn.core.MessagePage
import tbn.core.Presence
import tbn.core.Unread

const val CARD_BATCH = 30

private val locationMarkup = Regex("\\[position:([\\w.\\-]+),([\\w.\\-]+)\\s*]")
private val mediaMarkup = Regex("\\[(photo|short|video|shortVideo):([\\w.\\-]+)\\s*\\|([\\w.\\-]+)\\s*]")
private val audioMarkup = Regex("\\[audio:[^|\\]]*\\|([\\w.\\-]+)\\s*]")
private val lineBreak = Regex("<br\\s*/?>")

private val quoteLabel = Regex("^(respond(ing)? to|repl(y|ying) to|answer(ing)? to|répon\\w* à|antwort auf)\\s*:\\s*", RegexOption.IGNORE_CASE)

private val videoKinds = setOf("video", "shortVideo")
private val onceKinds = setOf("short", "shortVideo")

class SiteChat(private val s: Session, private val socket: Socket, private val members: SiteMembers) : Chat {
    override val myUid get() = s.uid.value
    override val events get() = socket.events
    override val touched get() = socket.touched
    override val connected get() = socket.connected

    @Serializable
    private class Head(
        val uid: String, val other_user_uid: String, val lastMessageUid: String = "", val lastMessageSenderUid: String = "",
        val lastMessageDate: String = "", val notifications: Int = 0, val is_online: Int = 0, val last_connection: String = "",
    )

    @Serializable
    private class Card(val uid: String, val html: String)

    @Serializable
    private class Msg(
        val id: Long, val user_uid: String, val date: String, val message: String = "", val type: String = "", val read: Int = 0,
        val post_id: String = "", val photo_url: String = "", val deleted: Int = 0, val status: String = "", val reacts: String = "",
    )

    @Serializable
    private class Messages(val messages_list: List<Msg>, val haveMoreMessage: Int = 0, val other_user_status: String = "")

    @Serializable
    private class StatusConv(val uid: String, val notifications: Int = 0)

    @Serializable
    private class Status(
        val visits_notify: Int = 0, val chat_notify_total: Int = 0, val conversations: List<StatusConv> = emptyList(),
        val comments_notify: Int = 0, val videos_comments_notify: Int = 0,
    )

    override suspend fun heads(name: String): List<ConversationHead> = parsing {
        s.post("api/chat/get_conversations", "action" to "get_conversations", "order" to "date", "keyword" to name).getValue("conversations").decode<List<Head>>()
            .map {
                ConversationHead(
                    it.uid, it.other_user_uid, it.lastMessageUid, it.lastMessageSenderUid, serverTime(it.lastMessageDate), it.notifications,
                    it.is_online == 1, if (it.last_connection.isEmpty()) 0 else serverTime(it.last_connection),
                )
            }
    }

    // Batches fetched side by side (each its own request); results keep the heads' order.
    override suspend fun cards(heads: List<ConversationHead>): List<Conversation> = parsing {
        val (empty, begun) = heads.partition { it.lastMessageUid.isEmpty() }
        (begun.chunked(CARD_BATCH).map { async { cardsOf(it) } } + empty.chunked(CARD_BATCH).map { async { withoutMessages(it) } }).awaitAll().flatten()
    }

    /** A chat without messages has no card on the site: who it is with comes from the member's own. */
    private suspend fun withoutMessages(batch: List<ConversationHead>): List<Conversation> {
        val people = members.cards(batch.map { it.userUid }, keep = false).associateBy { it.uid }
        return batch.mapNotNull { h ->
            val m = people[h.userUid] ?: return@mapNotNull null
            Conversation(h.uid, h.userUid, m.name, m.age, m.avatar, "", "", h.lastDate, h.unread, h.online, false, false, false, h.lastSeen)
        }
    }

    private suspend fun cardsOf(batch: List<ConversationHead>): List<Conversation> {
        val byUid = batch.associateBy { it.uid }
        val cards = s.post(
            "api/chat/get_conversations_cards",
            "action" to "get_conversations_cards",
            "uids" to batch.map { it.uid },
            "users_uids" to batch.map { it.userUid },
            "messages_uids" to batch.map { it.lastMessageUid },
            "notifications" to batch.map { it.unread },
            "sender_uids" to batch.map { it.lastSenderUid },
        ).getValue("cards").decode<List<Card>>()
        return withContext(Dispatchers.Default) {
            cards.mapNotNull { card ->
                val h = byUid[card.uid] ?: return@mapNotNull null
                val e = Jsoup.parseBodyFragment(card.html).selectFirst(".di_card") ?: return@mapNotNull null
                val receipt = e.select(".dic_read_infos")
                Conversation(
                    uid = h.uid,
                    userUid = h.userUid,
                    name = e.select(".pseudo").label(),
                    age = e.select(".age").text(),
                    avatar = backgroundUrl(e.select(".dic_avatar").attr("style")),
                    preview = e.select(".dic_message").apply { select(".dic_read_infos").remove(); smileyCodes() }.label(),
                    lastMessageUid = h.lastMessageUid,
                    lastDate = h.lastDate,
                    unread = h.unread,
                    online = h.online,
                    lastFromMe = h.lastSenderUid == s.uid.value,
                    lastRead = receipt.isNotEmpty() && !receipt.hasClass("not_read"),
                    flash = e.select(".dic_message .m_type_flash").isNotEmpty(),
                    lastSeen = h.lastSeen,
                )
            }
        }
    }

    private fun Msg.toMessage(conversationUid: String): Message {
        val media = mediaMarkup.find(message)
        val location = locationMarkup.find(message)
        val stripped = message.replace(mediaMarkup, "").replace(locationMarkup, "").replace(audioMarkup, "").replace(lineBreak, "\n")
        val body = Jsoup.parseBodyFragment(stripped).body()
        // The site writes its own label into the quote ("Respond to :"); the app shows who is quoted instead.
        val quote = body.select("q").first()?.wholeText()?.trim().orEmpty().replace(quoteLabel, "").trim()
        body.select("q").remove()
        val kind = media?.groupValues?.get(1).orEmpty()
        return Message(
            id, conversationUid, user_uid, serverTime(date), body.wholeText().trim(), type, read == 1, post_id, photo_url, quote, deleted == 1,
            mediaRef = media?.let { "${it.groupValues[2]}|${it.groupValues[3]}" }.orEmpty(),
            video = kind in videoKinds,
            expiring = kind in onceKinds,
            viewed = status == "read",
            audio = audioMarkup.find(message)?.let { "$ORIGIN/files/chat_audio_messages/${it.groupValues[1]}.mp3" }.orEmpty(),
            reacts = reacts.takeIf { it != "0,0" }.orEmpty(),
            location = location?.let { "${it.groupValues[1]},${it.groupValues[2]}" }.orEmpty(),
        )
    }

    private suspend fun Messages.page(uid: String) = withContext(Dispatchers.Default) {
        MessagePage(
            messages_list.map { it.toMessage(uid) }, haveMoreMessage == 1,
            when (other_user_status) {
                "online" -> Presence.Online
                "24h_online" -> Presence.Recent
                else -> Presence.Offline
            },
        )
    }

    override suspend fun base(conversationUid: String) = parsing {
        s.post("api/chat/load_base_messages", "uid" to conversationUid, "base" to 1).decode<Messages>().page(conversationUid)
    }

    override suspend fun previous(conversationUid: String, oldest: Message) = parsing {
        s.post("api/chat/load_previous_messages", "uid" to conversationUid, "previous" to 1, "last_message_id" to oldest.id, "last_message_post_id" to oldest.postId)
            .decode<Messages>().page(conversationUid)
    }

    override suspend fun newer(conversationUid: String, newest: Message) = parsing {
        s.post("api/chat/load_new_messages", "uid" to conversationUid, "new" to 1, "last_message_id" to newest.id).decode<Messages>().page(conversationUid).messages
    }

    override suspend fun send(conversationUid: String, userUid: String, text: String, replyTo: Message?) {
        val message = if (replyTo == null) text else "[q=${replyTo.postId}]$text"
        try {
            s.post("api/chat/send_message", "uid" to conversationUid, "message" to message, "type" to "text", "post_id" to 0).done()
        } catch (e: IOException) {
            // The site may have taken it all the same: the list looks.
            socket.touched.tryEmit(userUid)
            throw e
        }
        socket.notify(userUid, Event.MESSAGE)
    }

    override suspend fun sendMedia(conversationUid: String, userUid: String, mediaUids: List<String>, expiring: Boolean) {
        s.post("api/chat/send_medias", "uid" to conversationUid, "isShorts" to if (expiring) 1 else 0, "medias" to mediaUids).done()
        socket.notify(userUid, Event.MESSAGE)
    }

    override suspend fun mediaUrl(conversationUid: String, userUid: String, message: Message): String {
        val id = message.mediaRef.substringAfter('|')
        if (message.video) return videoSource(s, id)
        val fileUid = when {
            id.startsWith("9kojin7-") -> id.substringAfterLast('-')
            id.startsWith("mdm55555mdm") -> id.substringAfterLast('_')
            else -> id
        }
        val self = if (message.senderUid == s.uid.value) 1 else 0
        val html = s.get(
            "version5/popins/user_galerie.php?conversation_uid=$conversationUid&file_id=${message.postId}&files_uids=$fileUid" +
                "&shorts=${if (message.expiring) 1 else 0}&ids=${message.postId}&self=$self"
        )
        return parsing { Jsoup.parse(html).selectFirst("[data-post_id=${message.postId}][data-filePath]").need("Photo").attr("data-filePath") }
    }

    override suspend fun markViewed(userUid: String, message: Message) {
        // Kept by the site first: told of it, the sender's page reads the message again.
        s.post("api/chat/set_short_read", "conversation_uid" to message.conversationUid, "post_id" to message.postId)
        socket.notify(userUid, Event.SHORT_READ, buildJsonObject { put("post_id", message.postId) })
    }

    override suspend fun delete(conversationUid: String, userUid: String, message: Message) {
        val uri = message.photoUrl.substringAfter("chat-photo/").substringBefore('/').replaceFirst('_', '/')
        s.post("api/chat/delete_message", "post_id" to message.postId, "uid" to conversationUid, "uri" to if (message.photoUrl.isEmpty()) "" else uri).done()
        socket.notify(userUid, Event.DELETED)
    }

    override suspend fun archive(conversationUid: String) {
        s.post("actions.php", "action" to "conversation_archive", "uid" to conversationUid).done()
    }

    override suspend fun openWith(userUid: String): String = parsing {
        Jsoup.parse(s.get("version5/chat_conversation.php?overlay&vars=0|$userUid")).selectFirst("form.chat_conversation_form").need("Chat").attr("data-uid")
    }

    override suspend fun unread(active: Boolean): Unread {
        val st = s.status(first = false, active = active).decode<Status>()
        return Unread(st.chat_notify_total, st.visits_notify, st.conversations.associate { it.uid to it.notifications }, st.comments_notify, st.videos_comments_notify)
    }

    override suspend fun react(conversationUid: String, userUid: String, message: Message, reactId: Int): String {
        val r = s.post("actions.php", "action" to "chat_sendReact", "post_id" to message.postId, "react_id" to reactId, "conv_uid" to conversationUid).done()
        val reacts = r.str("newReacts")
        socket.notify(userUid, Event.REACT, buildJsonObject {
            put("post_id", message.postId)
            put("react_id", reactId)
            put("conv_uid", conversationUid)
            put("newReacts", reacts)
            put("destination", if (message.senderUid == s.uid.value) "self" else "other")
            put("type", "message")
        })
        return reacts
    }

    override suspend fun translate(conversationUid: String, message: Message, self: Boolean): String =
        s.post("actions.php", "action" to "translate", "post_id" to message.postId, "uid" to conversationUid, "mess" to message.text, "self" to if (self) 1 else 0)
            .str("translation")

    override suspend fun predefined() = parsing {
        s.post("actions.php", "action" to "getPredefMessages").getValue("messages").jsonArray.map {
            val o = it.jsonObject
            o.str("id") to Jsoup.parseBodyFragment(o.str("texte")).text()
        }
    }

    override suspend fun usePredefined(id: String, userUid: String): String = parsing {
        Jsoup.parseBodyFragment(s.post("actions.php", "action" to "usePredefMessage", "id" to id, "user_uid" to userUid).str("message_html")).text()
    }

    override suspend fun sendLocation(conversationUid: String, userUid: String, lat: Double, lng: Double) {
        s.post("api/chat/send_position", "uid" to conversationUid, "lat" to lat, "lng" to lng).done()
        socket.notify(userUid, Event.MESSAGE)
    }

    /** File is the request body; then an [audio:conversation|file] message. */
    override suspend fun sendAudio(conversationUid: String, userUid: String, file: File) {
        val r = s.postFile("api/chat/recordAudioMessage?uid=$conversationUid", file, "audio/mpeg").done()
        send(conversationUid, userUid, "[audio:$conversationUid|${r.str("file_uid")}]", null)
    }

    override suspend fun typing(userUid: String) = socket.notify(userUid, Event.WRITING)

    override suspend fun markRead(userUid: String, lastMessageId: Long) =
        socket.notify(userUid, Event.READ, buildJsonObject { put("last_message_id", lastMessageId) })
}

/** The site draws smileys as <span class="smiley smileyN">; back to the [e:N] the message holds. */
private fun Elements.smileyCodes() = select("span.smiley").forEach { el ->
    el.classNames().firstOrNull { it.length > 6 && it.startsWith("smiley") }?.let { el.replaceWith(TextNode("[e:" + it.removePrefix("smiley") + "]")) }
}
