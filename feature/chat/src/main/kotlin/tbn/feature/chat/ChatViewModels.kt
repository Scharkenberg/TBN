package tbn.feature.chat

import kotlinx.coroutines.Dispatchers
import tbn.core.Upload
import tbn.core.friendly
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import tbn.core.AlbumItem
import tbn.core.Albums
import tbn.core.Chat
import tbn.core.Presence

private const val PAGE = 60

data class Pending(val id: Long, val text: String, val replyTo: MessageEntity?, val failed: Boolean = false)

/** Socket types that change the conversation list (flashes arrive as chat messages). */
private val listEvents = setOf("chat_message_sent", "flash_sent", "chat_message_deleted")

@OptIn(FlowPreview::class)
class ConversationsViewModel(private val chat: Chat, private val dao: ChatDao) : ViewModel() {
    val conversations = dao.conversations().stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), null)
    val refreshing = MutableStateFlow(false)
    val error = MutableStateFlow<String?>(null)

    init {
        refresh()
        viewModelScope.launch(Dispatchers.Default) { chat.notifications().filter { it.type in listEvents }.debounce(400).collect { refresh() } }
        viewModelScope.launch(Dispatchers.Default) { chat.connected.drop(1).filter { it }.collect { refresh() } }
    }

    fun archive(uid: String) = viewModelScope.launch(Dispatchers.Default) {
        try {
            chat.archive(uid)
            dao.deleteConversation(uid)
        } catch (e: Exception) {
            if (e is kotlinx.coroutines.CancellationException) throw e
            error.value = e.friendly()
        }
    }

    suspend fun resolve(userUid: String): String {
        dao.conversationWith(userUid)?.let { return it.uid }
        val uid = chat.openWith(userUid)
        val head = chat.heads().firstOrNull { it.uid == uid }
        if (head != null) dao.upsertConversations(chat.cards(listOf(head)).map { it.entity() })
        else dao.upsertConversations(listOf(ConversationEntity(uid, userUid, "", "", "", "", "", System.currentTimeMillis(), 0, false, false, false)))
        return uid
    }

    private var refreshJob: Job? = null
    private var again = false

    private var lastRefresh = 0L

    /** On start: skips when a refresh finished moments ago (the list was just created or the app only blinked). */
    fun refreshIfStale() {
        if (System.currentTimeMillis() - lastRefresh > 15_000) refresh()
    }

    /** Single flight: a refresh requested while one runs is folded into one more run afterwards. */
    fun refresh() {
        if (refreshJob?.isActive == true) {
            again = true
            return
        }
        refreshing.value = true
        refreshJob = viewModelScope.launch(Dispatchers.Default) {
            do {
                again = false
                fetch()
            } while (again)
            lastRefresh = System.currentTimeMillis()
            refreshing.value = false
        }
    }

    private suspend fun fetch() {
        run {
            try {
                val heads = chat.heads()
                val cached = dao.lastMessageUids()
                val (same, changed) = heads.partition { cached[it.uid] == it.lastMessageUid }
                dao.updateHeads(same)
                changed.chunked(30).forEach { batch -> dao.upsertConversations(chat.cards(batch).map { it.entity() }) }
                error.value = null
            } catch (e: Exception) {
                if (e is kotlinx.coroutines.CancellationException) throw e
                error.value = e.friendly()
            }
        }
    }
}

class ThreadViewModel(private val chat: Chat, private val albums: Albums, private val dao: ChatDao, private val uid: String) : ViewModel() {
    val myUid = chat.myUid
    private val window = MutableStateFlow(PAGE)

    @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
    val messages = window.flatMapLatest { dao.messages(uid, it) }.stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())
    val conversation = MutableStateFlow<ConversationEntity?>(null)
    val presence = MutableStateFlow(Presence.Offline)
    val hasMore = MutableStateFlow(false)
    val typing = MutableStateFlow(false)
    val busy = MutableStateFlow(false)
    val error = MutableStateFlow<String?>(null)
    val privateAlbum = MutableStateFlow<List<AlbumItem>?>(null)
    val pending = MutableStateFlow<List<Pending>>(emptyList())
    val progress = MutableStateFlow<Float?>(null)
    private var loadingOlder = false
    private var typingReset: Job? = null
    private var lastTypingSent = 0L

    init {
        guarded {
            val c = dao.conversation(uid) ?: run {
                chat.heads().firstOrNull { it.uid == uid }?.let { h -> dao.upsertConversations(chat.cards(listOf(h)).map { it.entity() }) }
                dao.conversation(uid)
            } ?: throw tbn.core.SiteError("conversation not available")
            conversation.value = c
            dao.opened(OpenedEntity(uid, System.currentTimeMillis()))
            reload()
            chat.notifications().filter { it.userUid == c.userUid }.collect { e ->
                runCatching {
                    when (e.type) {
                        "chat_writing" -> showTyping()
                        "chat_read" -> dao.markRead(uid, myUid, e.lastMessageId)
                        "chat_short_read" -> dao.markViewed(e.postId)
                        "chat_new_react" -> reload()
                        else -> newer()
                    }
                }.onFailure { error.value = it.friendly() }
            }
        }
        viewModelScope.launch(Dispatchers.Default) { chat.connected.drop(1).filter { it }.collect { runCatching { newer() } } }
    }

    private suspend fun reload() {
        val t = chat.base(uid)
        dao.upsertMessages(t.messages.map { it.entity() })
        hasMore.value = t.hasMore
        presence.value = t.presence
        error.value = null
    }

    private fun guarded(block: suspend () -> Unit) = viewModelScope.launch(Dispatchers.Default) {
        try {
            block()
        } catch (e: Exception) {
            if (e is kotlinx.coroutines.CancellationException) throw e
            error.value = e.friendly()
        }
    }

    private fun showTyping() {
        typing.value = true
        typingReset?.cancel()
        typingReset = viewModelScope.launch(Dispatchers.Default) {
            delay(11_000)
            typing.value = false
        }
    }

    private suspend fun newer() {
        val newest = messages.value.firstOrNull() ?: return reload()
        val fresh = chat.newer(uid, newest.core())
        error.value = null
        dao.upsertMessages(fresh.map { it.entity() })
        val incoming = fresh.filter { it.senderUid != myUid }
        if (incoming.isNotEmpty()) {
            typing.value = false
            presence.value = Presence.Online
            chat.markRead(conversation.value!!.userUid, incoming.maxOf { it.id })
        }
    }

    fun older() {
        if (loadingOlder || (!hasMore.value && messages.value.size < window.value)) return
        loadingOlder = true
        guarded {
            try {
                if (messages.value.size >= window.value) {
                    window.value += PAGE
                    return@guarded
                }
                val t = chat.previous(uid, messages.value.last().core())
                dao.upsertMessages(t.messages.map { it.entity() })
                window.value += PAGE
                hasMore.value = t.hasMore
            } finally {
                loadingOlder = false
            }
        }
    }

    fun catchUp() {
        if (conversation.value != null) guarded { newer() }
    }

    fun onInput() {
        val c = conversation.value ?: return
        val now = System.currentTimeMillis()
        if (presence.value != Presence.Online || now - lastTypingSent < 4000) return
        lastTypingSent = now
        guarded { chat.typing(c.userUid) }
    }

    fun send(text: String, replyTo: MessageEntity?) = deliver(Pending(System.nanoTime(), text, replyTo))

    fun retry(p: Pending) = deliver(p.copy(failed = false))

    fun discard(p: Pending) = pending.update { l -> l.filter { it.id != p.id } }

    private fun deliver(p: Pending) = viewModelScope.launch(Dispatchers.Default) {
        pending.update { l -> l.filter { it.id != p.id } + p }
        try {
            chat.send(uid, conversation.value!!.userUid, p.text, p.replyTo?.core())
            pending.update { l -> l.filter { it.id != p.id } }
            runCatching { newer() }
        } catch (e: Exception) {
            pending.update { l -> l.map { if (it.id == p.id) it.copy(failed = true) else it } }
        }
    }

    fun delete(m: MessageEntity) = guarded {
        chat.delete(uid, conversation.value!!.userUid, m.core())
        dao.upsertMessages(listOf(m.copy(deleted = true)))
    }

    suspend fun mediaUrl(m: MessageEntity): String {
        val url = chat.mediaUrl(uid, conversation.value!!.userUid, m.core())
        if (m.expiring && m.senderUid != myUid) dao.markViewed(m.postId)
        return url
    }

    /** Translations are shown, not stored: the site translates on demand too. */
    val translations = MutableStateFlow<Map<String, String>>(emptyMap())
    val predefined = MutableStateFlow<List<Pair<String, String>>?>(null)

    /** A reaction already on the message is taken back (react id 0), as the site's selected entry does. */
    fun react(m: MessageEntity, id: Int) = guarded {
        val on = m.reacts.split(',').contains("$id")
        val reacts = chat.react(uid, conversation.value!!.userUid, m.core(), if (on) 0 else id)
        dao.upsertMessages(listOf(m.copy(reacts = reacts)))
    }

    fun translate(m: MessageEntity) = guarded {
        val t = chat.translate(uid, m.core(), m.senderUid == myUid)
        translations.update { it + (m.postId to t) }
    }

    fun loadPredefined() {
        if (predefined.value == null) guarded {
            predefined.value = try {
                chat.predefined()
            } catch (e: tbn.core.SiteError) {
                error.value = "The site does not offer predefined messages to this account"
                emptyList()
            }
        }
    }

    suspend fun usePredefined(id: String) = chat.usePredefined(id, conversation.value!!.userUid)

    fun sendPosition(lat: Double, lng: Double) = withBusy { chat.sendPosition(uid, conversation.value!!.userUid, lat, lng) }

    fun sendAudio(file: java.io.File) = withBusy {
        try {
            chat.sendAudio(uid, conversation.value!!.userUid, file)
        } finally {
            file.delete()
        }
    }

    fun loadAlbum() = guarded { privateAlbum.value = albums.albums().items.filter { it.private } }

    fun sendFromAlbum(uids: List<String>, expiring: Boolean) = withBusy {
        chat.sendMedia(uid, conversation.value!!.userUid, uids, expiring)
    }

    /** The add call returns no id, so the new item is found by diffing the private album (as the site does). */
    fun sendFromDevice(file: Upload, expiring: Boolean) = withBusy {
        val before = albums.albums().items.map { it.uid }.toSet()
        try {
            albums.upload(file, private = true) { progress.value = it }
        } finally {
            progress.value = null
        }
        val added = albums.albums().items.filter { it.private && it.uid !in before }.map { it.uid }
        chat.sendMedia(uid, conversation.value!!.userUid, added, expiring)
    }

    private fun withBusy(block: suspend () -> Unit) = guarded {
        busy.value = true
        try {
            block()
            newer()
        } finally {
            busy.value = false
        }
    }
}
