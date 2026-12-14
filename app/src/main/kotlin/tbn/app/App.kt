package tbn.app

import android.app.Application
import android.content.Context
import android.content.Intent
import android.net.ConnectivityManager
import android.net.Network
import androidx.core.content.ContextCompat
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.ProcessLifecycleOwner
import androidx.media3.database.StandaloneDatabaseProvider
import androidx.media3.datasource.cache.CacheDataSource
import androidx.media3.datasource.cache.LeastRecentlyUsedCacheEvictor
import androidx.media3.datasource.cache.SimpleCache
import androidx.media3.datasource.okhttp.OkHttpDataSource
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import coil3.ImageLoader
import coil3.request.crossfade
import kotlinx.coroutines.withContext
import tbn.core.Storage
import tbn.core.StorageItem
import coil3.disk.DiskCache
import coil3.memory.MemoryCache
import okio.Path.Companion.toOkioPath
import org.maplibre.android.offline.OfflineManager
import tbn.feature.map.trimSignal
import coil3.SingletonImageLoader
import coil3.intercept.Interceptor
import coil3.network.okhttp.OkHttpNetworkFetcherFactory
import coil3.request.ImageResult
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch
import org.maplibre.android.MapLibre
import org.maplibre.android.module.http.HttpRequestUtil
import tbn.feature.account.syncDeviceLocation
import tbn.site.Site
import java.io.File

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
    val live = MutableStateFlow(false)

    /** Same session (cookies, UA, interceptors) without the HTTP disk cache: Coil, Media3 and MapLibre keep their own caches. */
    private val mediaClient by lazy { site.session.client.newBuilder().cache(null).build() }

    private val videoCache by lazy { SimpleCache(File(cacheDir, "video"), LeastRecentlyUsedCacheEvictor(128L shl 20), StandaloneDatabaseProvider(this)) }

    val mediaSourceFactory by lazy {
        DefaultMediaSourceFactory(
            CacheDataSource.Factory().setCache(videoCache).setUpstreamDataSourceFactory(OkHttpDataSource.Factory(mediaClient))
        )
    }

    private fun File.size(): Long = walkTopDown().filter { it.isFile }.sumOf { it.length() }

    override suspend fun usage() = withContext(Dispatchers.IO) {
        listOf(
            StorageItem("Images", File(cacheDir, "image_cache").size(), true),
            StorageItem("Videos", File(cacheDir, "video").size(), true),
            StorageItem("Map", filesDir.listFiles { f -> f.name.startsWith("mbgl-offline") }.orEmpty().sumOf { it.length() }, true),
            StorageItem("Web cache", File(cacheDir, "http").size(), true),
            StorageItem("Chats", getDatabasePath("chat.db").parentFile!!.listFiles { f -> f.name.startsWith("chat.db") }.orEmpty().sumOf { it.length() }, false),
        )
    }

    override suspend fun clear(name: String) = withContext(Dispatchers.IO) {
        when (name) {
            "Images" -> SingletonImageLoader.get(this@App).let { it.diskCache?.clear(); it.memoryCache?.clear() }
            "Videos" -> videoCache.keys.toList().forEach(videoCache::removeResource)
            "Map" -> withContext(Dispatchers.Main) { OfflineManager.getInstance(this@App).clearAmbientCache(null) }
            "Web cache" -> site.session.client.cache?.evictAll()
        }
    }

    private val uncached by lazy { DefaultMediaSourceFactory(OkHttpDataSource.Factory(mediaClient)) }

    /** View-once media must not land in the disk cache. */
    fun mediaSources(cached: Boolean) = if (cached) mediaSourceFactory else uncached

    override fun onCreate() {
        super.onCreate()
        site = Site(filesDir, cacheDir)
        if (BuildConfig.DEBUG) site.session.log = { android.util.Log.d("TBN", it) }
        MapLibre.getInstance(this)
        OfflineManager.getInstance(this).setMaximumAmbientCacheSize(64L shl 20, null)
        HttpRequestUtil.setOkHttpClient(mediaClient)
        live.value = getSharedPreferences("ui", Context.MODE_PRIVATE).getBoolean("live", false)
        scheduleSync(this)
        scope.launch(Dispatchers.IO) { tbn.feature.chat.ChatDb.get(this@App).dao().pruneMessages(System.currentTimeMillis() - 30L * 86_400_000) }
        ProcessLifecycleOwner.get().lifecycle.addObserver(object : DefaultLifecycleObserver {
            override fun onStart(owner: LifecycleOwner) {
                foreground.value = true
                scope.launch { runCatching { if (site.session.myUid.isNotEmpty()) syncDeviceLocation(this@App, site) } }
            }

            override fun onStop(owner: LifecycleOwner) {
                foreground.value = false
                if (!live.value) scheduleBurst(this@App)
            }
        })
        // Reconnects only while a network is up; losing it stops the backoff loop, regaining it restarts at 2 s.
        val network = MutableStateFlow(false)
        getSystemService(ConnectivityManager::class.java).registerDefaultNetworkCallback(object : ConnectivityManager.NetworkCallback() {
            override fun onAvailable(n: Network) { network.value = true }
            override fun onLost(n: Network) { network.value = false }
        })
        scope.launch {
            combine(foreground, live, site.socket.connected, network) { fg, lv, up, net -> (fg || lv) to (up || !net) }.collectLatest { (wanted, up) ->
                if (wanted && site.session.myUid.isNotEmpty()) {
                    var wait = 2_000L
                    site.socket.start() // no-op while a connection is already being set up
                    while (!site.socket.connected.value) {
                        delay(wait)
                        if (site.socket.connected.value) break
                        site.socket.stop()
                        site.socket.start()
                        wait = (wait * 2).coerceAtMost(120_000)
                    }
                } else if (!wanted && up) site.socket.stop()
            }
        }
    }

    override fun onTrimMemory(level: Int) {
        super.onTrimMemory(level)
        if (level >= TRIM_MEMORY_UI_HIDDEN) {
            SingletonImageLoader.get(this).memoryCache?.clear()
            trimSignal.value++
        }
    }

    fun setLive(on: Boolean) {
        live.value = on
        val intent = Intent(this, LiveService::class.java)
        if (on) ContextCompat.startForegroundService(this, intent) else stopService(intent)
    }

    /** Sizes are explicit: memory 15 % of the app heap, disk 96 MB of the server's compressed WebP bytes. */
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
