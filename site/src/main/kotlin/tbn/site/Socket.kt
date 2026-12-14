package tbn.site

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import tbn.core.ChatEvent

private const val SITE_NAME = "lespompeurs"

class Socket(private val s: Session) {
    val events = MutableSharedFlow<ChatEvent>(extraBufferCapacity = 16)
    val connected = MutableStateFlow(false)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val tokenLock = Mutex()
    @Volatile private var ws: WebSocket? = null
    @Volatile private var lastPing = 0L
    private var watchdog: Job? = null
    private var token = ""
    private var expiration = 0L

    private suspend fun validToken() = tokenLock.withLock {
        if (expiration - 30 > System.currentTimeMillis() / 1000) return@withLock
        val r = s.post("api/chat/get_node_token")
        token = r.str("token")
        expiration = r.str("expiration").toLong()
    }

    private suspend fun emit(event: String, channelUid: String, extra: Map<String, JsonElement> = emptyMap()): Boolean {
        val socket = ws ?: return false
        validToken()
        val data = tokenLock.withLock {
            buildJsonObject {
                put("channelID", "$SITE_NAME|U|$channelUid")
                extra.forEach { (k, v) -> put(k, v) }
                put("memberUID", s.myUid)
                put("site_name", SITE_NAME)
                put("token", token)
                put("expiration", expiration)
            }
        }
        return socket.send("42[\"$event\",$data]")
    }

    /** Best effort: the HTTP call before a notify has already done the work, so a dead socket must not fail it. */
    suspend fun notify(userUid: String, type: String, vars: JsonElement = JsonNull) {
        runCatching { emit("notificationsUpdated", userUid, mapOf("type" to JsonPrimitive(type), "vars" to vars)) }
    }

    @Synchronized
    fun start() {
        if (ws != null) return
        val req = Request.Builder()
            .url("https://socket.theblowers.com/socket.io/?EIO=4&transport=websocket")
            .header("Origin", "https://www.theblowers.com")
            .build()
        ws = s.client.newWebSocket(req, object : WebSocketListener() {
            override fun onMessage(webSocket: WebSocket, text: String) {
                if (webSocket !== ws) return
                when {
                    text == "2" -> {
                        lastPing = System.currentTimeMillis()
                        webSocket.send("3")
                    }
                    text.startsWith("0") -> {
                        val o = json.parseToJsonElement(text.substring(1)).jsonObject
                        watch(webSocket, o.getValue("pingInterval").jsonPrimitive.content.toLong() + o.getValue("pingTimeout").jsonPrimitive.content.toLong())
                        webSocket.send("40")
                    }
                    text.startsWith("40") -> scope.launch { if (!runCatching { emit("subscribeChannel", s.myUid) }.getOrDefault(false)) gone(webSocket) }
                    text.startsWith("42") -> onEvent(text)
                }
            }

            override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) = gone(webSocket)

            override fun onClosed(webSocket: WebSocket, code: Int, reason: String) = gone(webSocket)
        })
    }

    private fun onEvent(text: String) {
        val a = json.parseToJsonElement(text.substring(2)).jsonArray
        when (a[0].jsonPrimitive.content) {
            "subscribeChannel:success" -> {
                s.log?.invoke("SOCKET subscribed")
                connected.value = true
            }
            "notificationsUpdated" -> {
                val d = a[1].jsonObject
                val vars = d["vars"] as? JsonObject
                events.tryEmit(
                    ChatEvent(
                        d.getValue("type").jsonPrimitive.content,
                        d["memberUID"]?.jsonPrimitive?.content.orEmpty(),
                        vars?.get("last_message_id")?.jsonPrimitive?.longOrNull ?: 0,
                        vars?.get("post_id")?.jsonPrimitive?.content.orEmpty(),
                    )
                )
            }
        }
    }

    /** No server ping within pingInterval + pingTimeout means the connection is dead even if TCP has not noticed. */
    private fun watch(webSocket: WebSocket, windowMs: Long) {
        lastPing = System.currentTimeMillis()
        watchdog?.cancel()
        watchdog = scope.launch {
            // Sleeps until the ping deadline instead of waking every few seconds (matters with Live messages and the screen off).
            while (isActive && webSocket === ws) {
                val left = lastPing + windowMs - System.currentTimeMillis()
                if (left > 0) {
                    delay(left + 1_000)
                    continue
                }
                run {
                    s.log?.invoke("SOCKET no ping for ${windowMs} ms, dropping")
                    webSocket.cancel()
                    gone(webSocket)
                }
            }
        }
    }

    @Synchronized
    private fun gone(webSocket: WebSocket) {
        if (ws !== webSocket) return
        ws = null
        watchdog?.cancel()
        connected.value = false
    }

    @Synchronized
    fun stop() {
        val w = ws ?: return
        w.close(1000, null)
        gone(w)
    }
}
