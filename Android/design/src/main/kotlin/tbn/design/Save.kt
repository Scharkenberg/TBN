package tbn.design

import android.Manifest
import android.os.Build
import androidx.compose.runtime.*
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

enum class MediaKind { Image, Video, Audio }

/** View-once media into a private file, once; returns its file:// URL. The app provides it. */
val LocalFetchOnce = staticCompositionLocalOf<suspend (url: String) -> String> { error("no fetcher") }

/** Downloads a media URL into the phone's gallery (Pictures, Movies or Music, the app's folder), telling how much is in, from 0 to 1; provided by the app. */
val LocalSaveMedia = staticCompositionLocalOf<suspend (url: String, kind: MediaKind, onProgress: (Float) -> Unit) -> Unit> { error("no media saver") }

/** Saves to the gallery, one after the other. Its [Notice] shows it at work. */
@Stable
class Saver internal constructor(
    private val scope: CoroutineScope,
    private val allowed: (() -> Unit) -> Unit,
    private val save: suspend (String, MediaKind, (Float) -> Unit) -> Unit,
    private val result: (String) -> Unit,
) {
    private val turn = Mutex()
    var busy by mutableStateOf(false)
        private set
    /** Below 0 while the size is not known. */
    var progress by mutableFloatStateOf(-1f)
        private set

    operator fun invoke(kind: MediaKind, url: suspend () -> String) = allowed {
        scope.launch {
            turn.withLock {
                progress = -1f
                busy = true
                try {
                    attempt(result) {
                        save(url(), kind) { progress = it }
                        result("Saved to gallery")
                    }
                } finally {
                    busy = false
                }
            }
        }
    }
}

/** Save to gallery: storage access first on Android 9 and older; the result line goes to [onResult]. One instance for the screen's life. */
@Composable
fun rememberSaveMedia(onResult: (String) -> Unit): Saver {
    val save = LocalSaveMedia.current
    val scope = rememberCoroutineScope()
    val storage = rememberPermission(Manifest.permission.WRITE_EXTERNAL_STORAGE) { onResult("Storage access needed") }
    val result by rememberUpdatedState(onResult)
    return remember { Saver(scope, { if (Build.VERSION.SDK_INT < 29) storage(it) else it() }, save) { result(it) } }
}

/** [text], or the download [save] is at. */
@Composable
fun Notice(text: String?, save: Saver, onDone: () -> Unit) =
    if (save.busy) Notice("Saving…", progress = { save.progress }) else Notice(text, onDone = onDone)
