package tbn.app

import android.app.Application
import android.content.Context
import android.content.Intent
import android.net.ConnectivityManager
import android.net.Network
import android.util.Log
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
import androidx.media3.datasource.okhttp.OkHttpDataSource
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.work.WorkManager
import coil3.ImageLoader
import coil3.SingletonImageLoader
import coil3.disk.DiskCache
import coil3.intercept.Interceptor
import coil3.memory.MemoryCache
import coil3.network.okhttp.OkHttpNetworkFetcherFactory
import coil3.request.ImageResult
import coil3.request.crossfade
import java.io.File
import java.io.IOException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okio.Path.Companion.toOkioPath
import org.maplibre.android.MapLibre
import org.maplibre.android.module.http.HttpRequestUtil
import org.maplibre.android.offline.OfflineManager
import tbn.core.Storage
import tbn.core.StorageItem
import tbn.feature.chat.ChatDb
import tbn.site.Site

private const val LOG_TAG = "TBN"
private const val UI_PREFS = "ui"
private const val LIVE = "live"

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
    /** Live messages on; the only writer is [setLive]. */
    val live = MutableStateFlow(false)
    /** Set by the service itself, so bursts stay off only while it really runs. */
    @Volatile var serviceRunning = false
    /** Bumped when the system trims memory; the map drops its avatars. */
    val trimmed = MutableStateFlow(0)
    /** Set by the default-network callback, which reports a connected network at once. */
    private val network = MutableStateFlow(false)
    /** A default network is up. */
    val online: StateFlow<Boolean> = network

    /** No HTTP disk cache: Coil, Media3 and MapLibre keep their own. */
    private val mediaClient by lazy { site.session.client.newBuilder().cache(null).build() }

    private val videoCache by lazy { SimpleCache(File(cacheDir, "video"), LeastRecentlyUsedCacheEvictor(128L shl 20), StandaloneDatabaseProvider(this)) }

    private val mediaSourceFactory by lazy {
        DefaultMediaSourceFactory(CacheDataSource.Factory().setCache(videoCache).setUpstreamDataSourceFactory(OkHttpDataSource.Factory(mediaClient)))
    }

    private val uncached by lazy { DefaultMediaSourceFactory(OkHttpDataSource.Factory(mediaClient)) }

    /** cached = false keeps view-once media off disk. */
    fun mediaSources(cached: Boolean) = if (cached) mediaSourceFactory else uncached

    /** MapLibre is 11 MB of native code: loaded when the map or its cache is first needed, not on every process start. */
    val mapReady by lazy {
        MapLibre.getInstance(this)
        OfflineManager.getInstance(this).setMaximumAmbientCacheSize(64L shl 20, null)
        HttpRequestUtil.setOkHttpClient(mediaClient)
    }

    private fun File.size(): Long = walkTopDown().filter { it.isFile }.sumOf { it.length() }

    override suspend fun usage() = withContext(Dispatchers.IO) {
        val images = SingletonImageLoader.get(this@App)
        listOf(
            StorageItem("Images", File(cacheDir, "image_cache").size()) {
                images.diskCache?.clear()
                images.memoryCache?.clear()
            },
            StorageItem("Videos", File(cacheDir, "video").size()) { withContext(Dispatchers.IO) { videoCache.keys.toList().forEach(videoCache::removeResource) } },
            StorageItem("Map", filesDir.listFiles { f -> f.name.startsWith("mbgl-offline") }!!.sumOf { it.length() }) {
                withContext(Dispatchers.Main) {
                    mapReady
                    OfflineManager.getInstance(this@App).clearAmbientCache(null)
                }
            },
            StorageItem("Pages", File(cacheDir, "http").size()) { withContext(Dispatchers.IO) { site.session.client.cache?.evictAll() } },
            StorageItem("Chats", getDatabasePath(ChatDb.NAME).parentFile!!.listFiles { f -> f.name.startsWith(ChatDb.NAME) }!!.sumOf { it.length() }, null),
        )
    }

    override fun onCreate() {
        super.onCreate()
        site = Site(filesDir, cacheDir)
        if (BuildConfig.DEBUG) site.session.log = { Log.d(LOG_TAG, it) }
        live.value = getSharedPreferences(UI_PREFS, Context.MODE_PRIVATE).getBoolean(LIVE, false)
        createChannels(this)
        scheduleSync(this)
        ProcessLifecycleOwner.get().lifecycle.addObserver(object : DefaultLifecycleObserver {
            override fun onStart(owner: LifecycleOwner) {
                foreground.value = true
                WorkManager.getInstance(this@App).cancelUniqueWork(BURST)
            }

            override fun onStop(owner: LifecycleOwner) {
                foreground.value = false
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
        scope.launch {
            combine<Any, Triple<Boolean, Boolean, Boolean>>(foreground, live, site.socket.connected, network, session.uid, session.expired) { values ->
                val wanted = values[0] as Boolean || values[1] as Boolean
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
        getSharedPreferences(UI_PREFS, Context.MODE_PRIVATE).edit().putBoolean(LIVE, on).apply()
        val intent = Intent(this, LiveService::class.java)
        if (on) ContextCompat.startForegroundService(this, intent) else stopService(intent)
    }

    /** Signed out or expired: nothing of the previous account stays. */
    suspend fun wipe() {
        setLive(false)
        site.logout()
        withContext(Dispatchers.IO) {
            ChatDb.get(this@App).clearAllTables()
            getSharedPreferences(SYNC_PREFS, Context.MODE_PRIVATE).edit().clear().commit()
            getSharedPreferences("location", Context.MODE_PRIVATE).edit().clear().commit()
            // Caches with an open owner are cleared through it; everything else in the cache folder goes.
            cacheDir.listFiles()?.filter { it.name !in setOf("video", "http", "image_cache") }?.forEach { it.deleteRecursively() }
            videoCache.keys.toList().forEach(videoCache::removeResource)
        }
        SingletonImageLoader.get(this).let {
            it.memoryCache?.clear()
            it.diskCache?.clear()
        }
        NotificationManagerCompat.from(this).cancelAll()
        ShortcutManagerCompat.removeAllDynamicShortcuts(this)
        WorkManager.getInstance(this).cancelUniqueWork(BURST)
    }

    override fun newImageLoader(context: Context) = ImageLoader.Builder(context)
        .memoryCache { MemoryCache.Builder().maxSizePercent(context, 0.15).build() }
        .crossfade(120)
        .diskCache { DiskCache.Builder().directory(cacheDir.resolve("image_cache").toOkioPath()).maxSizeBytes(96L shl 20).build() }
        .components {
            add(StableImageKey)
            add(OkHttpNetworkFetcherFactory(callFactory = { mediaClient }))
        }
        .build()
}