package tbn.design

import android.Manifest
import android.os.Build
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.staticCompositionLocalOf
import kotlinx.coroutines.launch

enum class MediaKind { Image, Video, Audio }

/** View-once media into a private file, once; returns its file:// URL. The app provides it. */
val LocalFetchOnce = staticCompositionLocalOf<suspend (url: String) -> String> { error("no fetcher") }

/** Downloads a media URL into the phone's gallery (Pictures, Movies or Music, the app's folder); provided by the app. */
val LocalSaveMedia = staticCompositionLocalOf<suspend (url: String, kind: MediaKind) -> Unit> { error("no media saver") }

/** Save to gallery: storage access first on Android 9 and older; the result line goes to [onResult]. */
@Composable
fun rememberSaveMedia(onResult: (String) -> Unit): (kind: MediaKind, url: suspend () -> String) -> Unit {
    val saver = LocalSaveMedia.current
    val scope = rememberCoroutineScope()
    val storage = rememberPermission(Manifest.permission.WRITE_EXTERNAL_STORAGE) { onResult("Storage access needed") }
    val result by rememberUpdatedState(onResult)
    // One instance for the screen's life, so what it is passed to does not recompose.
    return remember {
        { kind, url ->
            val run = {
                scope.launch {
                    attempt(result) {
                        saver(url(), kind)
                        result("Saved to gallery")
                    }
                }
                Unit
            }
            if (Build.VERSION.SDK_INT < 29) storage(run) else run()
        }
    }
}
