package tbn.app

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
import android.provider.MediaStore
import android.util.Log
import android.webkit.MimeTypeMap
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
import java.io.InputStream
import java.io.IOException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.withContext
import okhttp3.Request
import okio.Path.Companion.toOkioPath
import org.maplibre.android.MapLibre
import org.maplibre.android.module.http.HttpRequestUtil
import org.maplibre.android.offline.OfflineManager
import tbn.core.Storage
import tbn.core.StorageItem
import tbn.design.AppLock
import tbn.design.MediaKind
import tbn.design.UiPrefs
import tbn.feature.account.LOCATION_PREFS
import tbn.feature.chat.ChatDb
import tbn.site.Site

/** The app's name wherever it shows (launcher, dialogs, gallery folder); never sent to the site, which sees Edge. */
const val APP_NAME = "TwoBalloons"

private const val LOG_TAG = "TBN"
/** View-once media's private copies, emptied on every app start. */
private const val ONCE_DIR = "once"
private const val IMAGE_CACHE = "image_cache"
private const val MAP_TILES = "maptiles.theblowers.com"

private object StableImageKey : Interceptor {
    override suspend fun intercept(chain: Interceptor.Chain): ImageResult {
        val key = chain.request.data.toString().substringBefore('?')
        return chain.withRequest(chain.request.newBuilder().memoryCacheKey(key).diskCacheKey(key).build()).proceed()
    }
}

class App : Application(), SingletonImageLoader.Factory, Storage {
    lateinit var site: Site
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    val foreground = MutableStateFlow(false)
    /** The UI preferences; one instance for the theme, Live and prompts. */
    val uiPrefs by lazy { UiPrefs(this) }

    /** Live messages on; the only writer is [setLive]. */
    val live = MutableStateFlow(false)
    /** Set by the service itself, so bursts stay off only while it really runs. */
    @Volatile var serviceRunning = false
    /** The app lock; locked from the process start when on. */
    val lock by lazy { AppLock(this) }

    /**
     * Why live messages pause, or null when they run: battery saver, or the phone in deep sleep. Never while charging.
     * The periodic check covers a pause. Read again at every moment it may have changed (see [readThrift]).
     */
    val thrifty = MutableStateFlow<String?>(null)

    /** The power state as it is now: Android's change broadcasts can come late or not at all to a frozen app. */
    fun readThrift() {
        val power = getSystemService(PowerManager::class.java)
        thrifty.value = when {
            getSystemService(BatteryManager::class.java).isCharging -> null
            power.isPowerSaveMode -> "battery saver"
            power.isDeviceIdleMode -> "phone asleep"
            else -> null
        }
    }
    /** Bumped when the system trims memory; the map drops its avatars. */
    val trimmed = MutableStateFlow(0)
    /** Set while the Chats tab showed in this foreground session; gates the baseline rewrite and the burst. */
    @Volatile var chatsSeen = false
    /** Set by the default-network callback, which reports a connected network at once. */
    private val network = MutableStateFlow(false)
    /** A default network is up. */
    val online: StateFlow<Boolean> = network

    /** No HTTP disk cache: Coil, Media3 and MapLibre keep their own. */
    private val mediaClient by lazy {
        site.session.client.newBuilder().cache(null)
            // The tile server marks tiles and glyphs short-lived, so MapLibre revalidated them on every start; a week is fine for them.
            .addNetworkInterceptor { chain ->
                val r = chain.proceed(chain.request())
                if (chain.request().url.host != MAP_TILES || !r.isSuccessful) r
                else r.newBuilder().header("Cache-Control", "max-age=604800").removeHeader("Expires").removeHeader("Pragma").build()
            }
            .build()
    }

    private val videoCache by lazy { SimpleCache(File(cacheDir, "video"), LeastRecentlyUsedCacheEvictor(128L shl 20), StandaloneDatabaseProvider(this)) }

    private val mediaSourceFactory by lazy {
        DefaultMediaSourceFactory(CacheDataSource.Factory().setCache(videoCache).setUpstreamDataSourceFactory(DefaultDataSource.Factory(this, OkHttpDataSource.Factory(mediaClient))))
    }

    // Default data sources: http through the media client, file:// (view-once media fetched once) from disk.
    private val uncached by lazy { DefaultMediaSourceFactory(DefaultDataSource.Factory(this, OkHttpDataSource.Factory(mediaClient))) }

    /** cached = false keeps view-once media off disk. */
    fun mediaSources(cached: Boolean) = if (cached) mediaSourceFactory else uncached

    /** MapLibre is 11 MB of native code: loaded when the map or its cache is first needed, not on every process start. */
    val mapReady by lazy {
        MapLibre.getInstance(this)
        OfflineManager.getInstance(this).setMaximumAmbientCacheSize(64L shl 20, null)
        HttpRequestUtil.setOkHttpClient(mediaClient)
    }

    private fun File.size(): Long = walkTopDown().filter { it.isFile }.sumOf { it.length() }

    /** Cache files no owner manages: everything beside the picture, video and page caches. */
    private fun otherCache() = cacheDir.listFiles()?.filter { it.name !in setOf("video", "http", IMAGE_CACHE) }.orEmpty()

    override suspend fun usage() = withContext(Dispatchers.IO) {
        val images = SingletonImageLoader.get(this@App)
        listOf(
            // Pictures, avatars, thumbnails and previews: one disk cache of compressed WebP, capped and oldest-first.
            StorageItem("Pictures and thumbnails", File(cacheDir, IMAGE_CACHE).size()) {
                images.diskCache?.clear()
                images.memoryCache?.clear()
            },
            StorageItem("Videos", File(cacheDir, "video").size()) { withContext(Dispatchers.IO) { videoCache.keys.toList().forEach(videoCache::removeResource) } },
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
        site = Site(filesDir, cacheDir)
        if (BuildConfig.DEBUG) site.session.log = { Log.d(LOG_TAG, it) }
        // TLS setup for the client happens here, not on the first frame.
        scope.launch(Dispatchers.Default) { site.session.client }
        // View-once copies never outlive the session that opened them, even when the process died with the viewer open.
        scope.launch(Dispatchers.IO) { File(cacheDir, ONCE_DIR).deleteRecursively() }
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
            }

            override fun onStop(owner: LifecycleOwner) {
                foreground.value = false
                rememberShown(this@App)
                // Only a visit that touched the chats changes what counts as new; other visits leave it to the periodic check.
                if (!chatsSeen || !NotificationManagerCompat.from(this@App).areNotificationsEnabled()) return
                chatsSeen = false
                // Rewrite the unread baseline, so what was read here is not counted as new later.
                scope.launch {
                    try {
                        if (site.session.myUid.isNotEmpty()) checkAndNotify(this@App, notify = false)
                    } catch (e: IOException) {
                    } catch (e: IllegalStateException) {
                        // SiteError or SessionExpired: the baseline stays until the next check.
                    }
                }
                if (!serviceRunning) scheduleBurst(this@App)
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
        val session = site.session
        readThrift()
        ContextCompat.registerReceiver(
            this,
            object : BroadcastReceiver() {
                override fun onReceive(c: Context, i: Intent) = readThrift()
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
        scope.launch {
            combine<Any, Triple<Boolean, Boolean, Boolean>>(foreground, live, site.socket.connected, network, session.uid, session.expired, thrifty.map { it ?: "" }) { values ->
                // Live in the background only while the phone is not saving power: under battery saver or in deep
                // idle the socket closes (no keep-alive, no futile reconnects) and the periodic check covers it.
                val wanted = values[0] as Boolean || (values[1] as Boolean && values[6] == "")
                val connected = values[2] as Boolean
                val canConnect = values[3] as Boolean && (values[4] as String).isNotEmpty() && !(values[5] as Boolean)
                Triple(wanted, connected, canConnect)
            }.distinctUntilChanged().collectLatest { (wanted, connected, canConnect) ->
                if (session.expired.value && live.value) setLive(false)
                if (!wanted) {
                    site.socket.stop()
                    return@collectLatest
                }
                if (connected || !canConnect) return@collectLatest
                // Reconnect only while a network is up: 5 s, doubling to 2 min.
                var wait = 5_000L
                site.socket.start()
                while (!site.socket.connected.value) {
                    delay(wait)
                    if (site.socket.connected.value) break
                    site.socket.stop()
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
            trimmed.value++
        } else if (level >= TRIM_MEMORY_UI_HIDDEN) cache.trimToSize(cache.size / 2)
    }

    fun setLive(on: Boolean) {
        live.value = on
        uiPrefs.live.set(on)
        val intent = Intent(this, LiveService::class.java)
        if (on) ContextCompat.startForegroundService(this, intent) else stopService(intent)
    }

    /**
     * View-once media into a private file, fetched once: the viewer shows it from there and Save copies it, so the site is
     * not asked again. The thread deletes it when the viewer closes; sign-out clears the folder.
     */
    suspend fun fetchOnce(url: String): String = withContext(Dispatchers.IO) {
        mediaClient.newCall(Request.Builder().url(url).build()).execute().use { r ->
            if (!r.isSuccessful) throw IOException("HTTP ${r.code}")
            val body = r.body!!
            val ext = MimeTypeMap.getSingleton().getExtensionFromMimeType(body.contentType()?.let { "${it.type}/${it.subtype}" }) ?: "bin"
            val file = File(File(cacheDir, ONCE_DIR).apply { mkdirs() }, "${java.util.UUID.randomUUID()}.$ext")
            file.outputStream().use { body.byteStream().copyTo(it) }
            Uri.fromFile(file).toString()
        }
    }

    /** Into Pictures, Movies or Music, folder TB: an http URL through the media client (site cookies and user agent), or a file. */
    suspend fun saveMedia(url: String, kind: MediaKind): Unit = withContext(Dispatchers.IO) {
        if (url.startsWith("file:")) {
            val file = File(Uri.parse(url).path!!)
            file.inputStream().use { write(it, MimeTypeMap.getSingleton().getMimeTypeFromExtension(file.extension), kind) }
        } else mediaClient.newCall(Request.Builder().url(url).build()).execute().use { r ->
            if (!r.isSuccessful) throw IOException("HTTP ${r.code}")
            val body = r.body!!
            write(body.byteStream(), body.contentType()?.let { "${it.type}/${it.subtype}" }, kind)
        }
    }

    private fun write(input: InputStream, type: String?, kind: MediaKind) {
        val fallback = when (kind) {
            MediaKind.Image -> "image/jpeg"
            MediaKind.Video -> "video/mp4"
            MediaKind.Audio -> "audio/mpeg"
        }
        val mime = type?.takeIf { it.startsWith(fallback.substringBefore('/')) } ?: fallback
        val name = "TB_${System.currentTimeMillis()}.${MimeTypeMap.getSingleton().getExtensionFromMimeType(mime) ?: fallback.substringAfter('/')}"
        val dir = when (kind) {
            MediaKind.Image -> Environment.DIRECTORY_PICTURES
            MediaKind.Video -> Environment.DIRECTORY_MOVIES
            MediaKind.Audio -> Environment.DIRECTORY_MUSIC
        }
        if (Build.VERSION.SDK_INT >= 29) {
            val collection = when (kind) {
                MediaKind.Image -> MediaStore.Images.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
                MediaKind.Video -> MediaStore.Video.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
                MediaKind.Audio -> MediaStore.Audio.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
            }
            val values = ContentValues().apply {
                put(MediaStore.MediaColumns.DISPLAY_NAME, name)
                put(MediaStore.MediaColumns.MIME_TYPE, mime)
                put(MediaStore.MediaColumns.RELATIVE_PATH, "$dir/$APP_NAME")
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
            val file = File(File(Environment.getExternalStoragePublicDirectory(dir), APP_NAME).apply { mkdirs() }, name)
            file.outputStream().use { input.copyTo(it) }
            MediaScannerConnection.scanFile(this, arrayOf(file.path), arrayOf(mime), null)
        }
    }
    /** Signed out or expired: nothing of the previous account stays. */
    suspend fun wipe() {
        setLive(false)
        site.logout()
        withContext(Dispatchers.IO) {
            ChatDb.get(this@App).clearAllTables()
            getSharedPreferences(SYNC_PREFS, Context.MODE_PRIVATE).edit().clear().commit()
            getSharedPreferences(LOCATION_PREFS, Context.MODE_PRIVATE).edit().clear().commit()
            // Caches with an open owner are cleared through it; everything else in the cache folder goes.
            otherCache().forEach { it.deleteRecursively() }
            videoCache.keys.toList().forEach(videoCache::removeResource)
        }
        SingletonImageLoader.get(this).let {
            it.memoryCache?.clear()
            it.diskCache?.clear()
        }
        NotificationManagerCompat.from(this).cancelAll()
        ShortcutManagerCompat.removeAllDynamicShortcuts(this)
        WorkManager.getInstance(this).cancelUniqueWork(BURST)
        scheduleSync(this)
        scope.launch { restoreAfterUpdate(this@App) }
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