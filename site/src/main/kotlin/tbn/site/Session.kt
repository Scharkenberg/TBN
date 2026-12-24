package tbn.site

import java.io.File
import java.io.IOException
import java.security.MessageDigest
import java.util.concurrent.TimeUnit
import java.util.TimeZone
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlin.math.abs
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.decodeFromJsonElement
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import okhttp3.brotli.BrotliInterceptor
import okhttp3.Cache
import okhttp3.CacheControl
import okhttp3.Call
import okhttp3.Callback
import okhttp3.Cookie
import okhttp3.CookieJar
import okhttp3.FormBody
import okhttp3.HttpUrl
import okhttp3.Interceptor
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody
import okhttp3.RequestBody.Companion.asRequestBody
import okhttp3.Response
import org.jsoup.nodes.Element
import tbn.core.Rejected
import tbn.core.SessionExpired
import tbn.core.SITE
import tbn.core.SiteError

const val USER_AGENT =
    "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/158.0.0.0 Safari/537.36 Edg/158.0.0.0"

const val ORIGIN = SITE

val BASE = "$ORIGIN/".toHttpUrl()

val json = Json {
    ignoreUnknownKeys = true
    coerceInputValues = true
}

fun JsonObject.str(key: String) = (this[key] as? JsonPrimitive)?.contentOrNull.orEmpty()

fun JsonObject.done() = apply { if (str("complete") != "1") throw SiteError(str("error_message").ifEmpty { "Not accepted" }) }

inline fun <reified T> JsonElement.decode(): T = json.decodeFromJsonElement(this)

fun Element?.need(what: String) = this ?: throw SiteError("$what not available")

class FileCookieJar(private val file: File) : CookieJar {
    private val cookies = mutableMapOf<String, Cookie>()

    init {
        if (file.exists()) file.readLines().forEach { line -> Cookie.parse(BASE, line)?.let { cookies[key(it)] = it } }
    }

    private fun key(c: Cookie) = "${c.domain}|${c.path}|${c.name}"

    /** Written to a temp file and renamed, so a kill mid-write cannot lose the session. */
    @Synchronized
    override fun saveFromResponse(url: HttpUrl, cookies: List<Cookie>) {
        val now = System.currentTimeMillis()
        // Most answers only set the same cookies again, a moment longer: not worth a write until a tenth of their time is gained.
        val changed = cookies.filter { c ->
            val old = this.cookies[key(c)]
            if (old == null) c.expiresAt > now else old.value != c.value || abs(c.expiresAt - old.expiresAt) * 10 > c.expiresAt - now
        }
        if (changed.isEmpty()) return
        changed.forEach { this.cookies[key(it)] = it }
        this.cookies.values.removeAll { it.expiresAt <= now }
        val tmp = File(file.path + ".tmp")
        tmp.writeText(this.cookies.values.joinToString("\n") { "$it; domain=${it.domain}" })
        if (!tmp.renameTo(file)) {
            file.delete()
            tmp.renameTo(file)
        }
    }

    @Synchronized
    override fun loadForRequest(url: HttpUrl): List<Cookie> {
        val now = System.currentTimeMillis()
        return cookies.values.filter { it.expiresAt > now && it.matches(url) }
    }

    @Synchronized
    fun clear() {
        cookies.clear()
        file.delete()
    }
}

/** Cancelling the coroutine cancels the request. */
private fun headOf(source: okio.BufferedSource, until: String) = buildString {
    while (true) {
        val line = source.readUtf8Line() ?: break
        append(line).append('\n')
        if (until in line) break
    }
}

/** The body as text; with [until], only up to the first line containing it (the rest is not downloaded). */
private suspend fun Call.text(until: String? = null): String = suspendCancellableCoroutine { c ->
    c.invokeOnCancellation { cancel() }
    enqueue(object : Callback {
        override fun onFailure(call: Call, e: IOException) = c.resumeWithException(e)

        override fun onResponse(call: Call, response: Response) = response.use {
            if (!it.isSuccessful) c.resumeWithException(IOException("${call.request().method} ${call.request().url.encodedPath} → ${it.code}"))
            else try {
                c.resume(if (until == null) it.body!!.string() else headOf(it.body!!.source(), until))
            } catch (e: IOException) {
                c.resumeWithException(e)
            }
        }
    })
}

private const val CSRF = "X-CSRF-TOKEN"

/** Off the caller's thread, which is the one that draws: answers are read and taken apart here. */
internal suspend fun <T> parsing(block: suspend CoroutineScope.() -> T): T = withContext(Dispatchers.Default, block)

private val tokenPair = Regex("\"(\\w+)\":\"([^\"]*)\"")

/**
 * What someone waits for goes first. While a message is sent or a chat read, and that takes longer than a moment, pictures and videos
 * pause (new ones and those half loaded): on a slow connection it has the line to itself, on a fast one it is over before they notice.
 */
class RightOfWay {
    private var running = 0
    @Volatile private var since = 0L

    suspend fun <T> first(block: suspend () -> T): T {
        synchronized(this) { if (running++ == 0) since = System.nanoTime() }
        try {
            return block()
        } finally {
            synchronized(this) { if (--running == 0) since = 0 }
        }
    }

    /** On a download's own thread. Never for long: what hangs must not hold up the rest. */
    fun giveWay() {
        while (since.let { it != 0L && (System.nanoTime() - it) / 1_000_000 in 300..8_000 }) Thread.sleep(50)
    }
}

/** The demo build's: answers every request itself, so none goes out. Set before the first [Session]. */
var offline: Interceptor? = null

class Session(cookieFile: File, cacheDir: File) {
    val cookies = FileCookieJar(cookieFile)

    @Volatile
    private var csrf = ""
    private var tokensAt = 0L
    private val tokenLock = Mutex()

    /** The signed-in member's uid; empty when signed out. */
    val uid = MutableStateFlow("")

    /** Set in debug builds. */
    @Volatile var log: ((String) -> Unit)? = null

    /** dispo_now from the last update_status reply. */
    @Volatile var dispoNow: Boolean? = null

    val way = RightOfWay()

    /** Set on connection_needed. */
    val expired = MutableStateFlow(false)

    /** Built on first use, off the main thread (the app warms it on a background thread at start). */
    val client: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .cookieJar(cookies)
            .connectTimeout(10, TimeUnit.SECONDS)
            .readTimeout(20, TimeUnit.SECONDS)
            .writeTimeout(30, TimeUnit.SECONDS)
            // A send must never be repeated by the client.
            .retryOnConnectionFailure(false)
            // Server cache headers only.
            .cache(Cache(File(cacheDir, "http"), 8L shl 20))
            .addInterceptor(BrotliInterceptor)
            .apply { offline?.let(::addInterceptor) }
            .addInterceptor { chain ->
                val req = chain.request()
                val b = req.newBuilder().header("User-Agent", USER_AGENT)
                if (req.url.host == BASE.host) {
                    b.header("Origin", ORIGIN).header("Referer", "$ORIGIN/")
                    if (req.method == "POST" || req.url.encodedPath.startsWith("/version5/popins/")) b.header("X-Requested-With", "XMLHttpRequest")
                    if (req.header(CSRF) == null && csrf.isNotEmpty()) b.header(CSRF, csrf)
                }
                val res = chain.proceed(b.build())
                log?.let { log ->
                    val encoding = res.networkResponse?.header("Content-Encoding") ?: if (res.networkResponse == null) "cache" else "identity"
                    log("HTTP ${req.method} ${req.url.host}${req.url.encodedPath} ${res.code} $encoding")
                }
                res
            }
            .build()
    }

    /** Calls are created off the main thread, so the lazy client is never built there. */
    private suspend fun newCall(req: Request) = withContext(Dispatchers.IO) { client.newCall(req) }

    suspend fun get(path: String, network: Boolean = false, until: String? = null): String {
        val req = Request.Builder().url(BASE.resolve(path)!!)
        if (network) req.cacheControl(CacheControl.FORCE_NETWORK)
        return newCall(req.build()).text(until)
    }

    suspend fun post(path: String, vararg fields: Pair<String, Any>): JsonObject = post(path, fields.toList())

    suspend fun post(path: String, fields: List<Pair<String, Any>>): JsonObject = call(path, form(fields))

    /** The audio upload sends the file as the body. */
    suspend fun postFile(path: String, file: File, mime: String): JsonObject = call(path, file.asRequestBody(mime.toMediaType()))

    /** For the command-line runner: the raw reply. */
    suspend fun postRaw(path: String, fields: List<Pair<String, Any>>): String = send(path, form(fields))

    private fun form(fields: List<Pair<String, Any>>) = FormBody.Builder().apply {
        fields.forEach { (k, v) -> if (v is List<*>) v.forEach { add("$k[]", it.toString()) } else add(k, v.toString()) }
    }.build()

    /** The raw reply to a POST of [body] (upload chunks, the runner). */
    suspend fun send(path: String, body: RequestBody, token: String = csrf) =
        newCall(Request.Builder().url(BASE.resolve(path)!!).header(CSRF, token).post(body).build()).text()

    private suspend fun call(path: String, body: RequestBody): JsonObject = parsing {
        if (csrf.isEmpty()) refreshTokens()
        val token = csrf
        try {
            results(path, send(path, body, token))
        } catch (e: SessionExpired) {
            // A rotated CSRF token also answers connection_needed: renewed once before giving up, unless another call did so already.
            refreshTokens(token)
            try {
                results(path, send(path, body))
            } catch (e: SessionExpired) {
                expired.value = true
                throw e
            }
        }
    }

    private fun results(path: String, body: String): JsonObject {
        val r = json.parseToJsonElement(body).jsonObject["results"] as? JsonObject ?: throw SiteError("Unexpected reply")
        val error = r.str("error")
        if (error == "connection_needed") throw if ("error_fields" in r) Rejected() else SessionExpired()
        if (error.isEmpty() || error == "0" || error == "false") return r
        log?.invoke("SITE error on $path: $error")
        throw SiteError(r.str("error_message").ifEmpty { "Failed" }, error)
    }

    /** One status post for every caller; also keeps [dispoNow]. */
    suspend fun status(first: Boolean, active: Boolean): JsonObject {
        val r = post("api/users/update_status", "action" to "u_up3", "date" to 0, "first" to first, "user_uid" to uid.value, "get_al" to "", "inactif" to if (active) 0 else 1)
        if ("dispo_now" in r) dispoNow = r.str("dispo_now") == "1"
        return r
    }

    private suspend fun tokens(): Map<String, String> =
        tokenPair.findAll(get("runtime_tokens?v=3", network = true)).associate { it.groupValues[1] to it.groupValues[2] }

    /** Concurrent callers share one fetch. [refused]: the token the site turned down; any other is newer and stays. */
    suspend fun refreshTokens(refused: String? = null) = tokenLock.withLock {
        if (csrf.isNotEmpty() && if (refused != null) csrf != refused else System.currentTimeMillis() - tokensAt < 5_000) return@withLock
        csrf = tokens()["csrf_token"] ?: throw SiteError("No token")
        tokensAt = System.currentTimeMillis()
    }

    /** Under the token lock, so no background post can replace the login token. */
    suspend fun login(email: String, password: String) {
        tokenLock.withLock {
            cookies.clear()
            csrf = ""
            get("en/login")
            val t = tokens()
            csrf = t["csrf_token"] ?: throw SiteError("No token")
            val fields = listOf<Pair<String, Any>>(
                "action" to "connection", "connection" to 1, "email" to email, "password" to password, "auto" to 1,
                "sig" to (t["login_sig"] ?: throw SiteError("No token")),
            ) + proof()
            val r = try {
                results("api/users/login", send("api/users/login", form(fields)))
            } catch (e: SessionExpired) {
                throw SiteError("Sign-in failed")
            }
            if (r.str("complete") != "1") throw SiteError(r.str("error_message").ifEmpty { "Sign-in failed" })
            expired.value = false
            tokensAt = 0
        }
        refreshTokens()
    }

    /** The site's proof of work: a nonce whose SHA-256 starts with three zero hex digits. */
    suspend fun proof(): List<Pair<String, Any>> = withContext(Dispatchers.Default) {
        val now = System.currentTimeMillis()
        val hash = csrf.take(10).sumOf { it.code }
        val md = MessageDigest.getInstance("SHA-256")
        val nonce = generateSequence(0) { it + 1 }.first {
            val d = md.digest("${csrf}_${now}_$it".toByteArray())
            d[0] == 0.toByte() && d[1].toInt() and 0xF0 == 0
        }
        listOf("fp" to fingerprint(), "js_ts" to now, "js_proof" to hash.toLong() * now, "js_nonce" to nonce, "csrf_token" to csrf)
    }

    fun fingerprint(): String {
        val tz = TimeZone.getDefault()
        val offset = -tz.getOffset(System.currentTimeMillis()) / 60000
        return "1920,1032,1920,1080,24,1920,945,1920,945,1920,1032,1,$offset,0,8,8,0,1,1,Win32,en-US|en," +
            "ANGLE (Intel  Intel(R) UHD Graphics (0x00009A49) Direct3D11 vs_5_0 ps_5_0  D3D11),${tz.id},8,1,1,0,0,1,0,1,4g,50,10,0," +
            "Windows,Chromium~158|Microsoft Edge~158|Not)A;Brand~99,Google Inc. (Intel),0,0,1,5"
    }

    /** Signed out: nothing of the previous account stays. */
    fun reset() {
        cookies.clear()
        csrf = ""
        uid.value = ""
        dispoNow = null
        expired.value = false
        client.cache?.evictAll()
    }
}
