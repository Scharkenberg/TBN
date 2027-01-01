package tbn.app

import tbn.feature.chat.Outbox
import tbn.core.SiteError
import tbn.feature.account.AppLock
import android.app.Application
import android.content.BroadcastReceiver
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.media.MediaScannerConnection
import android.net.ConnectivityManager
import android.net.Network
import android.net.Uri
import android.os.BatteryManager
import android.os.Build
import android.os.Environment
import android.os.PowerManager
import android.os.SystemClock
import android.provider.MediaStore
import android.util.Log
import android.webkit.MimeTypeMap
import androidx.compose.runtime.snapshotFlow
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import androidx.core.content.pm.ShortcutManagerCompat
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.ProcessLifecycleOwner
import androidx.media3.database.StandaloneDatabaseProvider
import androidx.media3.datasource.cache.CacheDataSource
import androidx.media3.datasource.cache.LeastRecentlyUsedCacheEvictor
import androidx.media3.datasource.cache.SimpleCache
import androidx.media3.datasource.DefaultDataSource
import androidx.media3.datasource.okhttp.OkHttpDataSource
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.work.WorkManager
import coil3.disk.DiskCache
import coil3.ImageLoader
import coil3.intercept.Interceptor
import coil3.memory.MemoryCache
import coil3.network.okhttp.OkHttpNetworkFetcherFactory
import coil3.request.ImageResult
import coil3.SingletonImageLoader
import java.io.File
import java.io.FilterInputStream
import java.io.InputStream
import java.io.IOException
import java.util.concurrent.ConcurrentHashMap
import java.util.UUID
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.delay
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.Call
import okhttp3.Callback
import okhttp3.Dispatcher
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody
import okhttp3.ResponseBody.Companion.asResponseBody
import okio.Buffer
import okio.buffer
import okio.ForwardingSource
import okio.Path.Companion.toOkioPath
import org.maplibre.android.MapLibre
import org.maplibre.android.module.http.HttpRequestUtil
import org.maplibre.android.offline.OfflineManager
import tbn.core.Storage
import tbn.core.StorageItem
import tbn.design.attempt
import tbn.design.batterySaver
import tbn.design.MediaKind
import tbn.design.UiPrefs
import tbn.feature.account.LOCATION_PREFS
import tbn.feature.account.syncDeviceLocation
import tbn.feature.shared.Located
import tbn.feature.chat.ChatDb
import tbn.site.RightOfWay
import tbn.site.Site

private const val LOG_TAG = "TBN"
/** Marks a player's requests among those of the media client. */
private const val PLAYED = "played"
/** View-once media's private copies, emptied on every app start. */
private const val ONCE_DIR = "once"
private const val IMAGE_CACHE = "image_cache"
private const val MAP_TILES = "maptiles.theblowers.com"

private object StableImageKey : Interceptor {
    override suspend fun intercept(chain: Interceptor.Chain): ImageResult {
        val key = chain.request.data.toString().substringBefore('?')
        return chain.withRequest(chain.request.newBuilder().memoryCacheKey(chain.request.memoryCacheKey ?: key).diskCacheKey(key).build()).proceed()
    }
}

class App : Application(), SingletonImageLoader.Factory, Storage {
    lateinit var site: Site
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    val foreground = MutableStateFlow(false)
    /** The app's own window is on screen; [foreground] also counts a chat's bubble. */
    val mainFront = MutableStateFlow(false)
    /** What [watchNews] has to show over the open app. */
    val toasts = MutableSharedFlow<News>(extraBufferCapacity = 8)
    /** Conversations open in a bubble on screen. */
    val bubblesOpen: MutableSet<String> = ConcurrentHashMap.newKeySet()

    /** A window went: with the last one the lock closes, when set to every time. */
    fun lockIfLeft() {
        if (!mainFront.value && bubblesOpen.isEmpty()) lock.onLeave()
    }

    /** The UI preferences; one instance for the theme, Live and prompts. */
    val uiPrefs by lazy { UiPrefs(this) }

    /** Live messages on; the only writer is [setLive]. */
    val live = MutableStateFlow(false)
    /** Set by the service itself: only while it really runs does Live hold the socket and keep the bursts off. */
    val serviceRunning = MutableStateFlow(false)
    /** The app lock; locked from the process start when on. */
    val lock by lazy { AppLock(this) }

    /**
     * Why live messages pause, or null when they run: battery saver, or the phone in deep sleep. Never while charging.
     * The periodic check covers a pause. Read again at every moment it may have changed (see [readThrift]).
     */
    val thrifty = MutableStateFlow<String?>(null)

    /** Work that needs the socket while nothing else wants it (a reply from the shade): it stays up for them. */
    private val socketHolds = MutableStateFlow(0)

    /**
     * Runs [block] with the socket connected (waiting up to 10 s), so what it emits (the partner's live ping, read
     * receipts) goes out as from the app; without a connection by then it runs anyway, the HTTP part still done.
     */
    suspend fun <T> withSocket(block: suspend () -> T): T {
        socketHolds.update { it + 1 }
        try {
            withTimeoutOrNull(10_000) { site.socket.connected.first { it } }
            return block()
        } finally {
            socketHolds.update { it - 1 }
        }
    }

    /** The power state as it is now: Android's change broadcasts can come late or not at all to a frozen app. */
    fun readThrift() {
        val power = getSystemService(PowerManager::class.java)
        thrifty.value = when {
            getSystemService(BatteryManager::class.java).isCharging -> null
            power.isPowerSaveMode -> "battery saver"
            power.isDeviceIdleMode -> "phone asleep"
            else -> null
        }
        batterySaver.value = thrifty.value == "battery saver"
    }
    /** Members whose chat changed without an event, and whether by a new message: what the status found. */
    val missed = MutableSharedFlow<Pair<String, Boolean>>()

    /** Bumped when the system trims memory; the map drops its avatars. */
    val trimmed = MutableStateFlow(0)
    /** Set while the Chats tab showed in this foreground session; gates the baseline rewrite and the burst. */
    @Volatile var chatsSeen = false
    /** Set by the default-network callback, which reports a connected network at once. */
    private val network = MutableStateFlow(false)
    /** A default network is up. */
    val online: StateFlow<Boolean> = network

    /** No HTTP disk cache: Coil, Media3 and MapLibre keep their own. Its own queue, and way given to the chats (see [RightOfWay]). */
    private val mediaClient by lazy {
        val way = site.session.way
        site.session.client.newBuilder().cache(null).dispatcher(Dispatcher())
            .apply {
                interceptors().add(0) { chain ->
                    way.giveWay()
                    val r = chain.proceed(chain.request())
                    // Once it runs, what a player reads is not held up: the video would stop.
                    if (chain.request().tag() == PLAYED) return@add r
                    val body = r.body!!
                    val source = object : ForwardingSource(body.source()) {
                        override fun read(sink: Buffer, byteCount: Long): Long {
                            way.giveWay()
                            return super.read(sink, byteCount)
                        }
                    }
                    r.newBuilder().body(source.buffer().asResponseBody(body.contentType(), body.contentLength())).build()
                }
            }
            // The tile server marks tiles and glyphs short-lived, so MapLibre revalidated them on every start; a week is fine for them.
            .addNetworkInterceptor { chain ->
                val r = chain.proceed(chain.request())
                if (chain.request().url.host != MAP_TILES || !r.isSuccessful) r
                else r.newBuilder().header("Cache-Control", "max-age=604800").removeHeader("Expires").removeHeader("Pragma").build()
            }
            .build()
    }

    private val videoCache by lazy { SimpleCache(File(cacheDir, "video"), LeastRecentlyUsedCacheEvictor(128L shl 20), StandaloneDatabaseProvider(this)) }

    // Default data sources: http through the media client, file:// (view-once media fetched once) from disk.
    private val upstream by lazy { DefaultDataSource.Factory(this, OkHttpDataSource.Factory { mediaClient.newCall(it.newBuilder().tag(PLAYED).build()) }) }
    private val mediaSourceFactory by lazy { DefaultMediaSourceFactory(CacheDataSource.Factory().setCache(videoCache).setUpstreamDataSourceFactory(upstream)) }
    private val uncached by lazy { DefaultMediaSourceFactory(upstream) }

    /** cached = false keeps view-once media off disk. */
    fun mediaSources(cached: Boolean) = if (cached) mediaSourceFactory else uncached

    /** MapLibre is 11 MB of native code: loaded when the map or its cache is first needed, not on every process start. */
    val mapReady by lazy {
        MapLibre.getInstance(this)
        OfflineManager.getInstance(this).setMaximumAmbientCacheSize(64L shl 20, null)
        HttpRequestUtil.setOkHttpClient(mediaClient)
    }

    private fun clearVideos() = videoCache.keys.toList().forEach(videoCache::removeResource)

    private fun clearImages() = SingletonImageLoader.get(this).let {
        it.memoryCache?.clear()
        it.diskCache?.clear()
        bubbleIcons.evictAll()
    }

    private fun File.size(): Long = walkTopDown().filter { it.isFile }.sumOf { it.length() }

    /** Cache files no owner manages: everything beside the picture, video and page caches. */
    private fun otherCache() = cacheDir.listFiles()?.filter { it.name !in setOf("video", "http", IMAGE_CACHE) }.orEmpty()

    override suspend fun usage() = withContext(Dispatchers.IO) {
        listOf(
            // Pictures, avatars, thumbnails and previews: one disk cache of compressed WebP, capped and oldest-first.
            StorageItem("Pictures and thumbnails", File(cacheDir, IMAGE_CACHE).size()) { clearImages() },
            StorageItem("Videos", File(cacheDir, "video").size()) { withContext(Dispatchers.IO) { clearVideos() } },
            StorageItem("Map", filesDir.listFiles { f -> f.name.startsWith("mbgl-offline") }.orEmpty().sumOf { it.length() }) {
                withContext(Dispatchers.Main) {
                    mapReady
                    OfflineManager.getInstance(this@App).clearAmbientCache(null)
                }
            },
            StorageItem("Pages", File(cacheDir, "http").size()) { withContext(Dispatchers.IO) { site.session.client.cache?.evictAll() } },
            // The rest of the cache folder: the members page kept for a quick start, the map style, view-once copies.
            StorageItem("Other", otherCache().sumOf { it.size() }) { withContext(Dispatchers.IO) { otherCache().forEach { it.deleteRecursively() } } },
            StorageItem("Chats", getDatabasePath(ChatDb.NAME).parentFile?.listFiles { f -> f.name.startsWith(ChatDb.NAME) }.orEmpty().sumOf { it.length() }, null),
        )
    }

    override fun onCreate() {
        super.onCreate()
        site = Site(filesDir, cacheDir) { uid, socials -> ChatDb.get(this).dao().keepSocials(uid, socials) }
        if (BuildConfig.DEBUG) site.session.log = { Log.d(LOG_TAG, it) }
        // TLS setup for the client happens here, not on the first frame.
        scope.launch(Dispatchers.Default) { site.session.client }
        // View-once copies never outlive the session that opened them, even when the process died with the viewer open.
        scope.launch(Dispatchers.IO) {
            File(cacheDir, ONCE_DIR).deleteRecursively()
            // Where an earlier build kept the linked accounts, now in the database.
            File(filesDir, "socials.txt").delete()
        }
        live.value = uiPrefs.live.on
        createChannels(this)
        scheduleSync(this)
        scope.launch { restoreAfterUpdate(this@App) }
        ProcessLifecycleOwner.get().lifecycle.addObserver(object : DefaultLifecycleObserver {
            override fun onStart(owner: LifecycleOwner) {
                foreground.value = true
                readThrift()
                WorkManager.getInstance(this@App).cancelUniqueWork(BURST)
                markOpened(this@App)
                scope.launch { push.renew() }
            }

            override fun onStop(owner: LifecycleOwner) {
                foreground.value = false
                rememberShown(this@App)
                scope.launch { site.save() }
                // Only a visit that touched the chats changes what counts as new; other visits leave it to the periodic check.
                if (!chatsSeen || !notificationsOn()) return
                chatsSeen = false
                // Rewrite the unread baseline, so what was read here is not counted as new later.
                scope.launch {
                    attempt({}) {
                        if (site.session.uid.value.isNotEmpty()) checkAndNotify(this@App, notify = false)
                    }
                }
                if (!serviceRunning.value) scheduleBurst(this@App)
            }
        })
        getSystemService(ConnectivityManager::class.java).registerDefaultNetworkCallback(object : ConnectivityManager.NetworkCallback() {
            // Connections from the previous network are dead; without retries a request on one would wait out its timeout.
            override fun onAvailable(n: Network) {
                site.session.client.connectionPool.evictAll()
                network.value = true
            }

            override fun onLost(n: Network) {
                site.session.client.connectionPool.evictAll()
                network.value = false
            }
        })
        watchNews(this)
        // Locked: Reply and Mark read leave the shade, also those left from before a new start.
        scope.launch { snapshotFlow { lock.locked }.filter { it }.collect { dropChatActions(this@App) } }
        // Live paused: checks at the wake-ups Android allows take the socket's place; none with notifications off, which
        // they would only feed (read again at each change, coming back to the app included).
        scope.launch {
            combine(live, thrifty, foreground) { on, pause, front -> on && pause != null && !front }.distinctUntilChanged()
                .collect { paused -> schedulePausedCheck(this@App, if (paused && notificationsOn()) 2 else null) }
        }
        // Discreet mode shows no names: bubbles go, and none comes while it is on.
        scope.launch { snapshotFlow { uiPrefs.discreet.on }.filter { it }.collect { popBubbles(this@App) } }
        val session = site.session
        readThrift()
        ContextCompat.registerReceiver(
            this,
            object : BroadcastReceiver() {
                override fun onReceive(c: Context, i: Intent) {
                    readThrift()
                    // Live paused: what came meanwhile is checked as the screen comes on, at most once a minute.
                    if (i.action == Intent.ACTION_SCREEN_ON && SystemClock.elapsedRealtime() - pausedChecked > 60_000) scope.launch { checkWhilePaused() }
                }
            },
            IntentFilter().apply {
                addAction(PowerManager.ACTION_POWER_SAVE_MODE_CHANGED)
                addAction(PowerManager.ACTION_DEVICE_IDLE_MODE_CHANGED)
                addAction(Intent.ACTION_SCREEN_ON)
                addAction(Intent.ACTION_POWER_CONNECTED)
                addAction(Intent.ACTION_POWER_DISCONNECTED)
            },
            ContextCompat.RECEIVER_NOT_EXPORTED,
        )
        // Discreet mode is the site's setting, changed here or in a browser: read once each time the app comes to the front.
        scope.launch {
            combine(foreground, session.uid) { front, uid -> front && uid.isNotEmpty() }.distinctUntilChanged().filter { it }
                .collect { attempt({}) { uiPrefs.setDiscreet(site.discreet()) } }
        }
        scope.launch {
            // Live in the background only with its service up and while the phone is not saving power; the periodic check covers the rest.
            val wanted = combine(foreground, live, thrifty, socketHolds, serviceRunning) { front, on, pause, holds, running -> front || (on && running && pause == null) || holds > 0 }
            val canConnect = combine(network, session.uid, session.expired) { up, uid, expired -> up && uid.isNotEmpty() && !expired }
            combine(wanted, site.socket.connected, canConnect) { w, c, can -> Triple(w, c, can) }.distinctUntilChanged().collectLatest { (wanted, connected, canConnect) ->
                if (session.expired.value && live.value) setLive(false)
                if (!wanted) {
                    site.socket.stop()
                    return@collectLatest
                }
                if (connected || !canConnect) return@collectLatest
                // Reconnect only while a network is up: 5 s, doubling to 2 min. One still being set up on a slow network is left its time.
                var wait = 5_000L
                site.socket.start()
                while (!site.socket.connected.value) {
                    delay(wait)
                    if (site.socket.connected.value) break
                    if (wait > 15_000) site.socket.stop()
                    site.socket.start()
                    wait = (wait * 2).coerceAtMost(120_000)
                }
            }
        }
    }

    override fun onTrimMemory(level: Int) {
        super.onTrimMemory(level)
        val cache = SingletonImageLoader.get(this).memoryCache ?: return
        if (level >= TRIM_MEMORY_BACKGROUND) {
            cache.clear()
            bubbleIcons.evictAll()
            trimmed.value++
        } else if (level >= TRIM_MEMORY_UI_HIDDEN) cache.trimToSize(cache.size / 2)
    }

    val push by lazy { Push(this) }

    private var locating: Job? = null
    private var located: CompletableDeferred<Located>? = null

    /**
     * The device's position sent now, always a fresh one, and the one way to send it; [by]: what asked. Answers once the first is sent, or with why none was;
     * the attempt goes on for a better fix by GPS. Callers at the same time share one attempt; the next one takes the place of what still searches.
     */
    suspend fun locate(by: String): Located {
        located?.takeIf { it.isActive }?.let { return it.await() }
        locating?.cancel()
        val first = CompletableDeferred<Located>().also { located = it }
        locating = scope.launch {
            attempt({ first.complete(Located.Failed(it)) }) { first.complete(syncDeviceLocation(this@App, site, by, first::complete)) }
        }.apply { invokeOnCompletion { first.complete(Located.NoFix) } }
        return first.await()
    }

    /** Why a pull has no new position, for the notice bar. */
    val locationNotes = MutableSharedFlow<String>(extraBufferCapacity = 1)

    /**
     * Before a pull's own fetch, the fresh position it is to start from, waited for at most 8 s: one that comes later is still sent, and the lists search
     * again from there. Why there is none is said once that is certain, however late.
     */
    suspend fun locateForPull() {
        val asked = scope.launch { locate("pull").note?.let(locationNotes::tryEmit) }
        withTimeoutOrNull(8_000) { asked.join() }
    }

    private var pausedChecked = 0L

    private fun notificationsOn() = NotificationManagerCompat.from(this).areNotificationsEnabled()

    /** One check while Live is paused, and the next one planned: soon after news, else in 10 min. None once Live runs or is off. */
    suspend fun checkWhilePaused() {
        readThrift()
        if (!live.value || thrifty.value == null || foreground.value || !notificationsOn()) return schedulePausedCheck(this, null)
        pausedChecked = SystemClock.elapsedRealtime()
        var news = false
        if (mayCheck(this)) attempt({}) { news = checkAndNotify(this, notify = true) }
        schedulePausedCheck(this, if (news) 2 else 10)
    }

    /** On only with notifications allowed: its service cannot run without its own. */
    fun setLive(on: Boolean) {
        val run = on && notificationsOn()
        live.value = run
        uiPrefs.live.set(run)
        val intent = Intent(this, LiveService::class.java)
        if (run) ContextCompat.startForegroundService(this, intent) else stopService(intent)
    }

    /**
     * View-once media into a private file, fetched once: the viewer shows it from there and Save copies it, so the site is
     * not asked again. The thread deletes it when the viewer closes; sign-out clears the folder.
     */
    suspend fun fetchOnce(url: String): String = download(url) { body ->
        val ext = MimeTypeMap.getSingleton().getExtensionFromMimeType(body.contentType()?.let { "${it.type}/${it.subtype}" }) ?: "bin"
        val file = File(File(cacheDir, ONCE_DIR).apply { mkdirs() }, "${UUID.randomUUID()}.$ext")
        file.outputStream().use { body.byteStream().copyTo(it) }
        Uri.fromFile(file).toString()
    }

    /** Into Pictures, Movies or Music, the app's folder: an http URL through the media client, or a file. */
    suspend fun saveMedia(url: String, kind: MediaKind, onProgress: (Float) -> Unit) {
        if (url.startsWith("file:")) withContext(Dispatchers.IO) {
            val file = File(Uri.parse(url).path!!)
            file.inputStream().use { write(it, MimeTypeMap.getSingleton().getMimeTypeFromExtension(file.extension), kind) }
        } else download(url) { body -> write(Counted(body.byteStream(), body.contentLength(), onProgress), body.contentType()?.let { "${it.type}/${it.subtype}" }, kind) }
    }

    /** [url]'s body through the media client (site cookies and user agent), on IO; the call is cancelled with the caller. */
    private suspend fun <T> download(url: String, use: (ResponseBody) -> T): T = withContext(Dispatchers.IO) {
        val call = mediaClient.newCall(Request.Builder().url(url).build())
        val response = suspendCancellableCoroutine { c ->
            c.invokeOnCancellation { call.cancel() }
            call.enqueue(object : Callback {
                override fun onFailure(call: Call, e: IOException) = c.resumeWithException(e)
                override fun onResponse(call: Call, response: Response) = c.resume(response)
            })
        }
        response.use { r ->
            if (!r.isSuccessful) throw SiteError("Server error")
            use(r.body!!)
        }
    }

    private fun write(input: InputStream, type: String?, kind: MediaKind) {
        val (fallback, dir, collection) = when (kind) {
            MediaKind.Image -> Triple("image/jpeg", Environment.DIRECTORY_PICTURES, MediaStore.Images.Media.getContentUri("external_primary"))
            MediaKind.Video -> Triple("video/mp4", Environment.DIRECTORY_MOVIES, MediaStore.Video.Media.getContentUri("external_primary"))
            MediaKind.Audio -> Triple("audio/mpeg", Environment.DIRECTORY_MUSIC, MediaStore.Audio.Media.getContentUri("external_primary"))
        }
        val mime = type?.takeIf { it.startsWith(fallback.substringBefore('/')) } ?: fallback
        val app = getString(tbn.design.R.string.app_name)
        val name = "${app}_${System.currentTimeMillis()}.${MimeTypeMap.getSingleton().getExtensionFromMimeType(mime) ?: fallback.substringAfter('/')}"
        if (Build.VERSION.SDK_INT >= 29) {
            val values = ContentValues().apply {
                put(MediaStore.MediaColumns.DISPLAY_NAME, name)
                put(MediaStore.MediaColumns.MIME_TYPE, mime)
                put(MediaStore.MediaColumns.RELATIVE_PATH, "$dir/$app")
                put(MediaStore.MediaColumns.IS_PENDING, 1)
            }
            val uri = contentResolver.insert(collection, values)!!
            try {
                contentResolver.openOutputStream(uri)!!.use { input.copyTo(it) }
            } catch (e: IOException) {
                contentResolver.delete(uri, null, null)
                throw e
            }
            contentResolver.update(uri, ContentValues().apply { put(MediaStore.MediaColumns.IS_PENDING, 0) }, null, null)
        } else {
            @Suppress("DEPRECATION")
            val file = File(File(Environment.getExternalStoragePublicDirectory(dir), app).apply { mkdirs() }, name)
            file.outputStream().use { input.copyTo(it) }
            MediaScannerConnection.scanFile(this, arrayOf(file.path), arrayOf(mime), null)
        }
    }

    /** Signed out or expired: nothing of the previous account stays. */
    suspend fun wipe() {
        setLive(false)
        locating?.cancel()
        Outbox.clear()
        push.forget()
        site.logout()
        withContext(Dispatchers.IO) {
            ChatDb.get(this@App).clearAllTables()
            prefs(SYNC_PREFS).edit().clear().commit()
            prefs(LOCATION_PREFS).edit().clear().commit()
            // Caches with an open owner are cleared through it; everything else in the cache folder goes.
            otherCache().forEach { it.deleteRecursively() }
            clearVideos()
        }
        clearImages()
        NotificationManagerCompat.from(this).cancelAll()
        // Also those the system keeps for bubbled or prioritized chats.
        ShortcutManagerCompat.removeLongLivedShortcuts(
            this, ShortcutManagerCompat.getShortcuts(this, ShortcutManagerCompat.FLAG_MATCH_DYNAMIC or ShortcutManagerCompat.FLAG_MATCH_CACHED).map { it.id },
        )
        WorkManager.getInstance(this).cancelUniqueWork(BURST)
        scheduleSync(this)
    }

    override fun newImageLoader(context: Context) = ImageLoader.Builder(context)
        .memoryCache { MemoryCache.Builder().maxSizePercent(context, 0.15).build() }
        .diskCache { DiskCache.Builder().directory(cacheDir.resolve(IMAGE_CACHE).toOkioPath()).maxSizeBytes(96L shl 20).build() }
        .components {
            add(StableImageKey)
            add(OkHttpNetworkFetcherFactory(callFactory = { mediaClient }))
        }
        .build()
}

/** Tells in whole percents how much of [size] has been read; nothing where the size is not known. */
private class Counted(input: InputStream, private val size: Long, private val onProgress: (Float) -> Unit) : FilterInputStream(input) {
    private var read = 0L

    override fun read(b: ByteArray, off: Int, len: Int) = super.read(b, off, len).also {
        if (it <= 0 || size <= 0) return@also
        read += it
        onProgress((read * 100 / size) / 100f)
    }
}
