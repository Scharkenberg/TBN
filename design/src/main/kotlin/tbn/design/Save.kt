package tbn.design

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.platform.LocalContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

enum class MediaKind { Image, Video, Audio }

/** Downloads a media URL into the phone's gallery (Pictures, Movies or Music, folder TB); provided by the app. */
val LocalSaveMedia = staticCompositionLocalOf<suspend (url: String, kind: MediaKind) -> Unit> { error("no media saver") }

/**
 * Save to gallery for any media: asks for the storage permission first on Android 9 and older,
 * resolves the URL (a signed or full-size one may need a request) and reports the result in a toast.
 */
@Composable
fun rememberSaveMedia(): (kind: MediaKind, url: suspend () -> String) -> Unit {
    val context = LocalContext.current
    val saver = LocalSaveMedia.current
    val scope = rememberCoroutineScope()
    val pending = remember { arrayOfNulls<() -> Unit>(1) }
    val ask = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) pending[0]?.invoke() else Toast.makeText(context, "Storage access needed", Toast.LENGTH_SHORT).show()
        pending[0] = null
    }
    return { kind, url ->
        val run = {
            scope.launch {
                val message = try {
                    saver(url(), kind)
                    "Saved to gallery"
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    "Not saved"
                }
                Toast.makeText(context, message, Toast.LENGTH_SHORT).show()
            }
            Unit
        }
        if (Build.VERSION.SDK_INT < 29 && context.checkSelfPermission(Manifest.permission.WRITE_EXTERNAL_STORAGE) != PackageManager.PERMISSION_GRANTED) {
            pending[0] = run
            ask.launch(Manifest.permission.WRITE_EXTERNAL_STORAGE)
        } else run()
    }
}
