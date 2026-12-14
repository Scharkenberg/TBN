package tbn.site

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.contentOrNull
import tbn.core.SessionExpired
import tbn.core.SiteError
import kotlinx.serialization.json.decodeFromJsonElement
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.Cache
import okhttp3.Cookie
import okhttp3.brotli.BrotliInterceptor
import java.util.concurrent.TimeUnit
import okhttp3.CookieJar
import okhttp3.FormBody
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.File
import java.security.MessageDigest
import java.util.TimeZone

const val USER_AGENT =
    "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/158.0.0.0 Safari/537.36 Edg/158.0.0.0"

val BASE = "https://www.theblowers.com/".toHttpUrl()

fun JsonObject.str(key: String) = getValue(key).jsonPrimitive.content

val json = Json {
    ignoreUnknownKeys = true
    isLenient = true
    coerceInputValues = true
    explicitNulls = false
}

class FileCookieJar(private val file: File) : CookieJar {
    private val cookies = mutableMapOf<String, Cookie>()

    init {
        if (file.exists()) file.readLines().forEach { line ->
            Cookie.parse(BASE, line)?.let { cookies[key(it)] = it }
        }
    }

    private fun key(c: Cookie) = "${c.domain}|${c.path}|${c.name}"

    @Synchronized
    override fun saveFromResponse(url: HttpUrl, cookies: List<Cookie>) {
        cookies.forEach { this.cookies[key(it)] = it }
        file.writeText(this.cookies.values.joinToString("\n") { "$it; domain=${it.domain}" })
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

class Session(cookieFile: File, cacheDir: File? = null) {
    val cookies = FileCookieJar(cookieFile)

    @Volatile
    private var csrf = ""

    var myUid = ""

    /** Debug builds set this to log requests and socket state; null in release. */
    @Volatile var log: ((String) -> Unit)? = null

    /** Last dispo_now seen in any update_status reply; saves a request when Settings opens. */
    @Volatile var dispoNow: Boolean? = null

    /** Set when the server answers connection_needed; the UI routes back to login. */
    val expired = kotlinx.coroutines.flow.MutableStateFlow(false)

    val client: OkHttpClient = OkHttpClient.Builder()
        .cookieJar(cookies)
        .connectTimeout(10, TimeUnit.SECONDS)
        .readTimeout(20, TimeUnit.SECONDS)
        .writeTimeout(30, TimeUnit.SECONDS)
        // Honours the server's cache headers only; one-time-token popins and API posts are not cacheable.
        .apply { if (cacheDir != null) cache(Cache(File(cacheDir, "http"), 8L shl 20)) }
        .addInterceptor(BrotliInterceptor)
        .addInterceptor { chain ->
            val req = chain.request()
            val b = req.newBuilder().header("User-Agent", USER_AGENT)
            if (req.url.host == BASE.host) {
                b.header("Origin", "https://www.theblowers.com")
                    .header("Referer", "https://www.theblowers.com/")
                if (req.method == "POST" || req.url.encodedPath.startsWith("/version5/popins/")) b.header("X-Requested-With", "XMLHttpRequest")
                if (csrf.isNotEmpty()) b.header("X-CSRF-TOKEN", csrf)
            }
            val res = chain.proceed(b.build())
            log?.invoke("HTTP ${req.method} ${req.url.host}${req.url.encodedPath} ${res.code} ${if (res.networkResponse == null) "cache" else res.networkResponse!!.header("Content-Encoding") ?: "identity"}")
            res
        }
        .build()

    fun get(path: String): String = client.newCall(Request.Builder().url(BASE.resolve(path)!!).build()).execute().use {
        check(it.isSuccessful) { "GET $path → ${it.code}" }
        it.body!!.string()
    }

    suspend fun getAsync(path: String) = withContext(Dispatchers.IO) { get(path) }

    fun postRaw(path: String, fields: List<Pair<String, String>>): String {
        val body = FormBody.Builder().apply { fields.forEach { (k, v) -> add(k, v) } }.build()
        val req = Request.Builder().url(BASE.resolve(path)!!).post(body).build()
        return client.newCall(req).execute().use {
            check(it.isSuccessful) { "POST $path → ${it.code}" }
            it.body!!.string()
        }
    }

    /** Raw body POST (the site's audio upload sends the file itself as the body). */
    suspend fun postBytes(path: String, bytes: ByteArray, mime: String): JsonObject = withContext(Dispatchers.IO) {
        if (csrf.isEmpty()) refreshTokens()
        val req = Request.Builder().url(BASE.resolve(path)!!).post(bytes.toRequestBody(mime.toMediaType())).build()
        client.newCall(req).execute().use {
            check(it.isSuccessful) { "POST $path → ${it.code}" }
            json.parseToJsonElement(it.body!!.string()).jsonObject["results"] as? JsonObject ?: throw SiteError("unexpected reply")
        }
    }

    suspend fun post(path: String, vararg fields: Pair<String, Any>): JsonObject = post(path, fields.toList())

    suspend fun post(path: String, fields: List<Pair<String, Any>>): JsonObject = withContext(Dispatchers.IO) {
        if (csrf.isEmpty()) refreshTokens()
        val flat = fields.flatMap { (k, v) ->
            if (v is List<*>) v.map { "$k[]" to it.toString() } else listOf(k to v.toString())
        }
        val results = json.parseToJsonElement(postRaw(path, flat)).jsonObject["results"] as? JsonObject ?: throw SiteError("unexpected reply")
        val error = (results["error"] as? kotlinx.serialization.json.JsonPrimitive)?.contentOrNull.orEmpty()
        // With error_fields the site rejects this one call's parameters (getPredefMessages does so); the session itself is fine.
        if (error == "connection_needed" && "error_fields" in results) throw SiteError("not available")
        if (error == "connection_needed") {
            expired.value = true
            throw SessionExpired()
        }
        if (error.isNotEmpty() && error != "0" && error != "false") log?.invoke("SITE error on $path: ${results.toString().take(200)}")
        if (error.isNotEmpty() && error != "0" && error != "false") throw SiteError((results["error_message"] as? kotlinx.serialization.json.JsonPrimitive)?.contentOrNull ?: error)
        results
    }

    inline fun <reified T> decode(e: JsonElement): T = json.decodeFromJsonElement(e)

    private fun tokens(): Map<String, String> =
        Regex("\"(\\w+)\":\"([^\"]*)\"").findAll(get("runtime_tokens?v=3")).associate { it.groupValues[1] to it.groupValues[2] }

    private val tokenLock = kotlinx.coroutines.sync.Mutex()
    private var tokensAt = 0L

    /** Concurrent callers (resume and the first POST at cold start) share one fetch. */
    suspend fun refreshTokens() = withContext(Dispatchers.IO) {
        tokenLock.lock()
        try {
            if (csrf.isNotEmpty() && System.currentTimeMillis() - tokensAt < 5_000) return@withContext
            csrf = tokens().getValue("csrf_token")
            tokensAt = System.currentTimeMillis()
        } finally {
            tokenLock.unlock()
        }
    }

    suspend fun login(email: String, password: String) = withContext(Dispatchers.IO) {
        cookies.clear()
        csrf = ""
        get("en/login")
        val t = tokens()
        csrf = t.getValue("csrf_token")
        val r = post(

            "api/users/login",
            "action" to "connection",
            "connection" to 1,
            "email" to email,
            "password" to password,
            "auto" to 1,
            "sig" to t.getValue("login_sig"),
            *proof().toTypedArray(),
        )
        if (r["complete"]?.jsonPrimitive?.content != "1") throw SiteError(r["error_message"]?.jsonPrimitive?.content ?: "login failed")
        expired.value = false
        refreshTokens()
    }

    fun proof(): List<Pair<String, Any>> {
        val now = System.currentTimeMillis()
        val hash = csrf.take(10).sumOf { it.code }
        val nonce = generateSequence(0) { it + 1 }.first { sha256("${csrf}_${now}_$it").startsWith("000") }
        return listOf("fp" to fingerprint(), "js_ts" to now, "js_proof" to hash.toLong() * now, "js_nonce" to nonce, "csrf_token" to csrf)
    }

    private fun sha256(s: String) =
        MessageDigest.getInstance("SHA-256").digest(s.toByteArray()).joinToString("") { "%02x".format(it) }

    fun fingerprint(): String {
        val tz = TimeZone.getDefault()
        val offset = -tz.getOffset(System.currentTimeMillis()) / 60000
        return "1920,1032,1920,1080,24,1920,945,1920,945,1920,1032,1,$offset,0,8,8,0,1,1,Win32,en-US|en," +
            "ANGLE (Intel  Intel(R) UHD Graphics (0x00009A49) Direct3D11 vs_5_0 ps_5_0  D3D11),${tz.id},8,1,1,0,0,1,0,1,4g,50,10,0," +
            "Windows,Chromium~158|Microsoft Edge~158|Not)A;Brand~99,Google Inc. (Intel),0,0,1,5"
    }
}
