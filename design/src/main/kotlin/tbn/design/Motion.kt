package tbn.design

import androidx.activity.compose.PredictiveBackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import kotlinx.coroutines.CancellationException

/** The one motion curve and duration for screens and sheets; short, decelerating, no overshoot. */
val Standard = CubicBezierEasing(0.2f, 0f, 0f, 1f)
const val MOTION_MS = 220

fun <T> motion(ms: Int = MOTION_MS) = tween<T>(ms, easing = Standard)

/**
 * A screen pushed over the current one: slides and fades in from the end, follows the predictive back
 * gesture, and leaves the same way. With UI effects off it appears and disappears without animation.
 */
@Composable
fun <T : Any> Pushed(value: T?, onBack: () -> Unit, content: @Composable (T) -> Unit) {
    val effects = LocalEffects.current
    var last by remember { mutableStateOf(value) }
    if (value != null) last = value
    var progress by remember { mutableFloatStateOf(0f) }
    PredictiveBackHandler(enabled = value != null) { events ->
        try {
            events.collect { progress = it.progress }
            onBack()
        } catch (e: CancellationException) {
            progress = 0f
            throw e
        }
    }
    AnimatedVisibility(
        value != null,
        enter = if (effects) slideInHorizontally(motion()) { it / 4 } + fadeIn(motion()) else EnterTransition.None,
        exit = if (effects) slideOutHorizontally(motion()) { it / 4 } + fadeOut(motion()) else ExitTransition.None,
    ) {
        Box(
            Modifier.fillMaxSize().graphicsLayer {
                translationX = progress * size.width * 0.15f
                alpha = 1f - progress * 0.3f
            },
        ) { last?.let { content(it) } }
    }
    LaunchedEffect(value != null) { if (value != null) progress = 0f }
}
