package tbn.app

import android.app.Application
import android.content.Context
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
import org.maplibre.android.MapLibre
import org.maplibre.android.module.http.HttpRequestUtil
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

    val mediaSourceFactory by lazy {
        val cache = SimpleCache(File(cacheDir, "video"), LeastRecentlyUsedCacheEvictor(256L shl 20), StandaloneDatabaseProvider(this))
        DefaultMediaSourceFactory(
            CacheDataSource.Factory().setCache(cache).setUpstreamDataSourceFactory(OkHttpDataSource.Factory(site.session.client))
        )
    }

    override fun onCreate() {
        super.onCreate()
        site = Site(filesDir)
        MapLibre.getInstance(this)
        HttpRequestUtil.setOkHttpClient(site.session.client)
        scheduleSync(this)
        ProcessLifecycleOwner.get().lifecycle.addObserver(object : DefaultLifecycleObserver {
            override fun onStart(owner: LifecycleOwner) {
                if (site.session.myUid.isNotEmpty()) site.socket.start()
            }

            override fun onStop(owner: LifecycleOwner) = site.socket.stop()
        })
    }

    override fun newImageLoader(context: Context) = ImageLoader.Builder(context)
        .components {
            add(StableImageKey)
            add(OkHttpNetworkFetcherFactory(callFactory = { site.session.client }))
        }
        .build()
}
