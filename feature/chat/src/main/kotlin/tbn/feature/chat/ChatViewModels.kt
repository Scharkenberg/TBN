package tbn.feature.chat

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import java.io.File
import java.io.IOException
import java.util.concurrent.ConcurrentHashMap
import kotlin.math.abs
import kotlinx.coroutines.cancelChildren
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import tbn.core.AlbumItem
import tbn.core.Albums
import tbn.core.Chat
import tbn.core.Conversation
import tbn.core.Message
import tbn.core.ChatEvent
import tbn.core.ConversationHead
import tbn.core.Event
import tbn.core.myReaction
import tbn.core.Presence
import tbn.core.Profiles
import tbn.core.reactions
import tbn.core.SiteError
import tbn.core.Upload
import tbn.design.attempt
import tbn.design.dayOf
import tbn.design.guarded
import tbn.design.hhmm
import tbn.design.task
import tbn.design.unblurred

private const val PAGE = 60
/** Who is online moves on without a word: the list is read again when shown after this long, and now and then while it shows. */
private const val STALE_MS = 120_000L
private const val REREAD_MS = 300_000L
private const val PRESENCE_EVERY_MS = 120_000L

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

/** What is on its way, by chat, one at a time in each: it goes on with its thread closed, and stands there again when reopened. */
object Outbox {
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
    }
}

/** How often a message is sent again by itself once the connection is back; then it waits for a tap. */
private const val RESENDS = 3

sealed interface ChatRow {
    /**
     * [quotesSelf]: the quoted message is the user's own (true), the other's (false), or not among those loaded (null).
     * [key]: the row's identity in the list, the same from sending to sent. [pending]: not sent yet. [asks]: the other's webcam request, not answered.
     */
    data class Msg(
        val m: Message, val self: Boolean, val firstOfGroup: Boolean, val lastOfGroup: Boolean, val time: String, val reacted: List<String>, val myReaction: Int,
        val quotesSelf: Boolean? = null, val key: String = m.postId, val pending: Pending? = null, val asks: Boolean = false,
    ) : ChatRow
    data class Day(val t: Long) : ChatRow
}

/** Newest first, with day separators. */
private fun rows(messages: List<Message>, me: String, pending: Map<String, Pending>, keys: Map<String, String>): List<ChatRow> {
    val out = ArrayList<ChatRow>(messages.size + 8)
    val days = IntArray(messages.size) { dayOf(messages[it].date) }
    // Who wrote a quoted text: the quote is the message's text as the site keeps it.
    val writers = HashMap<String, String>()
    messages.forEach { if (it.text.isNotEmpty()) writers.putIfAbsent(it.text.trim(), it.senderUid) }
    val answered = messages.indexOfFirst { it.senderUid == me }.let { if (it < 0) messages.size else it }
    messages.forEachIndexed { i, m ->
        fun joined(j: Int) = j in messages.indices && messages[j].senderUid == m.senderUid && days[j] == days[i] && abs(messages[j].date - m.date) < 5 * 60_000
        val time = hhmm(m.date)
        val self = m.senderUid == me
        val reacted = m.reacts.split(',').mapNotNull { id -> reactions.firstOrNull { it.first.toString() == id }?.second }
        out += ChatRow.Msg(m, self, firstOfGroup = !joined(i + 1), lastOfGroup = !joined(i - 1), time = time, reacted = reacted, myReaction = myReaction(m.reacts, self),
            quotesSelf = if (m.quote.isEmpty()) null else writers[m.quote]?.let { it == me },
            key = keys[m.postId] ?: m.postId, pending = pending[m.postId], asks = m.webcam && i < answered && !m.deleted,
        )
        if (i == messages.lastIndex || days[i + 1] != days[i]) out += ChatRow.Day(m.date)
    }
    return out
}

/** A conversation with its list time formatted once, off the main thread. */
data class ChatItem(val c: Conversation, val time: String)

/** What changes a chat's row in the list. */
val listEvents = setOf(Event.MESSAGE, Event.FLASH, Event.DELETED, Event.READ)

/** The conversation uid with [userUid]: from the cache, else opened on the site and cached. */
suspend fun resolveConversation(chat: Chat, dao: ChatDao, userUid: String): String {
    dao.conversationWith(userUid)?.takeIf { it.name.isNotEmpty() }?.let { return it.uid }
    val uid = chat.openWith(userUid)
    // Name and picture from the member's own card, not the whole list for one row; its last message comes with the list or the next one.
    val head = ConversationHead(uid, userUid, "", "", System.currentTimeMillis(), 0, false)
    dao.upsertConversations(chat.cards(listOf(head)).ifEmpty { listOf(Conversation(uid, userUid, "", "", "", "", "", head.lastDate, 0, false, false, false, false)) })
    return uid
}

/** One chat, by its member or its own uid, as the site has it now, into the cache; null when it has no messages. */
suspend fun latest(chat: Chat, dao: ChatDao, userUid: String = "", uid: String = ""): Conversation? =
    chat.card(userUid, uid)?.let { it.copy(rank = dao.conversation(it.uid)?.rank ?: 0) }?.also { dao.upsertConversations(listOf(it)) }

class ConversationsViewModel(private val chat: Chat, private val dao: ChatDao, private val discreet: () -> Boolean, private val locate: suspend () -> String?, time: (Long) -> String) : ViewModel() {
    val conversations = dao.conversations().map { l -> l.map { ChatItem(it, time(it.lastDate)) } }.flowOn(Dispatchers.Default)
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), null)
    /** The last text on its way in each chat that has one. */
    val unsent = dao.unsent().map { l -> l.associate { it.uid to it.text } }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyMap())
    /** From the start: [live] fetches as soon as the list shows. */
    val refreshing = MutableStateFlow(true)
    val error = MutableStateFlow<String?>(null)
    /** Why a pull found no new position. */
    val note = MutableStateFlow<String?>(null)
    private var refreshJob: Job? = null
    private var again = false
    private var pulled = false
    private var lastRefresh = 0L
    /** The connection was down since the last fetch: the next showing reads the list, however short that was. */
    private var missed = true

    init {
        viewModelScope.launch { chat.connected.filter { !it }.collect { missed = true } }
        viewModelScope.launch { unblurred.collect { refresh() } }
        // Any chat's, its thread open or not. New messages reach the list through the cache (the app reads each changed chat again);
        // what comes during a fetch may be older there than in the cache, so it is fetched once more.
        viewModelScope.launch {
            chat.events.filter { it.type in listEvents }.collect { if (refreshJob?.isActive == true) again = true }
        }
    }

    /**
     * The whole list, read again after a gap in the connection or a while unseen, only while it is on screen (it runs in the screen's
     * lifecycle): the view model outlives the tab.
     */
    suspend fun live() = coroutineScope {
        // Back in the app the connection is a moment away: one fetch once it stands, not one before and one after.
        withTimeoutOrNull(1_500) { chat.connected.first { it } }
        if (missed) refresh() else refreshIfStale()
        while (true) {
            withTimeoutOrNull(REREAD_MS) { chat.connected.drop(1).first { it } }
            refresh()
        }
    }

    /**
     * The end of [c]'s thread as cached, for its press-and-hold preview: nothing is fetched or marked read. A last message known only
     * to the list closes it.
     */
    fun recent(c: Conversation) = dao.messages(c.uid, 12).map { cached ->
        val last = if ((cached.firstOrNull()?.date ?: 0) >= c.lastDate) emptyList() else listOf(
            Message(
                0, c.uid, if (c.lastFromMe) chat.myUid else c.userUid, c.lastDate, c.preview, if (c.flash) "flash" else "text", c.lastRead, c.lastMessageUid,
                "", "", false, "", false, false, false, "", "", "",
            )
        )
        rows(last + cached, chat.myUid, emptyMap(), emptyMap())
    }.flowOn(Dispatchers.Default)

    fun archive(uid: String) = guarded(error) {
        chat.archive(uid)
        dao.deleteConversation(uid)
    }

    suspend fun resolve(userUid: String): String = resolveConversation(chat, dao, userUid)

    /** Skips when a refresh runs or just finished. */
    fun refreshIfStale() {
        if (refreshJob?.isActive != true && System.currentTimeMillis() - lastRefresh > STALE_MS) refresh()
    }

    /** Single flight; a request during a run queues one more. The spinner only for a pull, which sends the position first, and the first load. */
    fun refresh(pull: Boolean = false) {
        if (pull) pulled = true
        if (pull || lastRefresh == 0L) refreshing.value = true
        if (refreshJob?.isActive == true) {
            again = true
            return
        }
        refreshJob = viewModelScope.launch {
            do {
                again = false
                if (pulled) {
                    pulled = false
                    note.value = locate()
                }
                fetch()
            } while (again)
            lastRefresh = System.currentTimeMillis()
            refreshing.value = false
        }
    }

    private suspend fun fetch() {
        missed = false
        attempt({
            error.value = it
            missed = true
        }) {
            val cached = dao.all().associateBy { it.uid }
            val heads = chat.heads()
            // Those the site no longer lists; a chat begun meanwhile is not one of them.
            dao.deleteConversations(cached.keys - heads.mapTo(HashSet()) { it.uid })
            val (same, changed) = heads.partition { h -> cached[h.uid]?.let { unchanged(it, h) } == true }
            dao.updateHeads(same)
            if (changed.isNotEmpty()) dao.upsertConversations(chat.cards(changed))
            error.value = null
        }
    }

    /**
     * Whether [c]'s card still says what [h] does. Only cards tell a read receipt: with one due, whoever has been online since the last look
     * may have given it. A card without a preview is read again (a smiley-only message once read as blank), and one that came with a
     * censored picture, as soon as discreet mode is off.
     */
    private fun unchanged(c: Conversation, h: ConversationHead) = c.lastDate == h.lastDate && (c.preview.isNotEmpty() || h.lastMessageUid.isEmpty()) &&
        (discreet() || "/censored." !in c.avatar) &&
        (!c.lastFromMe || c.lastRead || !h.online && h.lastSeen <= c.lastSeen)
}

@OptIn(ExperimentalCoroutinesApi::class)
class ThreadViewModel(
    private val chat: Chat,
    private val albums: Albums,
    private val profiles: Profiles,
    private val dao: ChatDao,
    val uid: String,
) : ViewModel() {
    val myUid = chat.myUid
    private val window = MutableStateFlow(PAGE)
    private val out = Outbox.of(uid)
    private val pending = out.pending
    /** Messages sent from here, by post id: the row keys they had while sending. */
    private val sentKeys: MutableMap<String, String> = ConcurrentHashMap()
    /**
     * null until the cache has answered: the thread opens on its cached messages, never on an empty frame first.
     * What is being sent stands where it was sent, under what came since; its sent message takes its place in one step, as the same row.
     */
    val rows = window.flatMapLatest { dao.messages(uid, it) }.combine(pending) { cached, sending ->
        val (sent, open) = sending.partition { p -> p.postId != null && cached.any { it.postId == p.postId } }
        sent.forEach { sentKeys[it.postId!!] = it.key }
        if (sent.isNotEmpty()) pending.update { it - sent.toSet() }
        val all = if (open.isEmpty()) cached else (open.asReversed().map { it.asMessage(uid, myUid) } + cached).sortedByDescending { it.date }
        rows(all, myUid, open.associateBy { it.key }, sentKeys)
    }.flowOn(Dispatchers.Default)
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), null)
    val conversation = dao.conversationFlow(uid).stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), null)
    val presence = MutableStateFlow(Presence.Offline)
    val typing = MutableStateFlow(false)
    val busy = MutableStateFlow(false)
    val error = MutableStateFlow<String?>(null)
    val notice = MutableStateFlow<String?>(null)
    /** The site finds something the other member wrote suspicious, and they are new here. */
    val suspicious = MutableStateFlow(false)
    private var asked = false
    val progress = MutableStateFlow<Float?>(null)
    val privateAlbum = MutableStateFlow<List<AlbumItem>?>(null)
    /** Shown, not stored. */
    val translations = MutableStateFlow<Map<String, String>>(emptyMap())
    val predefined = MutableStateFlow<List<Pair<String, String>>?>(null)
    private var hasMore = false
    private var loadingOlder = false
    private var synced = false
    /** The first sync, or older messages on their way. */
    val loading = MutableStateFlow(false)
    private var typingReset: Job? = null
    private var lastTypingSent = 0L
    /** Serialises fetches from socket events, reconnects, sends and starts. */
    private val trigger = Channel<Unit>(Channel.CONFLATED)
    private var connected = false
    /** The newest page was read on a connection held since, so no receipt, reaction or removal was missed: only new messages are due. */
    private var whole = false

    init {
        // What an ended app left behind waits here for a tap.
        viewModelScope.launch {
            val left = dao.unsent().first().filter { u -> u.uid == uid && pending.value.none { it.id == u.id } }
                .map { Pending(it.id, it.text, dao.message(it.replyTo), failed = true, at = it.at, since = it.since) }
            pending.update { left + it }
        }
        // Also while a page covers the thread: receipts and reactions reach the cache, so coming back needs only the new messages.
        viewModelScope.launch {
            // The row may come only later; once there, whose chat this is never changes.
            var user: String? = null
            chat.events.collect { e ->
                if (user == null) user = dao.conversation(uid)?.userUid
                if (e.userUid == user) handle(e)
            }
        }
        viewModelScope.launch {
            chat.connected.collect {
                connected = it
                if (it) trigger.trySend(Unit) else whole = false
            }
        }
        viewModelScope.launch {
            unblurred.collect {
                dao.deleteCensored()
                whole = false
                trigger.trySend(Unit)
            }
        }
    }

    // From the cache now: a row gone while the thread is open (removed on the site, blocked elsewhere) fails the send, not hangs it.
    private suspend fun userUid() = dao.conversation(uid)?.userUid ?: throw SiteError("Chat not found")

    /** Runs while the thread is on screen: read receipts and fetches happen only then. */
    suspend fun live() = coroutineScope {
        dao.opened(OpenedEntity(uid, System.currentTimeMillis()))
        attempt({ error.value = it }) {
            if (dao.conversation(uid) == null) latest(chat, dao, uid = uid) ?: throw SiteError("Chat not found")
            trigger.trySend(Unit)
        }
        val user = dao.conversation(uid)?.userUid ?: return@coroutineScope
        launch {
            for (x in trigger) {
                loading.value = !synced
                try {
                    attempt({ error.value = it }) { sync() }
                } finally {
                    synced = true
                    loading.value = false
                }
            }
        }
        // The first is what was there on opening.
        launch { dao.conversationFlow(uid).drop(1).filterNotNull().collect(::follow) }
        // Events only ever say "online": on opening and every 2 min the chat's card says what is true now, for the dot and "Seen".
        while (true) {
            attempt({}) {
                latest(chat, dao, user)?.let { c ->
                    if (c.online) presence.value = Presence.Online else if (presence.value == Presence.Online) presence.value = Presence.Recent
                }
            }
            delay(PRESENCE_EVERY_MS)
        }
    }

    /** What the chat's row knows and no event told here: a message the thread lacks (sent without a connection, or by the user elsewhere), or a receipt. */
    private suspend fun follow(c: Conversation) {
        val own = dao.newestBy(uid, myUid)
        if (c.lastFromMe && c.lastRead && own != null && !own.read && own.date <= c.lastDate) whole = false
        else if (c.unread == 0 && c.lastDate <= (dao.newestDate(uid) ?: 0)) return
        trigger.trySend(Unit)
    }

    private suspend fun sync() = if (whole) newer() else reload()

    private suspend fun handle(e: ChatEvent) {
        presence.value = Presence.Online
        when (e.type) {
            Event.WRITING -> showTyping()
            Event.READ -> dao.markRead(uid, myUid, if (e.lastMessageId == 0L) Long.MAX_VALUE else e.lastMessageId, System.currentTimeMillis())
            Event.SHORT_READ -> dao.markViewed(e.postId)
            Event.REACT -> if (e.postId.isNotEmpty()) dao.setReacts(e.postId, e.reacts.takeIf { it != "0,0" }.orEmpty())
            Event.TRANSLATION -> if (e.translation.isNotEmpty()) translations.update { it + (e.postId to e.translation) }
            Event.DELETED -> if (e.postId.isNotEmpty()) dao.setDeleted(e.postId) else trigger.trySend(Unit)
            Event.MESSAGE, Event.FLASH -> trigger.trySend(Unit)
        }
    }

    private suspend fun reload(sent: Pending? = null) {
        val held = connected
        val unread = (dao.conversation(uid)?.unread ?: 0) > 0
        val page = chat.base(uid)
        val oldest = page.messages.minByOrNull { it.date }
        // A gap between the cache and the newest page: drop the older cache instead of showing a silent hole.
        if (oldest != null && dao.message(oldest.postId) == null) dao.deleteOlder(uid, oldest.date)
        took(page.messages, sent, unread)
        hasMore = page.hasMore
        presence.value = page.presence
        error.value = null
        whole = held && connected
    }

    private fun showTyping() {
        typing.value = true
        typingReset?.cancel()
        typingReset = viewModelScope.launch {
            delay(11_000)
            typing.value = false
        }
    }

    /**
     * What the site accepted, and what failed or is [sent] now, which may have got through all the same, learn which of [messages] they became,
     * before the cache has those: each goes on as the same row. The site may list a message a moment late, so every fetch asks.
     */
    private suspend fun adopt(messages: List<Message>, sent: Pending?) {
        val open = pending.value.filter { it.postId == null && (it.accepted || it.failed || it.id == sent?.id) }.asReversed().sortedByDescending { it.accepted }
        if (open.isEmpty()) return
        val fresh = messages.filterTo(HashSet()) { dao.message(it.postId) == null }
        val own = messages.filter { it.senderUid == myUid && it.postId !in sentKeys }.sortedByDescending { it.date }.toMutableList()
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

    private suspend fun newer(sent: Pending? = null) {
        val newest = dao.newest(uid) ?: return reload(sent)
        val fresh = chat.newer(uid, newest)
        error.value = null
        took(fresh, sent, true)
        if (fresh.any { it.senderUid != myUid }) {
            typing.value = false
            presence.value = Presence.Online
        }
    }

    /** The other member's newest message read here that they have not been told of: only the connection carries that. */
    private var untold = 0L

    /** [messages] into the cache; [read]: those of the other member are read by this. */
    private suspend fun took(messages: List<Message>, sent: Pending?, read: Boolean) {
        adopt(messages, sent)
        dao.upsertMessages(messages)
        if (messages.any { it.suspicious && it.senderUid != myUid }) warn()
        dao.clearUnread(uid)
        if (read) messages.filter { it.senderUid != myUid }.maxOfOrNull { it.id }?.let { untold = it }
        if (untold == 0L || !connected) return
        chat.markRead(userUid(), untold)
        untold = 0
    }

    /** As on the site: asked once a visit, and only of a member new there. */
    private fun warn() {
        if (asked) return
        asked = true
        viewModelScope.launch { attempt({ asked = false }) { suspicious.value = chat.isNew(userUid()) } }
    }

    fun older() {
        if (loadingOlder) return
        loadingOlder = true
        guarded(error) {
            try {
                if (dao.count(uid) <= window.value) {
                    if (!hasMore) return@guarded
                    val oldest = dao.oldest(uid) ?: return@guarded
                    loading.value = true
                    val page = chat.previous(uid, oldest)
                    dao.upsertMessages(page.messages)
                    hasMore = page.hasMore
                }
                window.value += PAGE
            } finally {
                loadingOlder = false
                loading.value = false
            }
        }
    }

    fun onInput() {
        val now = System.currentTimeMillis()
        if (presence.value != Presence.Online || now - lastTypingSent < 4000) return
        lastTypingSent = now
        guarded(error) { chat.typing(userUid()) }
    }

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
        val at = maxOf(System.currentTimeMillis(), rows.value?.firstNotNullOfOrNull { (it as? ChatRow.Msg)?.m?.date } ?: 0)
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
                if (p.audio != null) chat.sendAudio(uid, userUid(), p.audio) else chat.send(uid, userUid(), p.text, p.replyTo)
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
        if (watched) viewModelScope.launch {
            for (wait in listOf(1_000L, 4_000L)) if (unlisted(p)) {
                delay(wait)
                attempt({}) { newer() }
            }
        }
        return true
    }

    /** The thread is open. Closed, nothing here may read messages: that would mark the other's as read. */
    private val watched get() = viewModelScope.isActive

    /** Another fetch may have brought [p] in: [any], whatever its words are now. */
    private suspend fun listed(p: Pending, any: Boolean) {
        if (unlisted(p)) dao.newestBy(uid, myUid)?.takeIf { it.date > p.since && it.postId !in sentKeys && (p.became(it) || any) }?.let { became(p, it) }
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

    fun delete(m: Message) = guarded(error) {
        chat.delete(uid, userUid(), m)
        dao.setDeleted(m.postId)
    }

    fun archive() = guarded(error) {
        chat.archive(uid)
        dao.deleteConversation(uid)
    }

    suspend fun media() = dao.media(uid)

    fun toggleFavorite() = guarded(error) {
        val on = profiles.toggleFavorite(userUid())
        notice.value = if (on) "Added to favorites" else "Removed from favorites"
    }

    /** Taking back my own reaction sends 0. */
    fun react(m: Message, id: Int, mine: Int) = guarded(error) {
        val reacts = chat.react(uid, userUid(), m, if (mine == id) 0 else id)
        dao.setReacts(m.postId, reacts.takeIf { it != "0,0" }.orEmpty())
    }

    fun translate(m: Message) = guarded(error) {
        val t = chat.translate(uid, userUid(), m, m.senderUid == myUid)
        translations.update { it + (m.postId to t) }
    }

    fun loadPredefined() {
        predefined.value = null
        error.value = null
        guarded(error) { predefined.value = chat.predefined() }
    }

    suspend fun usePredefined(id: String) = chat.usePredefined(id, userUid())

    fun sendLocation(lat: Double, lng: Double) = withBusy { chat.sendLocation(uid, userUid(), lat, lng) }

    fun sendAudio(file: File) = deliver(Pending(System.nanoTime(), "", null, audio = file))

    /** Ends a recording off the main thread: sent when whole, else deleted with the error. */
    internal fun finishRecording(r: Mp3Recorder, file: File) = viewModelScope.launch {
        if (withContext(Dispatchers.IO) { r.finish() }) sendAudio(file)
        else {
            file.delete()
            error.value = "No microphone"
        }
    }

    /** Joining the audio thread blocks: off the main thread. */
    internal fun cancelRecording(r: Mp3Recorder) {
        viewModelScope.launch(Dispatchers.IO) { r.cancel() }
    }

    suspend fun mediaUrl(m: Message): String = chat.mediaUrl(uid, m)

    /** View-once counts as viewed only once it is on screen. */
    fun shown(m: Message) {
        if (!m.expiring || m.senderUid == myUid || m.viewed) return
        guarded(error) {
            dao.markViewed(m.postId)
            chat.markViewed(userUid(), m)
        }
    }

    fun loadAlbum() {
        privateAlbum.value = null
        error.value = null
        guarded(error) { privateAlbum.value = albums.albums().items.filter { it.private } }
    }

    fun sendFromAlbum(uids: List<String>, expiring: Boolean) = withBusy { chat.sendMedia(uid, userUid(), uids, expiring) }

    /** The add call returns no id, so the new item is found by diffing the private album. */
    fun sendFromDevice(file: Upload, expiring: Boolean) = withBusy {
        val before = albums.albums().items.map { it.uid }.toSet()
        try {
            albums.upload(file, private = true) { progress.value = it }
        } finally {
            progress.value = null
        }
        val added = albums.albums().items.filter { it.private && it.uid !in before }.map { it.uid }
        if (added.isEmpty()) throw SiteError("Upload failed")
        chat.sendMedia(uid, userUid(), added, expiring)
    }

    private val actions by lazy { task(error, busy, single = false) }

    private fun withBusy(block: suspend () -> Unit) = actions.run {
        // Leaving the chat does not stop an upload.
        withContext(NonCancellable) { block() }
        trigger.trySend(Unit)
    }
}