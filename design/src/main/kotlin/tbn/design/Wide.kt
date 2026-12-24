package tbn.design

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/** Room for two columns side by side: a phone on its side, a tablet either way up. */
@Composable
fun isWide(): Boolean = isSideways() || LocalConfiguration.current.screenWidthDp >= 720

/** Wide and lower than wide: a picture or video stands beside its text, not above it. */
@Composable
fun isSideways(): Boolean = LocalConfiguration.current.run { screenWidthDp >= 600 && screenWidthDp > screenHeightDp }

/** A page's body, centred and no wider than reads well. */
fun Modifier.readable() = fillMaxWidth().wrapContentWidth().widthIn(max = ReadableWidth).fillMaxWidth()

/** [share] of the screen's width, at most [max]: the parts beside others give way on a small phone. */
@Composable
fun widthShare(share: Float, max: Dp): Dp = (LocalConfiguration.current.screenWidthDp * share).dp.coerceAtMost(max)

/**
 * A list and what is [open] from it: pushed over the list on a narrow screen, beside it on a wide one, where [idle] holds
 * the place while nothing is open. Each keeps its place in the tree either way, so turning the phone keeps its state.
 */
@Composable
fun <T : Any> ListDetail(open: T?, onBack: () -> Unit, idle: @Composable () -> Unit, list: @Composable () -> Unit, detail: @Composable (T) -> Unit) {
    val wide = isWide()
    val listWidth = widthShare(0.39f, 340.dp)
    Box(Modifier.fillMaxSize()) {
        Box(if (wide) Modifier.fillMaxHeight().width(listWidth) else Modifier.fillMaxSize().covered(open != null)) { list() }
        Box(Modifier.fillMaxSize().padding(start = if (wide) listWidth else 0.dp).clipToBounds()) {
            if (wide) idle()
            Pushed(open, onBack, content = detail)
        }
        if (wide) Box(Modifier.padding(start = listWidth).fillMaxHeight().width(Hairline).background(LocalPalette.current.border))
    }
}

/**
 * [first] beside [second] on a screen on its side, above it on an upright one, taking [share] of the room; in the tree the two stay
 * where they are, so turning the phone keeps what was typed, scrolled and played.
 */
@Composable
fun Split(share: Float, modifier: Modifier = Modifier, first: @Composable () -> Unit, second: @Composable () -> Unit) {
    val wide = isSideways()
    Layout({ Box(propagateMinConstraints = true) { first() }; Box(propagateMinConstraints = true) { second() } }, modifier) { (a, b), c ->
        val w = if (wide) (c.maxWidth * share).toInt() else c.maxWidth
        val h = if (wide) c.maxHeight else (c.maxHeight * share).toInt()
        val one = a.measure(Constraints.fixed(w, h))
        val two = b.measure(if (wide) Constraints.fixed(c.maxWidth - w, h) else Constraints.fixed(w, c.maxHeight - h))
        layout(c.maxWidth, c.maxHeight) {
            one.place(0, 0)
            two.place(if (wide) w else 0, if (wide) 0 else h)
        }
    }
}
