package tbn.design

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.VectorConverter
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalAccessibilityManager
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleStartEffect
import kotlin.math.abs
import kotlin.math.sign
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** News while the app is open. [tag]: the place it is about, as a notification's; [avatar] null: none shown (discreet mode). */
class Toast(val tag: String, val icon: ImageVector, val title: String, val text: String, val avatar: String?, val count: Int, val onOpen: () -> Unit)

/** Shows a [Toast] over whatever is open; a newer one takes its place. */
val LocalToast = staticCompositionLocalOf<(Toast) -> Unit> { {} }

private const val TOAST_MS = 4_500L

/**
 * The toast's place, at the top: it drops in, opens on a tap, goes by a swipe up or to a side, or by itself. Under a dialog,
 * a sheet or a viewer it waits until that closes; it goes as soon as its place is in view.
 */
@Composable
internal fun ToastArea(toast: Toast?, modifier: Modifier, onDone: () -> Unit) {
    val shown = toast?.takeIf { it.tag !in inView }
    val focused = LocalWindowInfo.current.isWindowFocused
    val stay = LocalAccessibilityManager.current?.calculateRecommendedTimeoutMillis(TOAST_MS, containsIcons = true, containsText = true, containsControls = true) ?: TOAST_MS
    LaunchedEffect(toast, shown != null, focused) {
        if (toast != null && shown == null) onDone()
        else if (toast != null && focused) {
            delay(stay)
            onDone()
        }
    }
    // News of before is no news on coming back.
    LifecycleStartEffect(Unit) { onStopOrDispose { onDone() } }
    AnimatedContent(
        shown, modifier.windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Top + WindowInsetsSides.Horizontal)), label = "toast",
        contentAlignment = Alignment.TopCenter, contentKey = { it?.tag },
        transitionSpec = {
            (slideInVertically(spring(0.72f, 380f)) { -it } + scaleIn(spring(0.72f, 380f), 0.9f) + fadeIn(motion(140)))
                .togetherWith(slideOutVertically(motion()) { -it } + fadeOut(motion(160))).using(SizeTransform(clip = false))
        },
    ) { t -> if (t != null) ToastCard(t, onDone) }
}

@Composable
private fun ToastCard(t: Toast, onDone: () -> Unit) {
    val p = LocalPalette.current
    val scope = rememberCoroutineScope()
    val done by rememberUpdatedState(onDone)
    val shift = remember { Animatable(Offset.Zero, Offset.VectorConverter) }
    // The kind's mark pops onto the picture once the card has landed.
    val mark = remember { Animatable(0f) }
    LaunchedEffect(t.icon) {
        delay(160)
        mark.animateTo(1f, pop())
    }
    Row(
        Modifier
            .padding(Space.md).widthIn(max = 420.dp).fillMaxWidth()
            .graphicsLayer {
                translationX = shift.value.x
                translationY = shift.value.y
                alpha = 1f - (abs(shift.value.x) / size.width).coerceIn(0f, 1f)
            }
            .pointerInput(Unit) {
                val far = size.width / 4f
                val up = 20.dp.toPx()
                fun release() = scope.launch {
                    val at = shift.value
                    when {
                        abs(at.x) > far -> {
                            shift.animateTo(Offset(at.x.sign * size.width, at.y), motion(140))
                            done()
                        }
                        at.y < -up -> done()
                        else -> shift.animateTo(Offset.Zero, pop())
                    }
                }
                detectDragGestures(onDragEnd = { release() }, onDragCancel = { release() }) { change, by ->
                    change.consume()
                    scope.launch { shift.snapTo((shift.value + by).let { Offset(it.x, it.y.coerceAtMost(0f)) }) }
                }
            }
            .layer(Level.Overlay, PanelShape)
            .clickable(role = Role.Button, onClickLabel = "Open") {
                done()
                t.onOpen()
            }
            .semantics { liveRegion = LiveRegionMode.Polite }
            .padding(horizontal = Space.lg, vertical = 10.dp),
        horizontalArrangement = Arrangement.spacedBy(Space.lg), verticalAlignment = Alignment.CenterVertically,
    ) {
        Box {
            val pop = Modifier.graphicsLayer { scaleX = mark.value; scaleY = mark.value }
            if (t.avatar == null) Box(Modifier.size(AvatarSize.sm).background(p.accentSoft, CircleShape), contentAlignment = Alignment.Center) {
                Icon(t.icon, null, pop.size(IconSize.md), tint = p.accentInk)
            } else {
                Avatar(t.avatar, null, 40.dp)
                Box(
                    Modifier.align(Alignment.BottomEnd).then(pop).size(18.dp).background(p.accent, CircleShape).border(Hairline, p.surface3, CircleShape),
                    contentAlignment = Alignment.Center,
                ) { Icon(t.icon, null, Modifier.size(11.dp), tint = p.onAccent) }
            }
        }
        Column(Modifier.weight(1f)) {
            Text(t.title, style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (t.text.isNotEmpty()) Text(t.text, style = MaterialTheme.typography.bodySmall, color = p.textSecondary, maxLines = 2, overflow = TextOverflow.Ellipsis)
        }
        if (t.count > 1) CountTag(t.count)
    }
}
