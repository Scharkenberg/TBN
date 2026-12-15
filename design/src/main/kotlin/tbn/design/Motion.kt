package tbn.design

import androidx.activity.compose.PredictiveBackHandler
import androidx.compose.animation.*
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.runtime.*
import androidx.compose.runtime.key
import androidx.compose.ui.Alignment
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.traversalIndex
import androidx.lifecycle.viewmodel.compose.LocalViewModelStoreOwner
import androidx.lifecycle.ViewModelStore
import androidx.lifecycle.ViewModelStoreOwner
import kotlinx.coroutines.CancellationException

val MotionEasing = CubicBezierEasing(0.2f, 0f, 0f, 1f)
const val MOTION_MS = 220

fun <T> motion(ms: Int = MOTION_MS) = tween<T>(ms, easing = MotionEasing)

/**
 * A screen over the current one. Follows predictive back; no animation with effects off.
 * It hides the nav bar and gets its own bottom inset, so the screen underneath keeps its layout and scroll.
 * Each value gets its own ViewModel store, cleared when it leaves.
 */
@Composable
fun <T : Any> Pushed(value: T?, onBack: () -> Unit, fullWidth: Boolean = false, depth: (T) -> Int = { 0 }, content: @Composable (T) -> Unit) {
    val effects = LocalEffects.current
    val last = remember { arrayOfNulls<Any>(1) }
    if (value != null) last[0] = value
    var progress by remember { mutableFloatStateOf(0f) }
    // Registered anew with each page, so it comes before back handlers left enabled by the screens underneath.
    key(value) { PredictiveBackHandler(enabled = value != null) { events ->
        try {
            events.collect { progress = it.progress }
            // The gesture already moved the page; whatever shows next starts from rest, not from where the finger left off.
            progress = 0f
            onBack()
        } catch (e: CancellationException) {
            progress = 0f
            throw e
        }
    } }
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
                HideNav()
                val inset = with(LocalDensity.current) { WindowInsets.navigationBars.getBottom(this).toDp() }
                // One page over another (a profile opened from a profile): the new one slides in over a fade; each keeps its own store.
                if (current != null) AnimatedContent(
                    current, label = "page",
                    // Forward: the new page slides in opaque over the old one, which stays until covered. Back ([depth] lower):
                    // the top page slides away over the one beneath. Never a see-through moment.
                    transitionSpec = {
                        when {
                            !effects -> EnterTransition.None togetherWith ExitTransition.None
                            depth(targetState) >= depth(initialState) ->
                                (slideInHorizontally(motion()) { it / 4 } + fadeIn(motion(140))) togetherWith ExitTransition.KeepUntilTransitionsFinished
                            else -> (EnterTransition.None togetherWith (slideOutHorizontally(motion()) { it / 4 } + fadeOut(motion(180)))).apply { targetContentZIndex = -1f }
                        }
                    },
                ) { page ->
                    // Focus goes to the page itself: a field left focused underneath gives up the keyboard, and none on the page takes it.
                    Box(Modifier.fillMaxSize().background(LocalPalette.current.background).holdFocus()) { WithOwnStore { CompositionLocalProvider(LocalBottomInset provides inset) { content(page) } } }
                }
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
