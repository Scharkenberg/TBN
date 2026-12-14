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
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.widthIn
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.traversalIndex
import androidx.lifecycle.ViewModelStore
import androidx.lifecycle.ViewModelStoreOwner
import androidx.lifecycle.viewmodel.compose.LocalViewModelStoreOwner
import kotlinx.coroutines.CancellationException

val MotionEasing = CubicBezierEasing(0.2f, 0f, 0f, 1f)
const val MOTION_MS = 220

fun <T> motion(ms: Int = MOTION_MS) = tween<T>(ms, easing = MotionEasing)

/**
 * A screen over the current one. Follows predictive back; no animation with effects off.
 * Each value gets its own ViewModel store, cleared when it leaves.
 */
@Composable
fun <T : Any> Pushed(value: T?, onBack: () -> Unit, fullWidth: Boolean = false, content: @Composable (T) -> Unit) {
    val effects = LocalEffects.current
    val last = remember { arrayOfNulls<Any>(1) }
    if (value != null) last[0] = value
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
            }.background(LocalPalette.current.background).pointerInput(Unit) {}.semantics { traversalIndex = -1f },
            contentAlignment = Alignment.TopCenter,
        ) {
            Box(if (fullWidth) Modifier.fillMaxSize() else Modifier.widthIn(max = ReadableWidth).fillMaxSize()) {
                @Suppress("UNCHECKED_CAST")
                val current = last[0] as T?
                if (current != null) key(current) { WithOwnStore { content(current) } }
            }
        }
    }
    LaunchedEffect(value != null) { if (value != null) progress = 0f }
}

@Composable
private fun WithOwnStore(content: @Composable () -> Unit) {
    val owner = remember {
        object : ViewModelStoreOwner {
            override val viewModelStore = ViewModelStore()
        }
    }
    DisposableEffect(owner) { onDispose { owner.viewModelStore.clear() } }
    CompositionLocalProvider(LocalViewModelStoreOwner provides owner, content = content)
}