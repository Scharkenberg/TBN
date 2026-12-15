package tbn.design

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.staticCompositionLocalOf

/** Tags of the count notifications; a message notification's tag is its conversation uid. */
object NotificationTag {
    const val VISITS = "visits"
    const val COMMENTS = "comments"
    const val VIDEO_COMMENTS = "vcomments"
}

/** Cancels the app's notification with a tag; the app provides it. */
val LocalClearNotification = staticCompositionLocalOf<(String) -> Unit> { {} }

/** Opening the place a notification is about clears it. */
@Composable
fun ClearNotification(tag: String) {
    val clear = LocalClearNotification.current
    LaunchedEffect(tag) { clear(tag) }
}