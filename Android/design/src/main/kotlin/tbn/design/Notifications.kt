package tbn.design

import androidx.compose.runtime.Composable
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.lifecycle.compose.LifecycleStartEffect

/** Tags of the count notifications; a message notification's tag is its conversation uid. */
object NotificationTag {
    const val VISITS = "visits"
    const val COMMENTS = "comments"
    const val VIDEO_COMMENTS = "vcomments"
    /** The chat notifications' summary: opens the chat list. */
    const val CHATS = "chats"
}

/** The places on screen now, by tag (a thread's is its conversation uid): what is in view is not announced. */
val inView = mutableStateListOf<String>()

/** Marks [tag]'s place as on screen while this is. */
@Composable
fun InView(tag: String) = LifecycleStartEffect(tag) {
    inView += tag
    onStopOrDispose { inView -= tag }
}

/** Cancels the app's notification with a tag; the app provides it. */
val LocalClearNotification = staticCompositionLocalOf<(String) -> Unit> { {} }

/** A chat deleted or blocked: its notification and bubble go; the app provides it. */
val LocalForgetChat = staticCompositionLocalOf<(String) -> Unit> { {} }

/** Opening the place a notification is about clears it, and so does coming back to it. */
@Composable
fun ClearNotification(tag: String) {
    InView(tag)
    val clear = LocalClearNotification.current
    LifecycleStartEffect(tag) {
        clear(tag)
        onStopOrDispose {}
    }
}