package tbn.site

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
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
    private var ws: WebSocket? = null
    private var token = ""
    private var expiration = 0L

    private suspend fun validToken() {
        if (expiration - 30 > System.currentTimeMillis() / 1000) return
        val r = s.post("api/chat/get_node_token")
        token = r.str("token")
        expiration = r.str("expiration").toLong()
    }

    private suspend fun emit(event: String, channelUid: String, extra: Map<String, JsonElement> = emptyMap()) {
        validToken()
        val data = buildJsonObject {
            put("channelID", "$SITE_NAME|U|$channelUid")
            extra.forEach { (k, v) -> put(k, v) }
            put("memberUID", s.myUid)
            put("site_name", SITE_NAME)
            put("token", token)
            put("expiration", expiration)
        }
        ws!!.send("42[\"$event\",$data]")
    }

    suspend fun notify(userUid: String, type: String, vars: JsonElement = JsonNull) =
        emit("notificationsUpdated", userUid, mapOf("type" to kotlinx.serialization.json.JsonPrimitive(type), "vars" to vars))

    fun start() {
        if (ws != null) return
        val req = Request.Builder()
            .url("https://socket.theblowers.com/socket.io/?EIO=4&transport=websocket")
            .header("Origin", "https://www.theblowers.com")
            .build()
        ws = s.client.newWebSocket(req, object : WebSocketListener() {
            override fun onMessage(webSocket: WebSocket, text: String) {
                when {
                    text == "2" -> webSocket.send("3")
                    text.startsWith("0") -> webSocket.send("40")
                    text.startsWith("40") -> scope.launch { emit("subscribeChannel", s.myUid) }.also { connected.value = true }
                    text.startsWith("42") -> {
                        val a = json.parseToJsonElement(text.substring(2)).jsonArray
                        if (a[0].jsonPrimitive.content == "notificationsUpdated") {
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
            }

            override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) = gone(webSocket)

            override fun onClosed(webSocket: WebSocket, code: Int, reason: String) = gone(webSocket)
        })
    }

    private fun gone(webSocket: WebSocket) {
        if (ws !== webSocket) return
        ws = null
        connected.value = false
    }

    fun stop() {
        ws?.close(1000, null)
        ws = null
        connected.value = false
    }
}
