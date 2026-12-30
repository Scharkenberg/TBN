package tbn.feature.chat

import java.io.File
import java.io.IOException
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.cancelChildren
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import tbn.core.Chat
import tbn.core.Message
import tbn.core.SiteError
import tbn.design.attempt

// What the user wrote: drafts, what is on its way, and how it gets there.

/**
 * text, or the voice message file to send. [accepted]: the site has it. [postId]: the message it became there, not yet read back from the
 * cache. [since]: the chat's newest message when it was written; what it became is no older.
 */
data class Pending(
    val id: Long, val text: String, val replyTo: Message?, val audio: File? = null, val failed: Boolean = false, val accepted: Boolean = false,
    val postId: String? = null, val at: Long = 0, val since: Long = 0,
) {
    val key get() = "p$id"

    fun became(m: Message) = if (audio != null) m.audio.isNotEmpty() else m.text == text

    fun asMessage(uid: String, me: String) = Message(
        0, uid, me, at, if (audio != null) VOICE_MESSAGE else text, "text", false, key, "", replyTo?.run { text.ifEmpty { kind() } }.orEmpty(), false,
        "", false, false, false, "", "", "",
    )
}

/** What the user wrote in the chats, by conversation: it outlives the page, in the tab, a page or a bubble alike. */
object Outbox {
    /** Typed and not sent. */
    val drafts = HashMap<String, String>()

    /** On its way, one at a time in each chat: it goes on with its thread closed, and stands there again when reopened. */
    internal class Chat {
        val pending = MutableStateFlow<List<Pending>>(emptyList())
        val lock = Mutex()
    }

    internal val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val chats = HashMap<String, Chat>()

    internal fun of(uid: String) = chats.getOrPut(uid, ::Chat)

    /** Signed out. */
    fun clear() {
        scope.coroutineContext.cancelChildren()
        chats.clear()
        drafts.clear()
    }
}

/** How often a message is sent again by itself once the connection is back; then it waits for a tap. */
private const val RESENDS = 3

/**
 * One chat's sending, from the tap to the message the site has. [screen]: the thread's scope, over once it closed. [to]: the other member. [newest]: the date of the newest
 * message it shows; [newer] fetches what came after it, handing it to [adopt].
 */
internal class Sending(
    private val chat: Chat, private val dao: ChatDao, private val uid: String, private val screen: CoroutineScope, private val error: MutableStateFlow<String?>,
    private val to: suspend () -> String, private val newest: () -> Long, private val newer: suspend (Pending?) -> Unit,
) {
    private val out = Outbox.of(uid)
    val pending = out.pending
    /** Messages sent from here, by post id: the row keys they had while sending. */
    val sentKeys: MutableMap<String, String> = ConcurrentHashMap()

    init {
        // What an ended app left behind waits here for a tap.
        screen.launch {
            val left = dao.unsent().first().filter { u -> u.uid == uid && pending.value.none { it.id == u.id } }
                .map { Pending(it.id, it.text, dao.message(it.replyTo), failed = true, at = it.at, since = it.since) }
            pending.update { left + it }
        }
    }

    /** Of [all], those not among the [cached] messages yet; the others are done, and leave their row's key to their message. */
    fun open(cached: List<Message>, all: List<Pending>): List<Pending> {
        val (sent, open) = all.partition { p -> p.postId != null && cached.any { it.postId == p.postId } }
        sent.forEach { sentKeys[it.postId!!] = it.key }
        if (sent.isNotEmpty()) pending.update { it - sent.toSet() }
        return open
    }

    fun sendAudio(file: File) = deliver(Pending(System.nanoTime(), "", null, audio = file))

    fun send(text: String, replyTo: Message?) = deliver(Pending(System.nanoTime(), text, replyTo))

    fun retry(p: Pending) {
        if (p.failed) deliver(p.copy(failed = false), look = true)
    }

    fun discard(p: Pending) {
        pending.update { l -> l.filter { it.id != p.id } }
        Outbox.scope.launch { settled(p) }
    }

    /** [look]: it was sent before, and may have got there. */
    private fun deliver(first: Pending, look: Boolean = false) {
        // Never under what it follows, should this phone's clock run behind the site's.
        val at = maxOf(System.currentTimeMillis(), newest())
        pending.update { l -> l.filter { it.id != first.id } + first.copy(at = at) }
        Outbox.scope.launch {
            val since = if (look) first.since else maxOf(dao.newestDate(uid) ?: 0, dao.conversation(uid)?.lastDate ?: 0)
            val p = first.copy(at = at, since = since)
            update(p.id) { it.copy(since = since) }
            if (p.audio == null) dao.keepUnsent(Unsent(p.id, uid, p.text, p.replyTo?.postId.orEmpty(), since, at))
            if (out.lock.withLock { pass(p, look) }) return@launch
            // The connection was lost on the way: with the next one it goes by itself, unless sent by a tap or discarded meanwhile.
            repeat(RESENDS) { n ->
                delay(5_000L shl n)
                chat.connected.first { it }
                if (pending.value.none { it.id == p.id && it.failed }) return@launch
                update(p.id) { it.copy(failed = false) }
                if (out.lock.withLock { pass(p, look = true) }) return@launch
            }
        }
    }

    /** One try; false when the connection failed it. The site knows no message twice, so one that was sent before is looked for first. */
    private suspend fun pass(p: Pending, look: Boolean): Boolean {
        val alone = pending.value.none { it.accepted }
        var failure: String? = null
        var lost = false
        attempt({ failure = it }) {
            try {
                if (look && !missing(p)) return@attempt
                if (p.audio != null) chat.sendAudio(uid, to(), p.audio) else chat.send(uid, to(), p.text, p.replyTo)
                update(p.id) { it.copy(accepted = true) }
                settled(p)
            } catch (e: IOException) {
                lost = true
                throw e
            }
        }
        // Read back also after a failure: a timeout can come after the server accepted the message.
        if (watched) attempt({}) { newer(p) }
        listed(p, failure == null && alone)
        if (failure != null && unlisted(p)) {
            update(p.id) { it.copy(failed = true) }
            error.value = failure
            return !lost
        }
        // Accepted but not listed yet: it stays as sending, asked for twice more, then found by whatever fetch comes next.
        if (watched) screen.launch {
            for (wait in listOf(1_000L, 4_000L)) if (unlisted(p)) {
                delay(wait)
                attempt({}) { newer(null) }
            }
        }
        return true
    }

    /** The thread is open. Closed, nothing here may read messages: that would mark the other's as read. */
    private val watched get() = screen.isActive

    /** Another fetch may have brought [p] in: [any], whatever its words are now. */
    private suspend fun listed(p: Pending, any: Boolean) {
        if (unlisted(p)) dao.newestBy(uid, chat.myUid)?.takeIf { it.date > p.since && it.postId !in sentKeys && (p.became(it) || any) }?.let { became(p, it) }
    }

    /** Whether the site surely does not have [p]. In a closed thread the chat's card tells, as long as nothing came in the chat since. */
    private suspend fun missing(p: Pending): Boolean {
        if (watched) {
            newer(p)
            listed(p, false)
            return unlisted(p)
        }
        if ((latest(chat, dao, uid = uid)?.lastDate ?: 0) > p.since) throw SiteError("Not sent")
        return true
    }

    /**
     * What the site accepted, and what failed or is [sent] now, which may have got through all the same, learn which of [messages] they became,
     * before the cache has those: each goes on as the same row. The site may list a message a moment late, so every fetch asks.
     */
    suspend fun adopt(messages: List<Message>, sent: Pending?) {
        val open = pending.value.filter { it.postId == null && (it.accepted || it.failed || it.id == sent?.id) }.asReversed().sortedByDescending { it.accepted }
        if (open.isEmpty()) return
        val fresh = messages.filterTo(HashSet()) { dao.message(it.postId) == null }
        val own = messages.filter { it.senderUid == chat.myUid && it.postId !in sentKeys }.sortedByDescending { it.date }.toMutableList()
        fun take(p: Pending, m: Message?): Boolean {
            if (m == null) return false
            own -= m
            became(p, m)
            return true
        }
        fun after(p: Pending, m: Message) = m.date > p.since || m.date == p.since && m in fresh
        // By their words first; the site may have changed those, so what is left goes by order.
        open.filterNot { p -> take(p, own.firstOrNull { after(p, it) && p.became(it) }) }.filter { it.accepted }.forEach { p -> take(p, own.firstOrNull { after(p, it) }) }
    }

    private fun became(p: Pending, m: Message) {
        update(p.id) { it.copy(postId = m.postId) }
        Outbox.scope.launch { settled(p) }
    }

    /** Off this phone: the site has it, or it was given up. */
    private suspend fun settled(p: Pending) {
        dao.forgetUnsent(p.id)
        p.audio?.delete()
    }

    private fun update(id: Long, change: (Pending) -> Pending) = pending.update { l -> l.map { if (it.id == id) change(it) else it } }

    /** Not known yet as a message of the site. */
    private fun unlisted(p: Pending) = pending.value.any { it.id == p.id && it.postId == null }
}
