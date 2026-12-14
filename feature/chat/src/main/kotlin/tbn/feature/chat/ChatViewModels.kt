package tbn.feature.chat

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import tbn.core.Chat

private val quietEvents = setOf("chat_writing", "chat_read")

class ConversationsViewModel(private val chat: Chat, private val dao: ChatDao) : ViewModel() {
    val conversations = dao.conversations().stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), null)
    val refreshing = MutableStateFlow(false)
    val error = MutableStateFlow<String?>(null)

    init {
        refresh()
        viewModelScope.launch { chat.notifications().filter { it.type !in quietEvents }.collect { refresh() } }
    }

    fun archive(uid: String) = viewModelScope.launch {
        try {
            chat.archive(uid)
            dao.deleteConversation(uid)
        } catch (e: Exception) {
            error.value = e.toString()
        }
    }

    suspend fun resolve(userUid: String): String {
        dao.conversationWith(userUid)?.let { return it.uid }
        val uid = chat.openWith(userUid)
        val head = chat.heads().firstOrNull { it.uid == uid }
        if (head != null) dao.upsertConversations(chat.cards(listOf(head)).map { it.entity() })
        else dao.upsertConversations(listOf(ConversationEntity(uid, userUid, "", "", "", "", "", System.currentTimeMillis(), 0, false)))
        return uid
    }

    fun refresh() {
        refreshing.value = true
        viewModelScope.launch {
            try {
                val heads = chat.heads()
                val cached = dao.lastMessageUids()
                val (same, changed) = heads.partition { cached[it.uid] == it.lastMessageUid }
                same.forEach { dao.updateHead(it.uid, it.unread, it.online, it.lastDate) }
                changed.chunked(30).forEach { batch -> dao.upsertConversations(chat.cards(batch).map { it.entity() }) }
                error.value = null
            } catch (e: Exception) {
                error.value = e.toString()
            }
            refreshing.value = false
        }
    }
}

class ThreadViewModel(private val chat: Chat, private val dao: ChatDao, private val uid: String) : ViewModel() {
    val myUid = chat.myUid
    val messages = dao.messages(uid).stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())
    val conversation = MutableStateFlow<ConversationEntity?>(null)
    val hasMore = MutableStateFlow(false)
    val typing = MutableStateFlow(false)
    val error = MutableStateFlow<String?>(null)
    private var loadingOlder = false
    private var typingReset: Job? = null
    private var lastTypingSent = 0L

    init {
        guarded {
            val c = dao.conversation(uid)
            conversation.value = c
            val t = chat.base(uid)
            dao.upsertMessages(t.messages.map { it.entity() })
            hasMore.value = t.hasMore
            chat.notifications().filter { it.userUid == c.userUid }.collect { e ->
                when (e.type) {
                    "chat_writing" -> showTyping()
                    "chat_read" -> dao.markRead(uid, myUid, e.lastMessageId)
                    else -> newer()
                }
            }
        }
    }

    private fun guarded(block: suspend () -> Unit) = viewModelScope.launch {
        try {
            block()
        } catch (e: Exception) {
            error.value = e.toString()
        }
    }

    private fun showTyping() {
        typing.value = true
        typingReset?.cancel()
        typingReset = viewModelScope.launch {
            delay(11_000)
            typing.value = false
        }
    }

    private suspend fun newer() {
        val fresh = chat.newer(uid, messages.value.first().core())
        dao.upsertMessages(fresh.map { it.entity() })
        val incoming = fresh.filter { it.senderUid != myUid }
        if (incoming.isNotEmpty()) {
            typing.value = false
            chat.markRead(conversation.value!!.userUid, incoming.maxOf { it.id })
        }
    }

    fun older() {
        if (loadingOlder || !hasMore.value) return
        loadingOlder = true
        guarded {
            val t = chat.previous(uid, messages.value.last().core())
            dao.upsertMessages(t.messages.map { it.entity() })
            hasMore.value = t.hasMore
            loadingOlder = false
        }
    }

    fun onInput() {
        val c = conversation.value ?: return
        val now = System.currentTimeMillis()
        if (!c.online || now - lastTypingSent < 4000) return
        lastTypingSent = now
        guarded { chat.typing(c.userUid) }
    }

    fun send(text: String, replyTo: MessageEntity?) = guarded {
        chat.send(uid, conversation.value!!.userUid, text, replyTo?.core())
        newer()
    }

    fun delete(m: MessageEntity) = guarded {
        chat.delete(uid, conversation.value!!.userUid, m.core())
        dao.upsertMessages(listOf(m.copy(deleted = true)))
    }
}
