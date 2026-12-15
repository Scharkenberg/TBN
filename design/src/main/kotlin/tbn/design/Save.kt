package tbn.design

import android.Manifest
import android.os.Build
import androidx.compose.runtime.Composable
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.staticCompositionLocalOf
import kotlinx.coroutines.launch

enum class MediaKind { Image, Video, Audio }

/** Downloads a media URL into the phone's gallery (Pictures, Movies or Music, folder TB); provided by the app. */
/** View-once media into a private file, once; returns its file:// URL. The app provides it. */
val LocalFetchOnce = staticCompositionLocalOf<suspend (url: String) -> String> { error("no fetcher") }

val LocalSaveMedia = staticCompositionLocalOf<suspend (url: String, kind: MediaKind) -> Unit> { error("no media saver") }

/**
 * Save to gallery for any media: asks for storage access first on Android 9 and older, resolves the full-size URL,
 * and hands the result line to [onResult] for the screen's Notice.
 */
@Composable
fun rememberSaveMedia(onResult: (String) -> Unit): (kind: MediaKind, url: suspend () -> String) -> Unit {
    val saver = LocalSaveMedia.current
    val scope = rememberCoroutineScope()
    val storage = rememberPermission(Manifest.permission.WRITE_EXTERNAL_STORAGE) { onResult("Storage access needed") }
    return { kind, url ->
        val run = {
            scope.launch {
                attempt(onResult) {
                    saver(url(), kind)
                    onResult("Saved to gallery")
                }
            }
            Unit
        }
        if (Build.VERSION.SDK_INT < 29) storage(run) else run()
    }
}
