package tbn.app

import tbn.design.LocalNotifyError
import android.app.ActivityManager
import android.app.Notification
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.drawable.ColorDrawable
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Typeface
import android.icu.text.BreakIterator
import android.net.Uri
import android.os.Build
import android.util.LruCache
import android.os.Bundle
import android.provider.Settings
import android.service.notification.StatusBarNotification
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.pm.ShortcutManagerCompat
import androidx.core.graphics.drawable.IconCompat
import androidx.lifecycle.lifecycleScope
import coil3.request.allowHardware
import coil3.request.ImageRequest
import coil3.request.SuccessResult
import coil3.SingletonImageLoader
import coil3.toBitmap
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import tbn.design.attempt
import tbn.design.launchAccent
import tbn.design.LocalNotify
import tbn.design.PipState
import tbn.design.setAppContent
import tbn.design.windowBackground
import tbn.feature.chat.ChatDb
import tbn.feature.chat.ChatWindow
import tbn.feature.chat.ChatWith
import tbn.core.Conversation
import tbn.feature.chat.LocalChatWindow

private const val CONVERSATION = "conversation"
const val BUBBLE_CLOSED = "bubble_closed"

/** One chat, in the window its bubble opens. */
class BubbleActivity : ComponentActivity() {
    private val app get() = application as App
    private val conversation get() = intent.getStringExtra(CONVERSATION)!!

    override fun onCreate(savedInstanceState: Bundle?) {
        setTheme(app.launchStyle())
        super.onCreate(savedInstanceState)
        window.setBackgroundDrawable(ColorDrawable(windowBackground(app.uiPrefs, this)))
        enableEdgeToEdge()
        val user = intent.getStringExtra(CHAT_WITH)!!
        // Both open in the app's own window, as another task: the bubble folds.
        fun inApp(uid: String) = startActivity(openChat(this, uid))
        fun openProfile(uid: String) = startActivity(openAt(this, uid))
        val pip = PipState()
        // Never cancelled from here: that would close this very window. The system marks the notification as a bubble only
        // around the time this opens, hence the tries.
        val read: (String) -> Unit = { tag ->
            lifecycleScope.launch {
                // Bubbled just now: the picture its notification had gives way to the initial.
                ChatDb.get(app).dao().conversation(tag)?.let { bubbleShortcut(app, it) }
                repeat(10) {
                    if (tag !in app.bubblesOpen || hideBehindBubble(app, tag, open = true)) return@launch
                    delay(300)
                }
            }
        }
        setAppContent(app.uiPrefs) {
            AppWindow(app, read, pip) {
                val navHidden = remember { mutableIntStateOf(0) }
                Shell(app, navHidden, 0.dp, ::openProfile, ::inApp, {}) { _, _, memberPrompt ->
                    CompositionLocalProvider(LocalChatWindow provides ChatWindow(toApp = { inApp(user) })) {
                        ChatWith(app.site.chat, app.site.albums, app.site.profiles, app::mediaSources, user, ::openProfile, memberPrompt, ::finish, conversation)
                    }
                }
            }
        }
    }

    override fun onStart() {
        super.onStart()
        app.bubblesOpen += conversation
        // Read here too: leaving rewrites the unread baseline, as it does after the app's own chats.
        app.chatsSeen = true
    }

    override fun onStop() {
        super.onStop()
        if (isChangingConfigurations) return
        app.bubblesOpen -= conversation
        app.lockIfLeft()
    }
}

private fun manager(context: Context) = context.getSystemService(NotificationManager::class.java)

/** Android 11 and later, except on phones with little memory. Without bubbles the notifications are as they always were. */
fun bubblesSupported(context: Context) = Build.VERSION.SDK_INT >= 30 && !context.getSystemService(ActivityManager::class.java).isLowRamDevice

/** The channel [conversation] was chosen to bubble in. Android keeps that choice per channel: a flash must not leave it. */
fun bubbleChannel(context: Context, conversation: String): String? =
    if (Build.VERSION.SDK_INT < 30) null
    else listOf(CH_MESSAGES, CH_FLASHES).firstOrNull { id -> manager(context).getNotificationChannel(id, conversation)?.let { it.conversationId == conversation && it.canBubble() } == true }

/** Whether the user lets [conversation] bubble: all the app's chats, or this one. */
@Suppress("DEPRECATION")
fun mayBubble(context: Context, conversation: String): Boolean {
    if (Build.VERSION.SDK_INT < 30) return false
    val m = manager(context)
    if (!m.areNotificationsEnabled()) return false
    val chosen = bubbleChannel(context, conversation) != null
    if (Build.VERSION.SDK_INT < 31) return m.areBubblesAllowed() || chosen
    return m.areBubblesEnabled() && when (m.bubblePreference) {
        NotificationManager.BUBBLE_PREFERENCE_ALL -> true
        NotificationManager.BUBBLE_PREFERENCE_SELECTED -> chosen
        else -> false
    }
}

/** The bubble of [c]'s notification: its window, and its [icon] (Android floats the shortcut's where it has one). [expand]: opened at once, without a notification. */
fun bubble(context: Context, c: Conversation, icon: IconCompat, expand: Boolean): NotificationCompat.BubbleMetadata {
    val window = Intent(context, BubbleActivity::class.java).setAction(Intent.ACTION_VIEW).setData(Uri.fromParts("chat", c.uid, null))
        .putExtra(CONVERSATION, c.uid).putExtra(CHAT_WITH, c.userUid)
    // Mutable: the system fills in how the bubble starts it.
    val open = PendingIntent.getActivity(context, 0, window, PendingIntent.FLAG_UPDATE_CURRENT or if (Build.VERSION.SDK_INT >= 31) PendingIntent.FLAG_MUTABLE else 0)
    val closed = PendingIntent.getBroadcast(
        context, (c.uid + BUBBLE_CLOSED).hashCode(), Intent(context, ChatActionReceiver::class.java).setAction(BUBBLE_CLOSED).putExtra(CONVERSATION, c.uid),
        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
    )
    return NotificationCompat.BubbleMetadata.Builder(open, icon).setDeleteIntent(closed)
        .setDesiredHeight(640).setAutoExpandBubble(expand).setSuppressNotification(expand).build()
}

/** The chat's shortcut with the initial its bubble floats. */
suspend fun bubbleShortcut(context: Context, c: Conversation) = pushShortcut(context, c, person(c).build(), bubbleIcon(context, c))

/** Drawn once per chat, name, picture and accent: each message notification asks for it again. */
val bubbleIcons = LruCache<String, IconCompat>(16)

suspend fun bubbleIcon(context: Context, c: Conversation): IconCompat {
    val key = "${c.uid}|${c.name}|${c.avatar.substringBefore('?')}|${launchAccent(context.app.uiPrefs, context)}"
    return bubbleIcons.get(key) ?: drawBubbleIcon(context, c).also { bubbleIcons.put(key, it) }
}

/**
 * What floats over other apps: the first character of the name (a letter, symbol or emoji) over the picture as discreet
 * mode shows it, mere colours (the accent without one). An adaptive icon: 108 dp, of which the middle 72 show.
 */
private suspend fun drawBubbleIcon(context: Context, c: Conversation): IconCompat {
    val size = (108 * context.resources.displayMetrics.density).toInt()
    val icon = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
    val canvas = Canvas(icon)
    canvas.drawColor(launchAccent(context.app.uiPrefs, context))
    val picture = SingletonImageLoader.get(context).execute(ImageRequest.Builder(context).data(c.avatar).size(16).allowHardware(false).build())
    (picture as? SuccessResult)?.image?.toBitmap()?.let { b ->
        val side = minOf(b.width, b.height)
        // Down to a few pixels and smoothly up again: no shape of the picture survives.
        val colours = Bitmap.createScaledBitmap(Bitmap.createBitmap(b, (b.width - side) / 2, (b.height - side) / 2, side, side), 6, 6, true)
        canvas.drawBitmap(colours, null, RectF(0f, 0f, size.toFloat(), size.toFloat()), Paint(Paint.FILTER_BITMAP_FLAG))
    }
    canvas.drawColor(0x40000000)
    val name = c.name.trim().ifEmpty { "?" }
    val first = name.substring(0, BreakIterator.getCharacterInstance().run { setText(name); next() }).uppercase()
    val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        typeface = Typeface.DEFAULT_BOLD
        textSize = size * 0.36f
        textAlign = Paint.Align.CENTER
        strokeJoin = Paint.Join.ROUND
        strokeWidth = size * 0.045f
    }
    val bounds = Rect().also { paint.getTextBounds(first, 0, first.length, it) }
    // A dark rim, then the white fill: legible on any colours.
    for ((style, color) in listOf(Paint.Style.STROKE to 0xE6000000.toInt(), Paint.Style.FILL to 0xFFFFFFFF.toInt())) {
        paint.style = style
        paint.color = color
        canvas.drawText(first, size / 2f, size / 2f - bounds.exactCenterY(), paint)
    }
    return IconCompat.createWithAdaptiveBitmap(icon)
}

private fun shown(context: Context, conversation: String) = manager(context).activeNotifications.firstOrNull { it.tag == conversation && it.id == 0 }

private val StatusBarNotification.isBubble get() = Build.VERSION.SDK_INT >= 30 && notification.flags and Notification.FLAG_BUBBLE != 0

fun hasBubbles(context: Context) = manager(context).activeNotifications.any { it.isBubble }

/**
 * A bubbled chat was read: its notification leaves the shade and the bubble loses its dot, but stays. It leaves the chats'
 * group as well, as cancelling the group's summary takes the members along. [open]: the bubble is unfolded; it must say so,
 * as Android draws a changed icon only with new text or for a bubble that is to be open. False when the chat has no bubble.
 */
fun hideBehindBubble(context: Context, conversation: String, open: Boolean = false): Boolean {
    if (Build.VERSION.SDK_INT < 30) return false
    val n = shown(context, conversation)?.takeIf { it.isBubble }?.notification ?: return false
    val old = n.bubbleMetadata ?: return false
    // Android hides it by itself as the bubble opens, but leaves the group and the icon as they were.
    if (!old.isNotificationSuppressed || n.group != null) {
        repost(context, conversation) {
            setGroup(null)
            setBubbleMetadata(Notification.BubbleMetadata.Builder(old.intent!!, old.icon!!).setDeleteIntent(old.deleteIntent).setDesiredHeight(old.desiredHeight).setAutoExpandBubble(open).setSuppressNotification(true).build())
        }
        // The summary counts this chat until the change has landed.
        context.app.scope.launch {
            delay(1_000)
            updateSummary(context)
        }
    }
    return true
}

/**
 * Deleted or blocked: the notification, and with it the bubble. The system's own record of the chat stays: removing it would
 * hide from the app, but not undo, that the chat bubbles, and a later message would float with its picture.
 */
fun forgetChat(context: Context, conversation: String) {
    NotificationManagerCompat.from(context).cancel(conversation, 0)
    ShortcutManagerCompat.removeDynamicShortcuts(context, listOf(conversation))
    updateSummary(context)
}

/** The user closed the bubble: the hidden notification of a read chat would come back to the shade, so it goes; an unread one stays. */
fun bubbleClosed(context: Context, conversation: String) {
    if (Build.VERSION.SDK_INT >= 30 && shown(context, conversation)?.notification?.bubbleMetadata?.isNotificationSuppressed == true) NotificationManagerCompat.from(context).cancel(conversation, 0)
}

fun popBubbles(context: Context) {
    val bubbles = manager(context).activeNotifications.filter { it.isBubble }
    bubbles.forEach { manager(context).cancel(it.tag, it.id) }
    if (bubbles.isNotEmpty()) updateSummary(context)
}

/**
 * Opens a chat as a bubble, at the user's wish; null where there are none (older Android, little memory, discreet mode).
 * Not allowed yet: the system setting for it opens. None appears despite all: the notification goes again, and a line
 * says so.
 */
@Composable
fun rememberBubbleOpener(app: App): ((String) -> Unit)? {
    val notify = LocalNotify.current
    val fail = LocalNotifyError.current
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    if (Build.VERSION.SDK_INT < 30 || !bubblesSupported(app) || app.uiPrefs.discreet.on) return null
    return remember(context, notify) {
        { conversation ->
            scope.launch {
                // Gone between the menu and the tap (removed, blocked): said, nothing else.
                val c = ChatDb.get(app).dao().conversation(conversation) ?: return@launch notify("This chat is gone")
                if (mayBubble(app, conversation)) attempt(fail) {
                    showMessage(app, c, 1, quiet = true, expand = true)
                    delay(2_000)
                    if (shown(app, conversation)?.isBubble == false) {
                        NotificationManagerCompat.from(app).cancel(conversation, 0)
                        notify("No bubbles on this phone")
                    }
                } else {
                    // Only chosen chats may bubble: this one's own page has the switch, once Android knows the chat. Else the app's.
                    val choose = Build.VERSION.SDK_INT >= 31 && manager(app).bubblePreference == NotificationManager.BUBBLE_PREFERENCE_SELECTED && manager(app).areBubblesEnabled()
                    if (choose) bubbleShortcut(app, c)
                    try {
                        context.startActivity(
                            Intent(if (choose) Settings.ACTION_CHANNEL_NOTIFICATION_SETTINGS else Settings.ACTION_APP_NOTIFICATION_BUBBLE_SETTINGS)
                                .putExtra(Settings.EXTRA_APP_PACKAGE, app.packageName).putExtra(Settings.EXTRA_CHANNEL_ID, CH_MESSAGES).putExtra(Settings.EXTRA_CONVERSATION_ID, conversation)
                        )
                        Toast.makeText(context, "Allow bubbles, then try again", Toast.LENGTH_LONG).show()
                    } catch (e: ActivityNotFoundException) {
                        notify("No bubbles on this phone")
                    }
                }
            }
        }
    }
}
