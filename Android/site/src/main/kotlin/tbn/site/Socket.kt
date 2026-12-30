package tbn.site

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.put
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import tbn.core.ChatEvent
import tbn.core.Event

private const val SITE_NAME = "lespompeurs"

class Socket(private val s: Session) {
    val events = MutableSharedFlow<ChatEvent>(extraBufferCapacity = 16, onBufferOverflow = BufferOverflow.DROP_OLDEST)
    /** Whose chat an own message, flash or removal changed. */
    val touched = MutableSharedFlow<String>(extraBufferCapacity = 16, onBufferOverflow = BufferOverflow.DROP_OLDEST)
    val connected = MutableStateFlow(false)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val tokenLock = Mutex()
    @Volatile private var ws: WebSocket? = null
    @Volatile private var lastPing = 0L
    @Volatile private var watchdog: Job? = null
    private var token = ""
    private var expiration = 0L

    private suspend fun emit(event: String, channelUid: String, extra: Map<String, JsonElement> = emptyMap()): Boolean {
        val socket = ws ?: return false
        val data = tokenLock.withLock {
            if (expiration - 30 <= System.currentTimeMillis() / 1000) {
                val r = s.post("api/chat/get_node_token")
                token = r.str("token")
                expiration = r.str("expiration").toLong()
            }
            buildJsonObject {
                put("channelID", "$SITE_NAME|U|$channelUid")
                extra.forEach { (k, v) -> put(k, v) }
                put("memberUID", s.uid.value)
                put("site_name", SITE_NAME)
                put("token", token)
                put("expiration", expiration)
            }
        }
        return socket.send("42[\"$event\",$data]")
    }

    private suspend fun tryEmit(event: String, channelUid: String, extra: Map<String, JsonElement> = emptyMap()) = try {
        emit(event, channelUid, extra)
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        false
    }

    /** Best effort: the HTTP call already did the work. */
    suspend fun notify(userUid: String, type: String, vars: JsonElement = JsonNull) {
        if (type == Event.MESSAGE || type == Event.FLASH || type == Event.DELETED) touched.tryEmit(userUid)
        tryEmit("notificationsUpdated", userUid, mapOf("type" to JsonPrimitive(type), "vars" to vars))
    }

    @Synchronized
    fun start() {
        if (ws != null) return
        val req = Request.Builder().url("https://socket.theblowers.com/socket.io/?EIO=4&transport=websocket").header("Origin", ORIGIN).build()
        ws = s.client.newWebSocket(req, object : WebSocketListener() {
            override fun onMessage(webSocket: WebSocket, text: String) {
                if (webSocket !== ws) return
                when {
                    text == "2" -> {
                        lastPing = System.nanoTime()
                        webSocket.send("3")
                    }
                    text.startsWith("0") -> {
                        val o = json.parseToJsonElement(text.substring(1)) as? JsonObject ?: return
                        val window = (o.str("pingInterval").toLongOrNull() ?: return) + (o.str("pingTimeout").toLongOrNull() ?: return)
                        startWatchdog(webSocket, window)
                        webSocket.send("40")
                    }
                    text.startsWith("40") -> scope.launch { if (!tryEmit("subscribeChannel", s.uid.value)) dropped(webSocket) }
                    text.startsWith("42") -> onEvent(text)
                }
            }

            override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) = dropped(webSocket)

            override fun onClosed(webSocket: WebSocket, code: Int, reason: String) = dropped(webSocket)
        })
    }

    private fun onEvent(text: String) {
        val a = json.parseToJsonElement(text.substring(2)) as? JsonArray ?: return
        when ((a.firstOrNull() as? JsonPrimitive)?.contentOrNull) {
            "subscribeChannel:success" -> {
                s.log?.invoke("SOCKET subscribed")
                connected.value = true
            }
            "notificationsUpdated" -> {
                val d = a.getOrNull(1) as? JsonObject ?: return
                // The site reads the chat on each of its webcam_request_ events too.
                val type = d.str("type").ifEmpty { return }.let { if (it.startsWith("webcam_request_")) Event.MESSAGE else it }
                val vars = d["vars"] as? JsonObject
                events.tryEmit(
                    ChatEvent(type, d.str("memberUID"), vars?.str("last_message_id")?.toLongOrNull() ?: 0, vars?.str("post_id").orEmpty(), vars?.str("newReacts").orEmpty(), vars?.str("translation").orEmpty())
                )
            }
        }
    }

    /** No ping within pingInterval + pingTimeout: the connection is dead even if TCP has not noticed. */
    private fun startWatchdog(webSocket: WebSocket, windowMs: Long) {
        lastPing = System.nanoTime()
        watchdog?.cancel()
        watchdog = scope.launch {
            // Sleep to the deadline; no periodic wake-ups.
            while (isActive && webSocket === ws) {
                val left = windowMs - (System.nanoTime() - lastPing) / 1_000_000
                if (left > 0) {
                    delay(left + 1_000)
                    continue
                }
                s.log?.invoke("SOCKET no ping for $windowMs ms, dropping")
                dropped(webSocket)
            }
        }
    }

    @Synchronized
    private fun dropped(webSocket: WebSocket) {
        if (ws !== webSocket) return
        ws = null
        webSocket.cancel()
        watchdog?.cancel()
        connected.value = false
    }

    /** Signed out: the token belonged to that session. */
    fun reset() {
        stop()
        expiration = 0
    }

    @Synchronized
    fun stop() {
        val w = ws ?: return
        ws = null
        w.close(1000, null)
        watchdog?.cancel()
        connected.value = false
    }
}
