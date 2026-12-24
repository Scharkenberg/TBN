package tbn.feature.chat

import android.os.Build
import android.content.ActivityNotFoundException
import android.content.ClipData
import android.content.Intent
import android.location.Location
import android.net.Uri
import androidx.compose.animation.*
import androidx.compose.animation.core.animate
import androidx.compose.foundation.*
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.awaitHorizontalTouchSlopOrCancellation
import androidx.compose.foundation.gestures.horizontalDrag
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.foundation.lazy.grid.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.appendInlineContent
import androidx.compose.foundation.text.InlineTextContent
import androidx.compose.material.icons.automirrored.rounded.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.draw.CacheDrawScope
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.DrawResult
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawOutline
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.layout
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.ClipEntry
import androidx.compose.ui.platform.LocalClipboard
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.Placeholder
import androidx.compose.ui.text.PlaceholderVerticalAlign
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.*
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.exoplayer.source.MediaSource
import coil3.compose.AsyncImage
import kotlinx.coroutines.launch
import tbn.core.reactions
import tbn.design.*

// A message as it looks: the bubble, what is in it, its reactions and its menu.

internal val ChatRow.Msg.side get() = if (self) Alignment.End else Alignment.Start

/** A message's row: the messages of a group close together. */
internal fun Modifier.bubbleRow(r: ChatRow.Msg) = fillMaxWidth().padding(top = if (r.firstOfGroup) Space.md else 2.dp)

/** One material for every bubble: fill, a soft sheen at the top and a rim that catches the light. */
@Composable
internal fun Modifier.bubble(shape: Shape, fill: Color, clip: Boolean = false): Modifier {
    val dark = LocalPalette.current.dark
    // Outline and brushes are built once per size and inputs, then fill, sheen and rim are drawn in one pass.
    val draw: CacheDrawScope.() -> DrawResult = remember(shape, fill, dark) {
        {
            val outline = shape.createOutline(size, layoutDirection, this)
            val sheen = Brush.verticalGradient(0f to Color.White.copy(alpha = if (dark) 0.05f else 0.3f), 0.6f to Color.Transparent)
            val edge = if (dark) Color.White.copy(alpha = 0.1f) else Color.Black.copy(alpha = 0.13f)
            val rimBrush = Brush.verticalGradient(listOf(Color.White.copy(alpha = if (dark) 0.16f else 0.9f), edge))
            val stroke = Stroke(Hairline.toPx())
            onDrawBehind {
                drawOutline(outline, fill)
                drawOutline(outline, sheen)
                drawOutline(outline, rimBrush, style = stroke)
            }
        }
    }
    return (if (dark) this else shadow(1.dp, shape)).drawWithCache(draw).then(if (clip) Modifier.clip(shape) else Modifier)
}

private val ticksContent = mapOf(
    // Sized to the marks plus a small lead; the canvas fills the slot and centres them, so they sit on the time's centre line.
    "read" to InlineTextContent(Placeholder(19.sp, 12.sp, PlaceholderVerticalAlign.TextCenter)) { Ticks(true, Modifier.fillMaxSize().padding(start = 4.dp)) },
    "sent" to InlineTextContent(Placeholder(14.sp, 12.sp, PlaceholderVerticalAlign.TextCenter)) { Ticks(false, Modifier.fillMaxSize().padding(start = 4.dp)) },
    "sending" to InlineTextContent(Placeholder(14.sp, 12.sp, PlaceholderVerticalAlign.TextCenter)) {
        Icon(Icons.Rounded.Schedule, null, Modifier.fillMaxSize().padding(start = 4.dp), tint = LocalPalette.current.textSecondary)
    },
    "failed" to InlineTextContent(Placeholder(14.sp, 12.sp, PlaceholderVerticalAlign.TextCenter)) {
        Icon(Icons.Rounded.ErrorOutline, null, Modifier.fillMaxSize().padding(start = 4.dp), tint = LocalPalette.current.error)
    },
)

/** How far an own message got; also the id of its mark in [ticksContent]. */
private val ChatRow.Msg.progress get() = if (pending != null) if (pending.failed) "failed" else "sending" else if (m.read) "read" else "sent"

/** A bubble goes as far as 86 % of its row, short of a stripe too long to read on a wide screen. */
private val BubbleWidth = Modifier.layout { m, c ->
    val bubble = m.measure(c.copy(maxWidth = minOf((c.maxWidth * 0.86f).toInt(), 520.dp.roundToPx())))
    layout(bubble.width, bubble.height) { bubble.place(0, 0) }
}

/** A message as a chat shows it. [act]: what it does when touched; [audioSources] null: a voice message does not play. */
@Composable
internal fun MessageBubble(
    r: ChatRow.Msg, name: String, modifier: Modifier = Modifier, act: Modifier = Modifier, translation: String? = null, audioSources: MediaSource.Factory? = null,
) {
    val p = LocalPalette.current
    val m = r.m
    val flash = m.type == "flash"
    val media = m.photoUrl.isNotEmpty() && !m.deleted
    // Inside a group the corners facing the neighbours are squared, so the run reads as one block.
    val joinTop = if (r.firstOfGroup) Radius.bubble else Radius.xs
    val joinBottom = if (r.lastOfGroup) Radius.bubble else Radius.xs
    val shape = if (r.self) RoundedCornerShape(Radius.bubble, joinTop, joinBottom, Radius.bubble)
    else RoundedCornerShape(joinTop, Radius.bubble, Radius.bubble, joinBottom)
    Column(
        modifier
            .then(BubbleWidth)
            .bubble(shape, if (r.self) p.bubbleSelf else p.bubbleOther, clip = media)
            .semantics(mergeDescendants = true) {
                contentDescription = listOf(
                    if (r.self) "You" else name, if (flash) "flash" else "", m.kind(), if (m.deleted) "" else m.text.smileysAsText(),
                    if (r.reacted.isEmpty()) "" else "reactions " + r.reacted.joinToString(" "), r.time,
                    if (r.self) r.progress else "",
                ).filter { it.isNotEmpty() }.joinToString(", ")
            }
            .then(act)
            .padding(horizontal = if (media) Space.xs else 10.dp, vertical = if (media) Space.xs else Space.sm),
    ) { BubbleContent(r, name, media, flash, translation, audioSources) }
}

/** The reactions to a message, under its bubble. */
@Composable
internal fun Reactions(r: ChatRow.Msg) {
    if (r.reacted.isNotEmpty() && !r.m.deleted) Text(
        r.reacted.joinToString(" "),
        Modifier.padding(horizontal = Space.sm).bubble(CircleShape, LocalPalette.current.bubbleOther).padding(horizontal = Space.sm, vertical = 1.dp).clearAndSetSemantics {},
        style = MaterialTheme.typography.bodySmall,
    )
}

/** A [MessageBubble] in the thread: swiped to reply, tapped, held for its menu. */
@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun Bubble(
    vm: ThreadViewModel,
    r: ChatRow.Msg,
    name: String,
    save: (MediaKind, suspend () -> String) -> Unit,
    modifier: Modifier,
    translation: String?,
    audioSources: MediaSource.Factory,
    onOpen: () -> Unit,
    onReply: () -> Unit,
    onDelete: () -> Unit,
) {
    val p = LocalPalette.current
    val m = r.m
    val haptic = LocalHapticFeedback.current
    var menu by remember { mutableStateOf(false) }
    val opens = m.mediaRef.isNotEmpty() && !m.deleted
    // Swipe to reply: leftward on theirs, rightward on own, from anywhere in the 75 % of the row on the message's side.
    // The bubble follows the finger up to a stop; past the mark a tick of haptics, and letting go replies.
    // The finger moves a plain value (no coroutine per move); one animation brings the bubble back.
    var shift by remember { mutableFloatStateOf(0f) }
    val scope = rememberCoroutineScope()
    val density = LocalDensity.current
    val mark = with(density) { 56.dp.toPx() }
    val stop = with(density) { 76.dp.toPx() }
    val dir = if (r.self) 1f else -1f
    val reply by rememberUpdatedState(onReply)
    Column(
        modifier.bubbleRow(r)
            .pointerInput(r.self, m.deleted, r.pending) {
                if (m.deleted || r.pending != null) return@pointerInput
                awaitEachGesture {
                    val down = awaitFirstDown(requireUnconsumed = false)
                    val zone = size.width * 0.75f
                    if (if (r.self) down.position.x < size.width - zone else down.position.x > zone) return@awaitEachGesture
                    val start = awaitHorizontalTouchSlopOrCancellation(down.id) { change, over -> if (over * dir > 0) change.consume() }
                        ?: return@awaitEachGesture
                    var x = 0f
                    var armed = false
                    horizontalDrag(start.id) { change ->
                        x = (x + change.positionChange().x * dir).coerceIn(0f, stop)
                        shift = x * dir
                        if (!armed && x >= mark) haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                        armed = x >= mark
                        change.consume()
                    }
                    if (armed) reply()
                    scope.launch { animate(shift, 0f, animationSpec = motion()) { v, _ -> shift = v } }
                }
            },
        horizontalAlignment = r.side,
    ) {
        Box {
            // The reply arrow in the space the bubble leaves, growing in as the swipe nears the mark.
            Icon(
                Icons.AutoMirrored.Rounded.Reply, null,
                Modifier.align(if (r.self) Alignment.CenterStart else Alignment.CenterEnd)
                    .offset(x = if (r.self) (-36).dp else 36.dp).size(IconSize.md)
                    .graphicsLayer { val f = (shift * dir / mark).coerceIn(0f, 1f); alpha = f; scaleX = 0.6f + 0.4f * f; scaleY = scaleX },
                tint = p.accentInk,
            )
            MessageBubble(
                r, name, Modifier.graphicsLayer { translationX = shift },
                Modifier.combinedClickable(
                    enabled = r.pending == null || r.pending.failed,
                    onClickLabel = if (r.pending != null) "Retry" else if (opens) "Open" else "Options",
                    onClick = { if (r.pending != null) vm.retry(r.pending) else if (opens) onOpen() else menu = true },
                    onLongClick = if (r.pending != null) null else ({
                        haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                        menu = true
                    }),
                ),
                translation, audioSources,
            )
            BubbleMenu(vm, r, menu, translation, save, { menu = false }, onReply, onDelete)
        }
        if (r.pending?.failed == true) Row(verticalAlignment = Alignment.CenterVertically) {
            Text("Not sent · Retry", Modifier.clip(RoundedCornerShape(Radius.xs)).clickable { vm.retry(r.pending) }.padding(vertical = Space.sm), style = MaterialTheme.typography.labelSmall, color = p.error)
            IconAction(Icons.Rounded.Close, "Discard", { vm.discard(r.pending) }, tint = p.textSecondary)
        }
        if (r.asks) Row(Modifier.padding(top = Space.xs), horizontalArrangement = Arrangement.spacedBy(Space.sm)) {
            Answer("Accept", Icons.Rounded.Videocam, p.accent, p.onAccent) { vm.send("Yes, let's do it", m) }
            Answer("Refuse", Icons.Rounded.Close, p.surface3, p.text) { vm.send("Not now, sorry", m) }
        }
        Reactions(r)
    }
}

/** An answer to a webcam request: a message quoting it. */
@Composable
private fun Answer(label: String, icon: ImageVector, fill: Color, ink: Color, onClick: () -> Unit) = Row(
    Modifier.clip(CircleShape).background(fill).tap(onClick = onClick).heightIn(min = 40.dp).padding(horizontal = Space.lg),
    verticalAlignment = Alignment.CenterVertically,
) {
    Icon(icon, null, Modifier.size(IconSize.sm), tint = ink)
    Text(label, Modifier.padding(start = Space.xs), style = MaterialTheme.typography.labelLarge, color = ink)
}

/** What a message is, over its text. */
@Composable
private fun Tag(label: String, icon: ImageVector) {
    val p = LocalPalette.current
    Row(
        Modifier.padding(bottom = Space.xs).background(p.accent, CircleShape).padding(start = Space.xs, end = Space.sm, top = Space.xxs, bottom = Space.xxs),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(icon, null, Modifier.size(14.dp), tint = p.onAccent)
        Text(label, Modifier.padding(start = Space.xxs), style = MaterialTheme.typography.labelMedium, color = p.onAccent)
    }
}

@Composable
private fun BubbleMedia(r: ChatRow.Msg) {
    val p = LocalPalette.current
    val m = r.m
    if (m.expiring && !r.self) Row(Modifier.padding(horizontal = Space.md, vertical = Space.sm), verticalAlignment = Alignment.CenterVertically) {
        Icon(if (m.viewed) Icons.Rounded.VisibilityOff else Icons.Rounded.Timer, null, Modifier.size(IconSize.sm), tint = if (m.viewed) p.textSecondary else p.accentInk)
        Text(if (m.viewed) "Viewed" else "View once", Modifier.padding(start = Space.sm), style = MaterialTheme.typography.bodyMedium, color = if (m.viewed) p.textSecondary else p.text)
    }
    else Box {
        AsyncImage(peopleImage(m.photoUrl), null, Modifier.size(210.dp).clip(CardShape).background(p.media), contentScale = ContentScale.Crop)
        if (m.video) PlayMark(Modifier.align(Alignment.Center), 44.dp)
        if (m.expiring) Row(
            Modifier.align(Alignment.TopStart).padding(Space.sm).mediaTag(),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(if (m.viewed) Icons.Rounded.VisibilityOff else Icons.Rounded.Timer, null, Modifier.size(12.dp), tint = p.onMedia)
            Text(if (m.viewed) " Viewed" else " View once", style = MaterialTheme.typography.labelSmall, color = p.onMedia)
        }
        if (m.live) MediaChip("Live", Modifier.align(Alignment.TopEnd).padding(Space.sm))
    }
}

@Composable
private fun BubbleContent(r: ChatRow.Msg, name: String, media: Boolean, flash: Boolean, translation: String?, audioSources: MediaSource.Factory?) {
    val p = LocalPalette.current
    val m = r.m
    val context = LocalContext.current
    var noMaps by remember { mutableStateOf(false) }
    if (m.quote.isNotEmpty() && !m.deleted) QuoteBlock(r.quotesSelf?.let { if (it) "You" else name }, m.quote, Modifier.padding(bottom = Space.xs))
    if (m.mediaRef.isNotEmpty() && !m.deleted) BubbleMedia(r)
    if (m.audio.isNotEmpty() && !m.deleted) AudioClip(m.audio, audioSources)
    if (m.location.isNotEmpty() && !m.deleted) Row(
        Modifier.clip(RoundedCornerShape(Radius.sm)).tap {
            try {
                context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("geo:${m.location}?q=${m.location}")))
            } catch (e: ActivityNotFoundException) {
                noMaps = true
            }
        }.padding(vertical = Space.xxs),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(Icons.Rounded.LocationOn, null, Modifier.size(IconSize.sm), tint = p.accentInk)
        Text(if (noMaps) "No maps app" else "Location", Modifier.padding(start = Space.xs), style = MaterialTheme.typography.bodyMedium, color = p.accentInk)
    }
    // A flash says so, also once deleted: a tag of its own, the bubble keeps its sender's colour.
    if (flash) Tag("Flash", Icons.Rounded.Bolt)
    if (m.webcam && !m.deleted) Tag("Webcam", Icons.Rounded.Videocam)
    val small = MaterialTheme.typography.labelSmall.fontSize
    val body = remember(m.deleted, m.text, r.time, r.progress, p) {
        buildAnnotatedString {
            if (m.deleted) withStyle(SpanStyle(fontStyle = FontStyle.Italic, color = p.textSecondary)) { append(m.kind()) } else appendWithSmileys(m.text)
            withStyle(SpanStyle(color = p.textSecondary, fontSize = small)) { append("  " + r.time) }
            if (r.self) appendInlineContent(r.progress, r.progress)
        }
    }
    // Smileys: large when the message is nothing else, as on the site; in line with the words otherwise.
    val inline = remember(m.text, p) {
        if ("[e:" !in m.text || m.deleted) ticksContent else ticksContent + smileyContent(if (onlySmileys(m.text)) 2.8.em else SmileyInline, p.text)
    }
    Text(body, Modifier.padding(horizontal = if (media) Space.sm else 0.dp), style = MaterialTheme.typography.bodyLarge, color = p.text, inlineContent = inline)
    if (translation != null) Text(translation, style = MaterialTheme.typography.bodyMedium, fontStyle = FontStyle.Italic, color = p.textSecondary)
}

/**
 * A quoted message, as messengers show it: a tinted block with an accent bar, who wrote it in the accent, the text
 * beneath. [author] null leaves the name out (the quoted message is not loaded).
 */
@Composable
internal fun QuoteBlock(author: String?, text: String, modifier: Modifier = Modifier, lines: Int = 2) {
    val p = LocalPalette.current
    Row(modifier.height(IntrinsicSize.Min).clip(RoundedCornerShape(Radius.sm)).background(p.text.copy(alpha = 0.07f))) {
        Box(Modifier.width(3.dp).fillMaxHeight().background(p.accent))
        Column(Modifier.padding(horizontal = Space.sm, vertical = Space.xs)) {
            if (author != null) Text(author, style = MaterialTheme.typography.labelMedium, color = p.accentInk, maxLines = 1)
            TextWithSmileys(text, Modifier, MaterialTheme.typography.bodySmall, p.textSecondary, lines)
        }
    }
}

@Composable
private fun BubbleMenu(
    vm: ThreadViewModel, r: ChatRow.Msg, open: Boolean, translation: String?, save: (MediaKind, suspend () -> String) -> Unit, onDismiss: () -> Unit,
    onReply: () -> Unit, onDelete: () -> Unit,
) {
    val p = LocalPalette.current
    val m = r.m
    val clipboard = LocalClipboard.current
    val scope = rememberCoroutineScope()
    fun pick(action: () -> Unit) = closing({ onDismiss() }, action)
    CompactMenu(open, onDismiss) {
        Text(
            dateTime(m.date) + if (r.self && m.readAt > 0) "\nRead " + dateTime(m.readAt) else "",
            Modifier.padding(horizontal = Space.row, vertical = Space.sm), style = MaterialTheme.typography.labelSmall, color = p.textSecondary,
        )
        if (m.deleted) return@CompactMenu
        Row(Modifier.padding(horizontal = Space.sm)) {
            reactions.forEach { (id, emoji) ->
                // As wide as the menu lets eight be, as high as a finger needs.
                Box(Modifier.weight(1f).height(RowHeight.list).tap(label = "React", onClick = pick { vm.react(m, id, r.myReaction) }), contentAlignment = Alignment.Center) {
                    Text(
                        emoji, Modifier.background(if (id == r.myReaction) p.accentSoft else Color.Transparent, CircleShape).padding(Space.xs),
                        style = MaterialTheme.typography.titleLarge,
                    )
                }
            }
        }
        MenuItem("Reply", Icons.AutoMirrored.Rounded.Reply, pick(onReply))
        if (m.text.isNotEmpty()) MenuItem("Copy", Icons.Rounded.ContentCopy, pick { scope.launch {
            clipboard.setClipEntry(ClipEntry(ClipData.newPlainText("message", m.text)))
            // Android 13 and later show it themselves.
            if (Build.VERSION.SDK_INT < 33) vm.notice.value = "Copied"
        } })
        if (m.text.isNotEmpty() && translation == null) MenuItem("Translate", Icons.Rounded.Translate, pick { vm.translate(m) })
        // View-once media of the other member is saved from the viewer's private copy only.
        if (m.mediaRef.isNotEmpty() && !(m.expiring && !r.self)) MenuItem("Save to gallery", Icons.Rounded.Download, pick { save(if (m.video) MediaKind.Video else MediaKind.Image) { vm.mediaUrl(m) } })
        if (m.audio.isNotEmpty()) MenuItem("Save to gallery", Icons.Rounded.Download, pick { save(MediaKind.Audio) { m.audio } })
        if (r.self) MenuItem("Delete", Icons.Rounded.Delete, pick(onDelete), destructive = true)
    }
}

@Composable
private fun AudioClip(url: String, sources: MediaSource.Factory?) {
    val p = LocalPalette.current
    var started by remember { mutableStateOf(false) }
    Row(Modifier.width(220.dp).padding(vertical = Space.xxs), verticalAlignment = Alignment.CenterVertically) {
        if (!started || sources == null) {
            IconAction(Icons.Rounded.PlayArrow, "Play", { started = true }, tint = p.accentInk)
            Text(VOICE_MESSAGE, style = MaterialTheme.typography.bodyMedium, color = p.textSecondary)
            return@Row
        }
        val player = rememberPlayer(url, sources, video = false) { MediaItem.fromUri(url) }
        if (player == null) {
            // In the button's place, so the row stands still.
            Box(Modifier.size(48.dp), contentAlignment = Alignment.Center) { Progress(small = true) }
            Text(VOICE_MESSAGE, style = MaterialTheme.typography.bodyMedium, color = p.textSecondary)
            return@Row
        }
        var playing by remember { mutableStateOf(true) }
        PlayerEvents(player) { object : Player.Listener {
            override fun onIsPlayingChanged(isPlaying: Boolean) {
                playing = isPlaying
            }

            // Played to the end: back to the play button, and the player (with its buffers) is released.
            override fun onPlaybackStateChanged(state: Int) {
                if (state == Player.STATE_ENDED) started = false
            }
        } }
        val (position, duration) = rememberProgress(player)
        IconAction(if (playing) Icons.Rounded.Pause else Icons.Rounded.PlayArrow, if (playing) "Pause" else "Play", {
            if (!playing && player.playbackState == Player.STATE_ENDED) player.seekTo(0)
            player.playWhenReady = !playing
        }, tint = p.accentInk)
        LinearProgressIndicator({ if (duration > 0) position.toFloat() / duration else 0f }, Modifier.weight(1f).height(3.dp), color = p.accentInk, trackColor = p.border)
        Text(formatTime(if (playing) position else duration), Modifier.padding(start = Space.md), style = MaterialTheme.typography.labelSmall, color = p.textSecondary)
    }
}
