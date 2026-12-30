package tbn.design

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.Star
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.unit.dp
import tbn.core.Comment

/** Up to five stars, the given ones lit. */
@Composable
fun Stars(rating: Int, modifier: Modifier = Modifier) {
    val p = LocalPalette.current
    Row(modifier.clearAndSetSemantics { contentDescription = "$rating of 5" }) {
        repeat(5) { i -> Icon(Icons.Rounded.Star, null, Modifier.size(IconSize.xs), tint = if (i < rating) p.recent else p.border) }
    }
}

/** A testimonial or a video's comment as a card: who wrote it and when, then the words behind an accent bar, as a quote. */
@Composable
fun CommentCard(c: Comment, modifier: Modifier = Modifier, onDelete: (() -> Unit)? = null) {
    val p = LocalPalette.current
    Column(modifier.fillMaxWidth().layer(Level.Card).padding(Space.md), verticalArrangement = Arrangement.spacedBy(Space.sm)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Avatar(c.avatar, null, AvatarSize.sm, uid = c.userUid)
            Column(Modifier.weight(1f).padding(start = Space.sm)) {
                NameAge(c.name, c.age, uid = c.userUid)
                c.at?.let { Text(it.label(), style = MaterialTheme.typography.labelSmall, color = p.textSecondary) }
            }
            if (c.rating > 0) Stars(c.rating, Modifier.padding(start = Space.sm))
            if (c.deletable && onDelete != null) IconAction(Icons.Rounded.Delete, "Delete", onDelete, tint = p.textSecondary)
        }
        if (c.text.isNotEmpty()) Row(Modifier.height(IntrinsicSize.Min)) {
            Box(Modifier.width(3.dp).fillMaxHeight().background(p.accent.copy(alpha = 0.5f), CircleShape))
            Text(c.text, Modifier.padding(start = Space.sm), style = MaterialTheme.typography.bodyMedium)
        }
    }
}
