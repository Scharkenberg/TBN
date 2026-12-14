package tbn.design

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import coil3.compose.AsyncImage
import tbn.core.Member
import tbn.core.Presence

enum class Level(val step: Int) { Card(1), Raised(2), Overlay(3) }

@Composable
fun Modifier.layer(level: Level, shape: Shape = MaterialTheme.shapes.medium, border: Boolean = true): Modifier {
    val p = LocalPalette.current
    val surface = when (level) {
        Level.Card -> p.surface1
        Level.Raised -> p.surface2
        Level.Overlay -> p.surface3
    }
    return this
        .shadow(p.shadow * level.step, shape, clip = false, ambientColor = p.media.copy(alpha = 0.25f), spotColor = p.media.copy(alpha = 0.3f))
        .then(if (border) Modifier.border(1.dp, p.border, shape) else Modifier)
        .background(surface, shape)
        .clip(shape)
}

@Composable
fun StatusDot(presence: Presence, modifier: Modifier = Modifier, size: Dp = 10.dp) {
    val p = LocalPalette.current
    Canvas(modifier.size(size)) {
        val r = this.size.minDimension / 2
        val w = 2.dp.toPx()
        when (presence) {
            Presence.Online -> drawCircle(p.online, r)
            Presence.Recent -> {
                drawCircle(p.recent, r - w / 2, style = Stroke(w))
                drawArc(p.recent, 90f, 180f, true, Offset.Zero, Size(r * 2, r * 2))
            }
            Presence.Offline -> drawCircle(p.offline, r - w / 2, style = Stroke(w))
        }
    }
}

fun Presence.label() = when (this) {
    Presence.Online -> "online"
    Presence.Recent -> "active today"
    Presence.Offline -> "offline"
}

@Composable
fun Avatar(url: String, presence: Presence?, size: Dp, modifier: Modifier = Modifier) {
    val p = LocalPalette.current
    Box(modifier.size(size)) {
        AsyncImage(url, null, Modifier.size(size).clip(CircleShape).border(1.dp, p.border, CircleShape), contentScale = ContentScale.Crop)
        if (presence != null) StatusDot(
            presence,
            Modifier.align(Alignment.BottomEnd).background(p.surface1, CircleShape).padding(2.dp),
        )
    }
}

@Composable
fun MemberCard(m: Member, modifier: Modifier = Modifier) {
    val description = listOf(m.name, m.age, m.city, m.presence.label()).filter { it.isNotEmpty() }.joinToString(", ")
    Column(modifier.layer(Level.Card).clearAndSetSemantics { contentDescription = description }) {
        AsyncImage(m.avatar, null, Modifier.fillMaxWidth().aspectRatio(1f), contentScale = ContentScale.Crop)
        Column(Modifier.padding(horizontal = 8.dp, vertical = 6.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                StatusDot(m.presence)
                Spacer(Modifier.width(6.dp))
                Text(m.name, style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, false))
                if (m.age.isNotEmpty()) Text(" ${m.age}", style = MaterialTheme.typography.titleSmall, maxLines = 1)
            }
            Text(
                m.city,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}
