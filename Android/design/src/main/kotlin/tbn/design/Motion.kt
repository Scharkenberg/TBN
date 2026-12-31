package tbn.design

import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.foundation.layout.Box
import androidx.activity.compose.BackHandler
import androidx.activity.compose.PredictiveBackHandler
import androidx.compose.animation.*
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.runtime.*
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.traversalIndex
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import androidx.lifecycle.viewmodel.compose.LocalViewModelStoreOwner
import androidx.lifecycle.ViewModelStore
import androidx.lifecycle.ViewModelStoreOwner
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

val MotionEasing = CubicBezierEasing(0.2f, 0f, 0f, 1f)
const val MOTION_MS = 220

fun <T> motion(ms: Int = MOTION_MS) = tween<T>(ms, easing = MotionEasing)

/** A small, quick overshoot for things that pop in (badges, marks, buttons). */
fun <T> pop() = spring<T>(dampingRatio = 0.6f, stiffness = 700f)

/** The one way small things appear and go: popped in from a little smaller, eased out. */
val PopIn = scaleIn(pop(), 0.6f) + fadeIn(motion(120))
val PopOut = scaleOut(motion(120), 0.6f) + fadeOut(motion(120))

/** For what comes once the rest is shown, in room kept for it: it fades in. There from the start, it just stands. */
@Composable
fun Modifier.arriving(there: Boolean): Modifier {
    val alpha = animateFloatAsState(if (there) 1f else 0f, motion(), label = "arriving")
    return graphicsLayer { this.alpha = alpha.value }
}

/**
 * The one tab switch, fade-through: the old tab goes quickly, the new one fades in, growing from just under full size.
 * [TabIn]/[TabOut] for the tabs in the app's AnimatedContent; [tabFade] for one that stays composed (the map).
 */
private const val TAB_SCALE = 0.985f
val TabIn = fadeIn(motion(160)) + scaleIn(motion(200), TAB_SCALE)
val TabOut = fadeOut(motion(60))

@Composable
fun Modifier.tabFade(shown: Boolean): Modifier {
    val effects = LocalEffects.current
    val alpha = remember { Animatable(0f) }
    val scale = remember { Animatable(TAB_SCALE) }
    LaunchedEffect(shown, effects) {
        when {
            !effects -> {
                alpha.snapTo(if (shown) 1f else 0f)
                scale.snapTo(1f)
            }
            shown -> {
                scale.snapTo(TAB_SCALE)
                launch { scale.animateTo(1f, motion(200)) }
                alpha.animateTo(1f, motion(160))
            }
            else -> alpha.animateTo(0f, motion(60))
        }
    }
    return graphicsLayer {
        this.alpha = alpha.value
        scaleX = scale.value
        scaleY = scale.value
    }
}

/** The one way a strip (a notice, a revealed line) opens and closes. */
val RevealIn = expandVertically(motion()) + fadeIn(motion())
val RevealOut = shrinkVertically(motion()) + fadeOut(motion())

/**
 * True under a page or a tab that is not shown: back handlers there stand down, so back only ever acts on what is on top,
 * one step at a time.
 */
val LocalCovered = compositionLocalOf { false }

/**
 * [content] while not [shown] (under a page, another tab, the lock): its lifecycle held at CREATED, so what repeats on
 * STARTED rests (fetches, read receipts, refreshes, the map), and marked covered, so its back handlers stand down.
 */
@Composable
fun Shown(shown: Boolean, content: @Composable () -> Unit) {
    val outer = LocalLifecycleOwner.current.lifecycle
    val gated = remember(outer) { GatedLifecycle(outer, shown) }
    DisposableEffect(gated) { onDispose { outer.removeObserver(gated) } }
    SideEffect { gated.open = shown }
    CompositionLocalProvider(LocalLifecycleOwner provides gated, LocalCovered provides (LocalCovered.current || !shown)) {
        Box(Modifier.covered(!shown), propagateMinConstraints = true) { content() }
    }
}

/** Nothing of what lies under another screen is read out: a screen reader would reach what looks out between the parts of the one on top. */
internal fun Modifier.covered(on: Boolean) = if (on) clearAndSetSemantics {} else this

/** [outer], held at CREATED while not [open]. */
private class GatedLifecycle(private val outer: Lifecycle, open: Boolean) : LifecycleOwner, LifecycleEventObserver {
    private val registry = LifecycleRegistry(this)
    override val lifecycle: Lifecycle get() = registry
    var open = open
        set(value) {
            field = value
            sync()
        }

    init {
        sync()
        outer.addObserver(this)
    }

    override fun onStateChanged(source: LifecycleOwner, event: Lifecycle.Event) = sync()

    private fun sync() {
        val s = outer.currentState
        registry.currentState = if (open || s < Lifecycle.State.STARTED) s else Lifecycle.State.CREATED
    }
}

/** Back for what this screen shows on top ([enabled]), never while something covers it. */
@Composable
fun Back(enabled: Boolean = true, onBack: () -> Unit) = BackHandler(enabled && !LocalCovered.current, onBack)

/** A screen over the current one: a [PageStack] of one. */
@Composable
fun <T : Any> Pushed(value: T?, onBack: () -> Unit, content: @Composable (T) -> Unit) =
    PageStack(listOfNotNull(value), onBack, content = content)

/** One page of a [PageStack]: how far it is slid out (0 in place, 1 gone), and whether it is on its way out. */
private class Layer<T : Any>(val page: T, slid: Float) {
    val offset = Animatable(slid)
    var leaving by mutableStateOf(false)
}

/**
 * Screens over the current one, [stack] from the bottom up. A new page slides in from the edge over the one beneath, a
 * popped one slides all the way out, and back's swipe moves the top page with the finger, the page beneath already in place
 * under it. The top page and the one beneath stay composed (each with its own view models); deeper ones come back from
 * their saved state when uncovered.
 */
@Composable
fun <T : Any> PageStack(stack: List<T>, onBack: () -> Unit, content: @Composable (T) -> Unit) {
    val effects = LocalEffects.current
    val layers = remember { mutableStateListOf<Layer<T>>() }
    val scope = rememberCoroutineScope()
    // Animations run on the screen's scope: a change of the stack mid-slide does not cut them short.
    LaunchedEffect(stack) {
        stack.forEach { page ->
            val layer = layers.find { it.page == page }
            when {
                layer == null -> Layer(page, if (effects) 1f else 0f).also { l ->
                    layers += l
                    scope.launch { l.offset.animateTo(0f, motion()) }
                }
                // Shown again while on its way out (a video reopened): back into place, from where it was.
                layer.leaving -> {
                    layer.leaving = false
                    scope.launch { layer.offset.animateTo(0f, motion()) }
                }
            }
        }
        layers.filter { it.page !in stack && !it.leaving }.onEach { it.leaving = true }.forEach { l ->
            // Replaced, it stays in place until the page that takes it is over it: what is beneath never shows between the two.
            val next = layers.lastOrNull()?.takeIf { !it.leaving && it != l }
            scope.launch {
                if (next != null) snapshotFlow { next.offset.value == 0f || next.leaving }.first { it }
                if (next == null || next.leaving) if (effects) l.offset.animateTo(1f, motion()) else l.offset.snapTo(1f)
                if (l.leaving) layers.remove(l)
            }
        }
    }
    val top = layers.lastOrNull { !it.leaving }
    val covered = LocalCovered.current
    // Registered anew with each page, so it comes before back handlers left enabled by the screens underneath.
    key(top?.page) {
        PredictiveBackHandler(enabled = top != null && !covered) { events ->
            try {
                events.collect { top!!.offset.snapTo(it.progress) }
                onBack()
            } catch (e: CancellationException) {
                scope.launch { top!!.offset.animateTo(0f, motion()) }
                throw e
            }
        }
    }
    if (layers.isEmpty()) return
    // The nav bar comes back as the last page starts to leave, under it, not after it: nothing pops in late. On a wide
    // screen the tabs stay, beside the pages.
    if (top != null && !isWide()) HideNav()
    val inset = with(LocalDensity.current) { WindowInsets.navigationBars.getBottom(this).toDp() }
    val live = layers.indexOf(top)
    // Sliding, the top page shows the one beneath: that one runs meanwhile, still without back.
    val sliding by remember(top) { derivedStateOf { top != null && top.offset.value > 0f } }
    Box(Modifier.fillMaxSize()) {
        layers.forEachIndexed { i, l ->
            // The top page, the one beneath it (what back reveals), and any on their way out above them. The key around the
            // condition: inside it, a page would be built anew when one below it goes.
            key(l.page) {
                if (i >= live - 1) Box(
                    Modifier.fillMaxSize()
                        .graphicsLayer { translationX = size.width * l.offset.value }
                        .pointerInput(Unit) {}.semantics { traversalIndex = -1f }
                        .background(LocalPalette.current.background),
                ) {
                    // Focus comes here: a field left focused underneath gives up the keyboard, and none on the page takes it.
                    // Beside the page, not around it: around it, older Androids' back would only leave the page's field.
                    Box(Modifier.size(1.dp).holdFocus())
                    WithOwnStore { CompositionLocalProvider(LocalBottomInset provides inset, LocalCovered provides (covered || l !== top)) { Shown(l === top || sliding && i == live - 1) { content(l.page) } } }
                }
            }
        }
    }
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
