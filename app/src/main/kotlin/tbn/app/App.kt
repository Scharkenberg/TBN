package tbn.app

import android.app.Application
import android.content.Context
import android.content.Intent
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

class App : Application(), SingletonImageLoader.Factory {
    lateinit var site: Site
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    val foreground = MutableStateFlow(false)
    val live = MutableStateFlow(false)

    val mediaSourceFactory by lazy {
        val cache = SimpleCache(File(cacheDir, "video"), LeastRecentlyUsedCacheEvictor(256L shl 20), StandaloneDatabaseProvider(this))
        DefaultMediaSourceFactory(
            CacheDataSource.Factory().setCache(cache).setUpstreamDataSourceFactory(OkHttpDataSource.Factory(site.session.client))
        )
    }

    private val uncached by lazy { DefaultMediaSourceFactory(OkHttpDataSource.Factory(site.session.client)) }

    /** View-once media must not land in the disk cache. */
    fun mediaSources(cached: Boolean) = if (cached) mediaSourceFactory else uncached

    override fun onCreate() {
        super.onCreate()
        site = Site(filesDir)
        if (BuildConfig.DEBUG) site.session.log = { android.util.Log.d("TBN", it) }
        MapLibre.getInstance(this)
        HttpRequestUtil.setOkHttpClient(site.session.client)
        live.value = getSharedPreferences("ui", Context.MODE_PRIVATE).getBoolean("live", false)
        scheduleSync(this)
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
        scope.launch {
            combine(foreground, live, site.socket.connected) { fg, lv, up -> (fg || lv) to up }.collectLatest { (wanted, up) ->
                if (wanted && site.session.myUid.isNotEmpty()) {
                    var wait = 2_000L
                    while (!site.socket.connected.value) {
                        site.socket.stop()
                        site.socket.start()
                        delay(wait)
                        wait = (wait * 2).coerceAtMost(120_000)
                    }
                } else if (!wanted && up) site.socket.stop()
            }
        }
    }

    fun setLive(on: Boolean) {
        live.value = on
        val intent = Intent(this, LiveService::class.java)
        if (on) ContextCompat.startForegroundService(this, intent) else stopService(intent)
    }

    override fun newImageLoader(context: Context) = ImageLoader.Builder(context)
        .components {
            add(StableImageKey)
            add(OkHttpNetworkFetcherFactory(callFactory = { site.session.client }))
        }
        .build()
}
