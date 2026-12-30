package tbn.design

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.vector.addPathNodes
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import tbn.core.Social

/** A member's accounts elsewhere, each its network's mark and the name there; [links]: a tap opens it (on the profile). */
@Composable
fun SocialAccounts(socials: List<Social>, modifier: Modifier = Modifier, links: Boolean = false) {
    if (socials.isEmpty()) return
    val p = LocalPalette.current
    val uri = LocalUriHandler.current
    FlowRow(modifier, horizontalArrangement = Arrangement.spacedBy(if (links) Space.sm else Space.lg), verticalArrangement = Arrangement.spacedBy(Space.xs)) {
        socials.forEach { s ->
            Row(
                if (links) Modifier
                    .height(34.dp).clip(CircleShape)
                    .tap(label = "Open ${s.network.label}", role = Role.Button) {
                        // No app or browser for it: nothing to open.
                        try { uri.openUri(s.url) } catch (e: IllegalArgumentException) {}
                    }
                    .background(sheen(p.surface3, p.text, 0.06f)).border(Hairline, p.border, CircleShape).padding(horizontal = Space.lg)
                else Modifier,
                horizontalArrangement = Arrangement.spacedBy(if (links) Space.sm else Space.xs), verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(s.network.mark, s.network.label, Modifier.size(if (links) IconSize.sm else IconSize.xs), tint = p.accentInk)
                Text(
                    s.name, Modifier.widthIn(max = 180.dp), maxLines = 1, overflow = TextOverflow.Ellipsis,
                    style = if (links) MaterialTheme.typography.labelLarge else MaterialTheme.typography.bodySmall, color = if (links) p.text else p.textSecondary,
                )
            }
        }
    }
}

private val Social.Network.mark get() = when (this) {
    Social.Network.X -> xMark
    Social.Network.Instagram -> instagramMark
    Social.Network.Snapchat -> snapchatMark
}

private val ink = SolidColor(Color.Black)

private fun mark(name: String, block: ImageVector.Builder.() -> Unit) = ImageVector.Builder(name, 24.dp, 24.dp, 24f, 24f).apply(block).build()

private fun ImageVector.Builder.line(d: String) {
    addPath(addPathNodes(d), stroke = ink, strokeLineWidth = 2f, strokeLineCap = StrokeCap.Round, strokeLineJoin = StrokeJoin.Round)
}

private val xMark by lazy {
    mark("X") { addPath(addPathNodes("M18.9 1.15h3.68l-8.04 9.19L24 22.85h-7.41l-5.8-7.59-6.64 7.59H.47l8.6-9.83L0 1.15h7.59l5.25 6.94ZM17.61 20.64h2.04L6.49 3.24H4.3Z"), fill = ink) }
}

private val instagramMark by lazy {
    mark("Instagram") {
        line("M7.5 2.5h9a5 5 0 0 1 5 5v9a5 5 0 0 1 -5 5h-9a5 5 0 0 1 -5 -5v-9a5 5 0 0 1 5 -5Z")
        line("M12 7.8a4.2 4.2 0 1 1 0 8.4a4.2 4.2 0 1 1 0 -8.4Z")
        line("M17.2 6.8h.01")
    }
}

private val snapchatMark by lazy {
    mark("Snapchat") {
        line("M12 3.2c3 0 4.7 2.2 4.7 5v2.2c.5.3 1.2.1 1.7-.1c.7-.2 1.2.7.5 1.2c-.6.4-1.7.6-1.8 1.4c-.1 1.2 1.8 3 3.7 3.4c.5.1.5.7.1.9c-.8.5-2 .5-2.3.8c-.3.3-.1 1-.6 1.2c-.6.2-1.5-.3-2.6-.1c-1.1.3-1.9 1.7-3.4 1.7s-2.3-1.4-3.4-1.7c-1.1-.2-2 .3-2.6.1c-.5-.2-.3-.9-.6-1.2c-.3-.3-1.5-.3-2.3-.8c-.4-.2-.4-.8.1-.9c1.9-.4 3.8-2.2 3.7-3.4c-.1-.8-1.2-1-1.8-1.4c-.7-.5-.2-1.4.5-1.2c.5.2 1.2.4 1.7.1V8.2c0-2.8 1.7-5 4.7-5Z")
    }
}
