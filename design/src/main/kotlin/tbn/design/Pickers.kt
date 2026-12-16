package tbn.design

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp

/** Loading, an empty line or [content] in the shared dialog frame: every picker (media, album, quick replies, flash). */
@Composable
fun <T> PickerDialog(
    title: String, items: List<T>?, empty: String, onDismiss: () -> Unit,
    confirm: String? = null, confirmEnabled: Boolean = true, onConfirm: () -> Unit = {}, content: @Composable (List<T>) -> Unit,
) = TbnDialog(title, onDismiss, confirm, onConfirm, confirmEnabled = confirmEnabled, dismiss = "Close") {
    when {
        items == null -> LoadingState(Modifier.height(120.dp))
        items.isEmpty() -> Text(empty, color = LocalPalette.current.textSecondary)
        else -> content(items)
    }
}

/** A picker whose list failed to load closes; its view model clears [error] before the request. */
@Composable
fun CloseOnLoadError(error: String?, loaded: Boolean, onDismiss: () -> Unit) {
    LaunchedEffect(error) { if (error != null && !loaded) onDismiss() }
}
