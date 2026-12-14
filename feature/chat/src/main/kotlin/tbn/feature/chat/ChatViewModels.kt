package tbn.feature.chat

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import tbn.core.Chat
import tbn.core.Message

class ConversationsViewModel(private val chat: Chat, private val dao: ChatDao) : ViewModel() {
    val conversations = dao.conversations().stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), null)
    val refreshing = MutableStateFlow(false)
    val error = MutableStateFlow<String?>(null)

    init {
        refresh()
        viewModelScope.launch { chat.notifications().collect { refresh() } }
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
    val error = MutableStateFlow<String?>(null)
    private var loadingOlder = false

    init {
        guarded {
            conversation.value = dao.conversation(uid)
            val t = chat.base(uid)
            dao.upsertMessages(t.messages.map { it.entity() })
            hasMore.value = t.hasMore
            chat.notifications().collect { newer() }
        }
    }

    private fun guarded(block: suspend () -> Unit) = viewModelScope.launch {
        try {
            block()
        } catch (e: Exception) {
            error.value = e.toString()
        }
    }

    private fun MessageEntity.core() = Message(id, conversationUid, senderUid, date, text, type, read)

    private suspend fun newer() {
        dao.upsertMessages(chat.newer(uid, messages.value.first().core()).map { it.entity() })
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

    fun send(text: String) = guarded {
        chat.send(uid, conversation.value!!.userUid, text)
        newer()
    }
}
