package tbn.site

import java.io.IOException
import java.math.BigInteger
import java.security.interfaces.ECPublicKey
import java.security.KeyPairGenerator
import java.security.SecureRandom
import java.security.spec.ECGenParameterSpec
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject
import kotlinx.serialization.Serializable
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okio.ByteString.Companion.toByteString
import tbn.core.SiteError

/** The site's key for its pushes, public in its page: a push subscription is made for it. */
const val PUSH_KEY = "BLKyW8gT1A1cbCz_IY0CSFkTs1XJJVIDg2OPJNZCRj4N2PPOBTHwBhwQW5LORCKZ5KXZaloGOt477UJCecfqV1U"

/** One registration for the site's pushes: a Firebase installation ([fid], [refresh]) and the [token] the site sends to. */
@Serializable
class PushToken(val fid: String, val refresh: String, val endpoint: String, val p256dh: String, val auth: String, val token: String) {
    fun stored() = json.encodeToString(serializer(), this)
}

/** What [PushToken.stored] made. */
fun pushToken(stored: String) = json.decodeFromString(PushToken.serializer(), stored)

/**
 * The site's own pushes (Firebase Cloud Messaging), registered for as its page does in a browser, with the settings in that page. What a push says is
 * encrypted for keys that are thrown away here: it only tells that something is new, and the site is asked what.
 */
class SitePush(private val s: Session) {
    // Google's servers: none of the site's cookies or headers.
    private val http by lazy { OkHttpClient.Builder().apply { offline?.let(::addInterceptor) }.build() }

    private suspend fun ask(url: String, method: String, body: JsonObject? = null, vararg headers: Pair<String, String>): JsonObject {
        val request = Request.Builder().url(url).header("x-goog-api-key", API_KEY).method(method, body?.toString()?.toRequestBody("application/json".toMediaType()))
        headers.forEach { (k, v) -> request.header(k, v) }
        return withContext(Dispatchers.IO) {
            http.newCall(request.build()).execute().use {
                if (!it.isSuccessful) throw SiteError("Google refused (${it.code})")
                json.parseToJsonElement(it.body!!.string()).jsonObject
            }
        }
    }

    /** Google's token for [endpoint] (from Play services), told to the site and switched on there. */
    suspend fun register(endpoint: String): PushToken {
        val random = SecureRandom()
        fun bytes(n: Int) = ByteArray(n).also(random::nextBytes)
        // An installation id: 17 random bytes that begin with the bits 0111, of which 22 characters are sent.
        val id = bytes(17).also { it[0] = (0x70 or (it[0].toInt() and 0x0f)).toByte() }.base64().take(22)
        val made = ask(INSTALLATIONS, "POST", buildJsonObject {
            put("fid", id)
            put("authVersion", "FIS_v2")
            put("appId", APP_ID)
            put("sdkVersion", "w:0.6.9")
        })
        val point = (KeyPairGenerator.getInstance("EC").apply { initialize(ECGenParameterSpec("secp256r1")) }.generateKeyPair().public as ECPublicKey).w
        fun coordinate(n: BigInteger) = n.toByteArray().let { if (it.size > 32) it.copyOfRange(it.size - 32, it.size) else ByteArray(32 - it.size) + it }
        val draft = PushToken(made.str("fid"), made.str("refreshToken"), endpoint, (byteArrayOf(4) + coordinate(point.affineX) + coordinate(point.affineY)).base64(), bytes(16).base64(), "")
        return draft.with(ask(REGISTRATIONS, "POST", draft.web(), FIS to "FIS " + made.getValue("authToken").jsonObject.str("token"))).also { announce(it) }
    }

    /** The same registration, kept alive; the token may be a new one. */
    suspend fun renew(t: PushToken): PushToken = t.with(ask("$REGISTRATIONS/${t.token}", "PATCH", t.web(), auth(t))).also { announce(it) }

    /** Off on the site, as far as it answers, and gone at Google: nothing is sent to it any more. */
    suspend fun drop(t: PushToken) {
        try {
            s.post("actions.php", "action" to "firebase_editActviated", "token" to t.token, "value" to 0)
        } catch (e: IOException) {
            // Google below is what counts.
        } catch (e: IllegalStateException) {
        }
        ask("$REGISTRATIONS/${t.token}", "DELETE", null, auth(t))
    }

    private suspend fun announce(t: PushToken) {
        val answer = s.post("actions.php", "action" to "firebase_registerToken", "token" to t.token).done()
        if (answer.str("activated") != "1") s.post("actions.php", "action" to "firebase_editActviated", "token" to t.token, "value" to 1).done()
    }

    private suspend fun auth(t: PushToken) = FIS to "FIS " + ask(
        "$INSTALLATIONS/${t.fid}/authTokens:generate", "POST", buildJsonObject { putJsonObject("installation") { put("sdkVersion", "w:0.6.9") } }, "Authorization" to "FIS_v2 ${t.refresh}",
    ).str("token")

    private fun PushToken.web() = buildJsonObject {
        putJsonObject("web") {
            put("endpoint", endpoint)
            put("p256dh", p256dh)
            put("auth", auth)
            put("applicationPubKey", PUSH_KEY)
        }
    }

    private fun PushToken.with(answer: JsonObject) =
        PushToken(fid, refresh, endpoint, p256dh, auth, answer.str("token").ifEmpty { throw SiteError("Google sent no token") })

    private fun ByteArray.base64() = toByteString().base64Url().trimEnd('=')

    private companion object {
        const val API_KEY = "AIzaSyAOblqoGFXIzg8UJVK-MIWgYqa7d9ic5m8"
        const val APP_ID = "1:246145591535:web:b151339a59bf1cff16131a"
        const val PROJECT = "lespompeurs-f579a"
        const val INSTALLATIONS = "https://firebaseinstallations.googleapis.com/v1/projects/$PROJECT/installations"
        const val REGISTRATIONS = "https://fcmregistrations.googleapis.com/v1/projects/$PROJECT/registrations"
        const val FIS = "x-goog-firebase-installations-auth"
    }
}
