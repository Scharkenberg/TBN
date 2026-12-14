package tbn.feature.chat

import android.Manifest
import android.content.ActivityNotFoundException
import android.content.ClipData
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.location.Location
import android.location.LocationManager
import android.net.Uri
import android.os.Handler
import android.os.Looper
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.core.spring
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyItemScope
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.InlineTextContent
import androidx.compose.foundation.text.appendInlineContent
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.Reply
import androidx.compose.material.icons.automirrored.rounded.Send
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Bolt
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material.icons.rounded.LocationOn
import androidx.compose.material.icons.rounded.Mic
import androidx.compose.material.icons.rounded.MoreVert
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Schedule
import androidx.compose.material.icons.rounded.Timer
import androidx.compose.material.icons.rounded.Translate
import androidx.compose.material.icons.rounded.VisibilityOff
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.ClipEntry
import androidx.compose.ui.platform.LocalClipboard
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.Placeholder
import androidx.compose.ui.text.PlaceholderVerticalAlign
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.core.content.ContextCompat
import androidx.core.location.LocationManagerCompat
import androidx.core.os.CancellationSignal
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.repeatOnLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.exoplayer.source.MediaSource
import coil3.compose.AsyncImage
import java.io.File
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.coroutines.resume
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import tbn.core.Albums
import tbn.core.Chat
import tbn.core.Profiles
import tbn.core.friendly
import tbn.core.reactions
import tbn.design.Avatar
import tbn.design.CardShape
import tbn.design.CompactField
import tbn.design.CompactMenu
import tbn.design.HideNav
import tbn.design.IconAction
import tbn.design.Hairline
import tbn.design.Level
import tbn.design.LocalEffects
import tbn.design.LocalPalette
import tbn.design.MediaPage
import tbn.design.MediaViewer
import tbn.design.MenuItem
import tbn.design.Notice
import tbn.design.OnNearEnd
import tbn.design.Palette
import tbn.design.PanelShape
import tbn.design.Progress
import tbn.design.Radius
import tbn.design.ReportDialog
import tbn.design.Space
import tbn.design.TbnDialog
import tbn.design.TbnTextButton
import tbn.design.Ticks
import tbn.design.TopBar
import tbn.design.TypingDots
import tbn.design.bar
import tbn.design.dateTime
import tbn.design.formatTime
import tbn.design.label
import tbn.design.layer
import tbn.design.rememberPlayer
import tbn.design.rememberProgress
import tbn.design.uploadOf

private val Tile = 88.dp
private const val FIX_MAX_AGE_MS = 120_000L
private val BubbleRadius = 20.dp

private sealed interface Prompt {
    data object Block : Prompt
    data object Report : Prompt
    data object Archive : Prompt
    class DeleteMessage(val m: MessageEntity) : Prompt
}

private class Viewing(val page: MediaPage, val once: Boolean, val m: MessageEntity)

@Composable
fun ThreadScreen(
    chat: Chat,
    albums: Albums,
    profiles: Profiles,
    mediaSources: (cached: Boolean) -> MediaSource.Factory,
    dao: ChatDao,
    uid: String,
    initialText: String,
    onOpenProfile: (String) -> Unit,
    onBack: () -> Unit,
) {
    val vm = viewModel { ThreadViewModel(chat, albums, profiles, dao, uid) }
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    LaunchedEffect(vm) { lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) { vm.live() } }
    val error by vm.error.collectAsStateWithLifecycle()
    val notice by vm.notice.collectAsStateWithLifecycle()
    var replyTo by remember { mutableStateOf<MessageEntity?>(null) }
    var viewing by remember { mutableStateOf<Viewing?>(null) }
    var prompt by remember { mutableStateOf<Prompt?>(null) }
    var showMedia by remember { mutableStateOf(false) }
    var opening by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    HideNav()
    fun open(m: MessageEntity) {
        if (opening || m.deleted || m.mediaRef.isEmpty() || (m.expiring && m.viewed && m.senderUid != vm.myUid)) return
        opening = true
        scope.launch {
            try {
                viewing = Viewing(MediaPage(vm.mediaUrl(m), m.video), m.expiring, m)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                vm.error.value = e.friendly()
            } finally {
                opening = false
            }
        }
    }
    Column(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.navigationBars.union(WindowInsets.ime))) {
        ThreadTopBar(vm, onBack, onOpenProfile, { showMedia = true }) { prompt = it }
        Notice(error, error = true)
        Notice(notice) { vm.notice.value = null }
        MessageList(vm, mediaSources, Modifier.weight(1f), ::open, { replyTo = it }) { prompt = Prompt.DeleteMessage(it) }
        Composer(vm, initialText, replyTo) { replyTo = null }
    }
    ThreadPrompts(vm, prompt, onBack) { prompt = null }
    if (showMedia) MediaList(vm, { showMedia = false }) {
        showMedia = false
        open(it)
    }
    viewing?.let { v -> MediaViewer(listOf(v.page), 0, mediaSources, { viewing = null }, cache = !v.once, onShown = { vm.shown(v.m) }) }
}

@Composable
private fun ThreadTopBar(vm: ThreadViewModel, onBack: () -> Unit, onOpenProfile: (String) -> Unit, onMedia: () -> Unit, onPrompt: (Prompt) -> Unit) {
    val c by vm.conversation.collectAsStateWithLifecycle()
    val presence by vm.presence.collectAsStateWithLifecycle()
    val typing by vm.typing.collectAsStateWithLifecycle()
    val favorite by vm.favorite.collectAsStateWithLifecycle()
    var menu by remember { mutableStateOf(false) }
    val conversation = c
    fun pick(action: () -> Unit): () -> Unit = {
        menu = false
        action()
    }
    TopBar(
        title = conversation?.name.orEmpty(),
        onBack = onBack,
        subtitle = if (typing) null else presence.label(),
        leading = { if (conversation != null) Avatar(conversation.avatar, presence, 34.dp) },
        onTitleClick = { if (conversation != null) onOpenProfile(conversation.userUid) },
    ) {
        if (conversation != null) Box {
            IconAction(Icons.Rounded.MoreVert, "More", { menu = true })
            CompactMenu(menu, { menu = false }) {
                MenuItem("Media", null, pick(onMedia))
                MenuItem(if (favorite == true) "Remove from favorites" else "Add to favorites", null, pick(vm::toggleFavorite))
                MenuItem("Block", null, pick { onPrompt(Prompt.Block) })
                MenuItem("Report", null, pick { onPrompt(Prompt.Report) })
                MenuItem("Delete discussion", null, pick { onPrompt(Prompt.Archive) }, destructive = true)
            }
        }
    }
}

@Composable
private fun ThreadPrompts(vm: ThreadViewModel, prompt: Prompt?, onBack: () -> Unit, onDone: () -> Unit) {
    val c by vm.conversation.collectAsStateWithLifecycle()
    when (prompt) {
        Prompt.Block -> TbnDialog("Block ${c!!.name}?", onDone, confirm = "Block", destructive = true, onConfirm = {
            onDone()
            vm.block(onBack)
        })
        Prompt.Report -> ReportDialog(onDone) { type, message, mine ->
            onDone()
            vm.report(type, message, mine)
        }
        Prompt.Archive -> TbnDialog("Delete discussion?", onDone, confirm = "Delete", destructive = true, onConfirm = {
            onDone()
            vm.archive(onBack)
        })
        is Prompt.DeleteMessage -> TbnDialog("Delete message?", onDone, confirm = "Delete", destructive = true, onConfirm = {
            onDone()
            vm.delete(prompt.m)
        })
        null -> {}
    }
}

@Composable
private fun Modifier.listItem(scope: LazyItemScope): Modifier = with(scope) {
    if (LocalEffects.current) animateItem(fadeInSpec = spring(stiffness = 600f), placementSpec = spring(stiffness = 500f), fadeOutSpec = spring(stiffness = 600f))
    else this@listItem
}

@Composable
private fun MessageList(
    vm: ThreadViewModel,
    mediaSources: (Boolean) -> MediaSource.Factory,
    modifier: Modifier,
    onOpen: (MessageEntity) -> Unit,
    onReply: (MessageEntity) -> Unit,
    onDelete: (MessageEntity) -> Unit,
) {
    val rows by vm.rows.collectAsStateWithLifecycle()
    val pending by vm.pending.collectAsStateWithLifecycle()
    val typing by vm.typing.collectAsStateWithLifecycle()
    val translations by vm.translations.collectAsStateWithLifecycle()
    val p = LocalPalette.current
    val list = rememberLazyListState()
    OnNearEnd(list, 5, vm::older)
    val newest = (rows.firstOrNull() as? ChatRow.Msg)?.m
    LaunchedEffect(pending.size, typing, newest?.postId) {
        if (list.firstVisibleItemIndex <= pending.size + 2 || newest?.senderUid == vm.myUid) list.scrollToItem(0)
    }
    LazyColumn(modifier.fillMaxWidth(), state = list, reverseLayout = true, contentPadding = PaddingValues(horizontal = Space.md, vertical = Space.sm)) {
        items(pending.asReversed(), key = { "p${it.id}" }) { m ->
            Column(Modifier.fillMaxWidth().listItem(this).padding(top = Space.xxs), horizontalAlignment = Alignment.End) {
                Row(
                    Modifier.widthIn(max = 300.dp).bubble(RoundedCornerShape(BubbleRadius), p.bubbleSelf.copy(alpha = if (m.failed) 1f else 0.7f))
                        .clickable(enabled = m.failed) { vm.retry(m) }.padding(horizontal = 10.dp, vertical = Space.sm),
                    verticalAlignment = Alignment.Bottom,
                ) {
                    Text(if (m.audio != null) "Voice message" else m.text, Modifier.weight(1f, false), style = MaterialTheme.typography.bodyLarge)
                    Icon(
                        if (m.failed) Icons.Rounded.ErrorOutline else Icons.Rounded.Schedule, null, Modifier.padding(start = Space.sm).size(13.dp),
                        tint = if (m.failed) p.error else p.textSecondary,
                    )
                }
                if (m.failed) Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("Not sent · Retry", style = MaterialTheme.typography.labelSmall, color = p.error)
                    IconAction(Icons.Rounded.Close, "Discard", { vm.discard(m) }, tint = p.textSecondary)
                }
            }
        }
        if (typing) item(key = "typing") {
            Box(Modifier.listItem(this).padding(top = Space.sm)) {
                Box(Modifier.bubble(CardShape, p.incoming()).padding(horizontal = Space.lg, vertical = 10.dp)) { TypingDots() }
            }
        }
        items(
            rows, key = { r -> if (r is ChatRow.Msg) r.m.postId else "day${(r as ChatRow.Day).t}" },
            contentType = { r -> if (r is ChatRow.Msg) if (r.m.mediaRef.isNotEmpty()) 1 else 0 else 2 },
        ) { r ->
            when (r) {
                is ChatRow.Day -> Box(Modifier.fillMaxWidth().padding(vertical = Space.md), contentAlignment = Alignment.Center) { DayLabel(r.t) }
                is ChatRow.Msg -> Bubble(vm, r, Modifier.listItem(this), translations[r.m.postId], mediaSources(true), { onOpen(r.m) }, { onReply(r.m) }) { onDelete(r.m) }
            }
        }
    }
}

/** Incoming bubbles: a step above the background, so they stand out on AMOLED black too. */
private fun Palette.incoming() = if (dark) surface2 else surface1

/** One material for every bubble: fill, a soft sheen at the top and a rim that catches the light. */
@Composable
private fun Modifier.bubble(shape: Shape, fill: Color, rim: Color? = null): Modifier {
    val p = LocalPalette.current
    val highlight = Color.White.copy(alpha = if (p.dark) 0.16f else 0.9f)
    val edge = rim ?: if (p.dark) Color.White.copy(alpha = 0.06f) else Color.Black.copy(alpha = 0.08f)
    val sheen = Color.White.copy(alpha = if (p.dark) 0.05f else 0.3f)
    return shadow(if (p.dark) 0.dp else 1.dp, shape)
        .background(fill, shape)
        .background(Brush.verticalGradient(0f to sheen, 0.6f to Color.Transparent), shape)
        .border(Hairline, Brush.verticalGradient(listOf(highlight, edge)), shape)
        .clip(shape)
}

private val ticksContent = mapOf(
    "read" to InlineTextContent(Placeholder(19.sp, 10.sp, PlaceholderVerticalAlign.TextCenter)) { Ticks(true, Modifier.padding(start = Space.xs)) },
    "sent" to InlineTextContent(Placeholder(19.sp, 10.sp, PlaceholderVerticalAlign.TextCenter)) { Ticks(false, Modifier.padding(start = Space.xs)) },
)

private fun MessageEntity.kind() = when {
    deleted -> "deleted"
    audio.isNotEmpty() -> "Voice message"
    location.isNotEmpty() -> "Location"
    expiring -> "View once"
    mediaRef.isNotEmpty() -> if (video) "Video" else "Photo"
    else -> ""
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun Bubble(
    vm: ThreadViewModel,
    r: ChatRow.Msg,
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
    val name = vm.conversation.collectAsStateWithLifecycle().value?.name.orEmpty()
    var menu by remember { mutableStateOf(false) }
    val flash = m.type == "flash"
    val media = m.photoUrl.isNotEmpty() && !m.deleted
    val opens = m.mediaRef.isNotEmpty() && !m.deleted
    // Inside a group the corners facing the neighbours are squared, so the run reads as one block.
    val joinTop = if (r.firstOfGroup) BubbleRadius else Radius.xs
    val joinBottom = if (r.lastOfGroup) BubbleRadius else Radius.xs
    val shape = if (r.self) RoundedCornerShape(BubbleRadius, joinTop, joinBottom, BubbleRadius)
    else RoundedCornerShape(joinTop, BubbleRadius, BubbleRadius, joinBottom)
    Column(modifier.fillMaxWidth().padding(top = if (r.firstOfGroup) Space.md else 2.dp), horizontalAlignment = if (r.self) Alignment.End else Alignment.Start) {
        Box {
            Column(
                Modifier
                    .widthIn(max = 290.dp)
                    .bubble(shape, if (flash) p.accentSoft else if (r.self) p.bubbleSelf else p.incoming(), if (flash) p.accent.copy(alpha = 0.5f) else null)
                    .semantics(mergeDescendants = true) {
                        contentDescription = listOf(
                            if (r.self) "You" else name, if (flash) "flash" else "", m.kind(), if (m.deleted) "" else m.text,
                            if (r.reacted.isEmpty()) "" else "reactions " + r.reacted.joinToString(" "), r.time,
                            if (r.self) if (m.read) "read" else "sent" else "",
                        ).filter { it.isNotEmpty() }.joinToString(", ")
                    }
                    .combinedClickable(
                        onClickLabel = if (opens) "Open" else "Options",
                        onClick = { if (opens) onOpen() else menu = true },
                        onLongClick = {
                            haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                            menu = true
                        },
                    )
                    .padding(horizontal = if (media) Space.xs else 10.dp, vertical = if (media) Space.xs else Space.sm),
            ) { BubbleContent(r, media, flash, translation, audioSources) }
            BubbleMenu(vm, r, menu, translation, { menu = false }, onReply, onDelete)
        }
        if (r.reacted.isNotEmpty() && !m.deleted) Text(
            r.reacted.joinToString(" "),
            Modifier.padding(horizontal = Space.sm).bubble(CircleShape, LocalPalette.current.incoming()).padding(horizontal = Space.sm, vertical = 1.dp).clearAndSetSemantics {},
            style = MaterialTheme.typography.bodySmall,
        )
    }
}

@Composable
private fun BubbleMedia(r: ChatRow.Msg) {
    val p = LocalPalette.current
    val m = r.m
    if (m.expiring && !r.self) Row(Modifier.padding(horizontal = Space.md, vertical = Space.sm), verticalAlignment = Alignment.CenterVertically) {
        Icon(if (m.viewed) Icons.Rounded.VisibilityOff else Icons.Rounded.Timer, null, Modifier.size(18.dp), tint = if (m.viewed) p.textSecondary else p.accent)
        Text(if (m.viewed) "Viewed" else "View once", Modifier.padding(start = Space.sm), style = MaterialTheme.typography.bodyMedium, color = if (m.viewed) p.textSecondary else p.text)
    }
    else Box {
        AsyncImage(m.photoUrl, null, Modifier.size(210.dp).clip(CardShape).background(p.media), contentScale = ContentScale.Crop)
        if (m.video) Icon(Icons.Rounded.PlayArrow, null, Modifier.align(Alignment.Center).size(40.dp).background(p.scrim, CircleShape).padding(Space.sm), tint = p.onMedia)
        if (m.expiring) Row(
            Modifier.align(Alignment.TopStart).padding(Space.sm).background(p.scrim, CircleShape).padding(horizontal = Space.sm, vertical = Space.xxs),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(if (m.viewed) Icons.Rounded.VisibilityOff else Icons.Rounded.Timer, null, Modifier.size(12.dp), tint = p.onMedia)
            Text(if (m.viewed) " Viewed" else " View once", style = MaterialTheme.typography.labelSmall, color = p.onMedia)
        }
    }
}

@Composable
private fun BubbleContent(r: ChatRow.Msg, media: Boolean, flash: Boolean, translation: String?, audioSources: MediaSource.Factory) {
    val p = LocalPalette.current
    val m = r.m
    val context = LocalContext.current
    var noMaps by remember { mutableStateOf(false) }
    if (m.quote.isNotEmpty() && !m.deleted) Row(Modifier.padding(bottom = 3.dp)) {
        Box(Modifier.width(2.dp).height(30.dp).background(p.accent, RoundedCornerShape(1.dp)))
        Text(m.quote, Modifier.padding(start = Space.sm), maxLines = 2, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodySmall, color = p.textSecondary)
    }
    if (m.mediaRef.isNotEmpty() && !m.deleted) BubbleMedia(r)
    if (m.audio.isNotEmpty() && !m.deleted) AudioClip(m.audio, audioSources)
    if (m.location.isNotEmpty() && !m.deleted) Row(
        Modifier.clip(RoundedCornerShape(Radius.sm)).clickable(role = Role.Button) {
            try {
                context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("geo:${m.location}?q=${m.location}")))
            } catch (e: ActivityNotFoundException) {
                noMaps = true
            }
        }.padding(vertical = Space.xxs),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(Icons.Rounded.LocationOn, null, Modifier.size(18.dp), tint = p.accent)
        Text(if (noMaps) "No maps app" else "Location", Modifier.padding(start = Space.xs), style = MaterialTheme.typography.bodyMedium, color = p.accent)
    }
    if (flash && !m.deleted) Row(verticalAlignment = Alignment.CenterVertically) {
        Icon(Icons.Rounded.Bolt, null, Modifier.size(16.dp), tint = p.accent)
        Text("Flash", Modifier.padding(start = Space.xxs), style = MaterialTheme.typography.labelMedium, color = p.accent)
    }
    val small = MaterialTheme.typography.labelSmall.fontSize
    val body = remember(m.deleted, m.text, r.time, m.read, p) {
        buildAnnotatedString {
            if (m.deleted) withStyle(SpanStyle(fontStyle = FontStyle.Italic, color = p.textSecondary)) { append("Message deleted") } else append(m.text)
            withStyle(SpanStyle(color = p.textSecondary, fontSize = small)) { append("  " + r.time) }
            if (r.self) appendInlineContent(if (m.read) "read" else "sent", if (m.read) "read" else "sent")
        }
    }
    Text(body, Modifier.padding(horizontal = if (media) Space.sm else 0.dp), style = MaterialTheme.typography.bodyLarge, color = p.text, inlineContent = ticksContent)
    if (translation != null) Text(translation, style = MaterialTheme.typography.bodyMedium, fontStyle = FontStyle.Italic, color = p.textSecondary)
}

@Composable
private fun BubbleMenu(vm: ThreadViewModel, r: ChatRow.Msg, open: Boolean, translation: String?, onDismiss: () -> Unit, onReply: () -> Unit, onDelete: () -> Unit) {
    val p = LocalPalette.current
    val m = r.m
    val context = LocalContext.current
    val clipboard = LocalClipboard.current
    val scope = rememberCoroutineScope()
    fun pick(action: () -> Unit): () -> Unit = {
        onDismiss()
        action()
    }
    CompactMenu(open, onDismiss) {
        Text(dateTime(context, m.date), Modifier.padding(horizontal = Space.row, vertical = Space.sm), style = MaterialTheme.typography.labelSmall, color = p.textSecondary)
        if (m.deleted) return@CompactMenu
        Row(Modifier.padding(horizontal = Space.sm)) {
            reactions.forEach { (id, emoji) ->
                Text(
                    emoji,
                    Modifier.clip(CircleShape).background(if (id == r.myReaction) p.accentSoft else Color.Transparent)
                        .clickable(onClickLabel = "React", onClick = pick { vm.react(m, id, r.myReaction) }).padding(Space.xs),
                    style = MaterialTheme.typography.titleLarge,
                )
            }
        }
        MenuItem("Reply", Icons.AutoMirrored.Rounded.Reply, pick(onReply))
        if (m.text.isNotEmpty()) MenuItem("Copy", Icons.Rounded.ContentCopy, pick { scope.launch { clipboard.setClipEntry(ClipEntry(ClipData.newPlainText("message", m.text))) } })
        if (m.text.isNotEmpty() && translation == null) MenuItem("Translate", Icons.Rounded.Translate, pick { vm.translate(m) })
        if (r.self) MenuItem("Delete", Icons.Rounded.Delete, pick(onDelete), destructive = true)
    }
}

@Composable
private fun Composer(vm: ThreadViewModel, initialText: String, replyTo: MessageEntity?, onReplyDone: () -> Unit) {
    val p = LocalPalette.current
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val haptic = LocalHapticFeedback.current
    var text by rememberSaveable { mutableStateOf(initialText) }
    val busy by vm.busy.collectAsStateWithLifecycle()
    val progress by vm.progress.collectAsStateWithLifecycle()
    var attach by remember { mutableStateOf(false) }
    var expiring by rememberSaveable { mutableStateOf(false) }
    var showAlbum by remember { mutableStateOf(false) }
    var showPredefined by remember { mutableStateOf(false) }
    var recording by remember { mutableStateOf(false) }
    var location by remember { mutableStateOf<Location?>(null) }
    fun granted(permission: String) = context.checkSelfPermission(permission) == PackageManager.PERMISSION_GRANTED
    fun locate() = scope.launch {
        location = currentLocation(context)
        if (location == null) vm.error.value = "No location yet"
    }
    val askMic = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { if (it) recording = true else vm.error.value = "Microphone access needed" }
    val askLocation = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { if (it) locate() else vm.error.value = "Location access needed" }
    val pickDevice = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { u ->
        if (u != null) scope.launch { vm.sendFromDevice(withContext(Dispatchers.IO) { context.uploadOf(u) }, expiring) }
    }
    fun pick(action: () -> Unit): () -> Unit = {
        attach = false
        action()
    }
    Column(Modifier.fillMaxWidth().bar(hairlineTop = true, hairlineBottom = false).padding(horizontal = Space.sm, vertical = 5.dp)) {
        replyTo?.let { q ->
            Row(Modifier.fillMaxWidth().padding(start = Space.md, bottom = Space.xs), verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.width(2.dp).height(28.dp).background(p.accent, RoundedCornerShape(1.dp)))
                Text(
                    q.text.ifEmpty { q.kind() }, Modifier.weight(1f).padding(start = Space.md), maxLines = 1, overflow = TextOverflow.Ellipsis,
                    style = MaterialTheme.typography.bodySmall, color = p.textSecondary,
                )
                IconAction(Icons.Rounded.Close, "Cancel reply", onReplyDone)
            }
        }
        Row(verticalAlignment = Alignment.Bottom) {
            Box {
                val f = progress
                if (busy) Box(Modifier.size(48.dp), contentAlignment = Alignment.Center) { if (f != null) Progress({ f }) else Progress(small = true) }
                else IconAction(
                    if (expiring) Icons.Rounded.Timer else Icons.Rounded.Add, if (expiring) "Attach, view once" else "Attach", { attach = true },
                    tint = if (expiring) p.accent else p.textSecondary,
                )
                CompactMenu(attach, { attach = false }) {
                    MenuItem("Gallery", null, pick { pickDevice.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageAndVideo)) })
                    MenuItem("Private album", null, pick {
                        vm.loadAlbum()
                        showAlbum = true
                    })
                    MenuItem("Voice message", null, pick { if (granted(Manifest.permission.RECORD_AUDIO)) recording = true else askMic.launch(Manifest.permission.RECORD_AUDIO) })
                    MenuItem("Send location", null, pick {
                        if (granted(Manifest.permission.ACCESS_COARSE_LOCATION)) locate() else askLocation.launch(Manifest.permission.ACCESS_COARSE_LOCATION)
                    })
                    MenuItem("Quick replies", null, pick {
                        vm.loadPredefined()
                        showPredefined = true
                    })
                    MenuItem("View once", null, { expiring = !expiring }, selected = expiring)
                }
            }
            CompactField(text, {
                text = it
                vm.onInput()
            }, "Message", Modifier.weight(1f).padding(vertical = Space.xs), singleLine = false, maxLines = 6)
            Box(Modifier.size(48.dp), contentAlignment = Alignment.Center) {
                androidx.compose.animation.AnimatedVisibility(visible = text.isNotBlank(), enter = scaleIn() + fadeIn(), exit = scaleOut() + fadeOut()) {
                    Box(
                        Modifier.size(36.dp).clip(CircleShape).background(p.accent).clickable(role = Role.Button) {
                            haptic.performHapticFeedback(HapticFeedbackType.Confirm)
                            vm.send(text.trim(), replyTo)
                            text = ""
                            onReplyDone()
                        },
                        contentAlignment = Alignment.Center,
                    ) { Icon(Icons.AutoMirrored.Rounded.Send, "Send", Modifier.size(18.dp), tint = p.onAccent) }
                }
            }
        }
    }
    if (showAlbum) AlbumPicker(vm, { showAlbum = false }) { uids ->
        vm.sendFromAlbum(uids, expiring)
        showAlbum = false
    }
    if (showPredefined) PredefinedPicker(vm, { showPredefined = false }) { id ->
        showPredefined = false
        scope.launch {
            try {
                text += vm.usePredefined(id)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                vm.error.value = e.friendly()
            }
        }
    }
    if (recording) Recorder(vm) { recording = false }
    location?.let { l ->
        TbnDialog("Send your location?", { location = null }, confirm = "Send", onConfirm = {
            vm.sendLocation(l.latitude, l.longitude)
            location = null
        })
    }
}

/** A fix younger than 2 min, else a fresh one; null when location is off. */
@Suppress("MissingPermission")
private suspend fun currentLocation(context: Context): Location? {
    val lm = context.getSystemService(LocationManager::class.java)
    if (!lm.isProviderEnabled(LocationManager.NETWORK_PROVIDER)) return null
    val last = lm.getLastKnownLocation(LocationManager.NETWORK_PROVIDER)
    if (last != null && System.currentTimeMillis() - last.time < FIX_MAX_AGE_MS) return last
    return suspendCancellableCoroutine { c ->
        val signal = CancellationSignal()
        c.invokeOnCancellation { signal.cancel() }
        LocationManagerCompat.getCurrentLocation(lm, LocationManager.NETWORK_PROVIDER, signal, ContextCompat.getMainExecutor(context)) { c.resume(it) }
    }
}

/** Media of the cached conversation, newest first. */
@Composable
private fun MediaList(vm: ThreadViewModel, onDismiss: () -> Unit, onOpen: (MessageEntity) -> Unit) {
    val p = LocalPalette.current
    var items by remember { mutableStateOf<List<MessageEntity>?>(null) }
    LaunchedEffect(Unit) { items = vm.media() }
    Dialog(onDismiss) {
        Column(Modifier.fillMaxWidth().layer(Level.Overlay, PanelShape).padding(10.dp)) {
            Text("Media", Modifier.padding(Space.xs), style = MaterialTheme.typography.titleMedium)
            val list = items
            when {
                list == null -> Box(Modifier.fillMaxWidth().height(120.dp), contentAlignment = Alignment.Center) { Progress(small = true) }
                list.isEmpty() -> Text("No media", Modifier.padding(Space.lg), color = p.textSecondary)
                else -> LazyVerticalGrid(GridCells.Adaptive(Tile), Modifier.height(380.dp), horizontalArrangement = Arrangement.spacedBy(Space.xs), verticalArrangement = Arrangement.spacedBy(Space.xs)) {
                    items(list.size, key = { list[it].postId }) { i ->
                        val m = list[i]
                        val hidden = m.expiring && m.senderUid != vm.myUid
                        Box(Modifier.aspectRatio(1f).clip(CardShape).background(p.media).clickable { onOpen(m) }) {
                            if (!hidden) AsyncImage(m.photoUrl, if (m.video) "Video" else "Photo", Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
                            if (m.video || hidden) Icon(
                                if (hidden) Icons.Rounded.Timer else Icons.Rounded.PlayArrow, if (hidden) "View once" else null,
                                Modifier.align(Alignment.Center).size(28.dp), tint = p.onMedia,
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun AlbumPicker(vm: ThreadViewModel, onDismiss: () -> Unit, onSend: (List<String>) -> Unit) {
    val items by vm.privateAlbum.collectAsStateWithLifecycle()
    val error by vm.error.collectAsStateWithLifecycle()
    val p = LocalPalette.current
    val selected = remember { mutableStateListOf<String>() }
    LaunchedEffect(error) { if (error != null && items == null) onDismiss() }
    Dialog(onDismiss) {
        Column(Modifier.fillMaxWidth().layer(Level.Overlay, PanelShape).padding(10.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("Private album", Modifier.weight(1f).padding(start = Space.xs), style = MaterialTheme.typography.titleMedium)
                TbnTextButton({ onSend(selected.toList()) }, enabled = selected.isNotEmpty()) { Text(if (selected.isEmpty()) "Send" else "Send ${selected.size}") }
            }
            val list = items
            when {
                list == null -> Box(Modifier.fillMaxWidth().height(160.dp), contentAlignment = Alignment.Center) { Progress(small = true) }
                list.isEmpty() -> Text("No private media", Modifier.padding(Space.lg), color = p.textSecondary)
                else -> LazyVerticalGrid(GridCells.Adaptive(Tile), Modifier.height(360.dp), horizontalArrangement = Arrangement.spacedBy(Space.xs), verticalArrangement = Arrangement.spacedBy(Space.xs)) {
                    items(list.size, key = { list[it].uid }) { i ->
                        val item = list[i]
                        val on = item.uid in selected
                        Box(
                            Modifier.aspectRatio(1f).clip(CardShape).border(if (on) 3.dp else 0.dp, p.accent, CardShape)
                                .clickable { if (on) selected.remove(item.uid) else selected.add(item.uid) },
                        ) {
                            AsyncImage(item.thumb, if (item.video) "Video" else "Photo", Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
                            if (on) Icon(Icons.Rounded.CheckCircle, "selected", Modifier.align(Alignment.TopEnd).padding(Space.xs).size(20.dp), tint = p.accent)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun PredefinedPicker(vm: ThreadViewModel, onDismiss: () -> Unit, onPick: (String) -> Unit) {
    val items by vm.predefined.collectAsStateWithLifecycle()
    val error by vm.error.collectAsStateWithLifecycle()
    val p = LocalPalette.current
    LaunchedEffect(error) { if (error != null && items == null) onDismiss() }
    Dialog(onDismiss) {
        Column(Modifier.fillMaxWidth().layer(Level.Overlay, PanelShape).padding(vertical = Space.sm)) {
            Text("Quick replies", Modifier.padding(horizontal = Space.row, vertical = Space.sm), style = MaterialTheme.typography.titleMedium)
            val list = items
            when {
                list == null -> Box(Modifier.fillMaxWidth().height(120.dp), contentAlignment = Alignment.Center) { Progress(small = true) }
                list.isEmpty() -> Text("None", Modifier.padding(horizontal = Space.row, vertical = Space.md), color = p.textSecondary)
                else -> LazyColumn(Modifier.height(360.dp)) { items(list, key = { it.first }) { (id, text) -> MenuItem(text, null, { onPick(id) }) } }
            }
        }
    }
}

/** Up to the site's 5 minutes; leaving the screen ends it. */
@Composable
private fun Recorder(vm: ThreadViewModel, onDismiss: () -> Unit) {
    val context = LocalContext.current
    val p = LocalPalette.current
    val file = remember { File(context.cacheDir, "voice_${System.currentTimeMillis()}.mp3") }
    var recorder by remember { mutableStateOf<Mp3Recorder?>(null) }
    var failed by remember { mutableStateOf(false) }
    var seconds by remember { mutableIntStateOf(0) }
    var finishing by remember { mutableStateOf(false) }
    val disposed = remember { AtomicBoolean(false) }
    LifecycleEventEffect(Lifecycle.Event.ON_STOP) { onDismiss() }
    LaunchedEffect(Unit) {
        val r = withContext(Dispatchers.IO) { Mp3Recorder(file) }
        if (r.started) recorder = r else failed = true
    }
    DisposableEffect(Unit) {
        onDispose {
            disposed.set(true)
            // Joining the audio thread blocks; do it off main.
            val r = recorder
            if (r != null && !finishing) Thread(r::cancel).start()
        }
    }
    LaunchedEffect(recorder) {
        while (recorder != null && !finishing && seconds < MAX_SECONDS) {
            delay(1_000)
            seconds++
        }
    }
    TbnDialog(
        title = "Voice message",
        onDismiss = onDismiss,
        confirm = "Send",
        confirmEnabled = recorder != null && !finishing && seconds >= 1,
        onConfirm = {
            val r = recorder!!
            finishing = true
            val main = Handler(Looper.getMainLooper())
            Thread {
                val ok = r.finish()
                main.post {
                    when {
                        !ok -> {
                            file.delete()
                            vm.error.value = "No microphone"
                            if (!disposed.get()) onDismiss()
                        }
                        // Dismissed while finishing: nobody sends it.
                        disposed.get() -> file.delete()
                        else -> {
                            vm.sendAudio(file)
                            onDismiss()
                        }
                    }
                }
            }.start()
        },
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Rounded.Mic, null, tint = if (recorder != null) p.error else p.textSecondary)
            Text(if (failed) "No microphone" else formatTime(seconds * 1000L), Modifier.padding(start = Space.md), style = MaterialTheme.typography.titleMedium)
        }
    }
}

@Composable
private fun AudioClip(url: String, sources: MediaSource.Factory) {
    val p = LocalPalette.current
    var started by remember { mutableStateOf(false) }
    Row(Modifier.width(220.dp).padding(vertical = Space.xxs), verticalAlignment = Alignment.CenterVertically) {
        if (!started) {
            IconAction(Icons.Rounded.PlayArrow, "Play", { started = true }, tint = p.accent)
            Text("Voice message", style = MaterialTheme.typography.bodyMedium, color = p.textSecondary)
            return@Row
        }
        val player = rememberPlayer(url, sources, video = false) { MediaItem.fromUri(url) }
        var playing by remember { mutableStateOf(true) }
        DisposableEffect(player) {
            val l = object : Player.Listener {
                override fun onIsPlayingChanged(isPlaying: Boolean) {
                    playing = isPlaying
                }
            }
            player.addListener(l)
            onDispose { player.removeListener(l) }
        }
        val (position, duration) = rememberProgress(player)
        IconAction(if (playing) Icons.Rounded.Pause else Icons.Rounded.PlayArrow, if (playing) "Pause" else "Play", {
            if (!playing && player.playbackState == Player.STATE_ENDED) player.seekTo(0)
            player.playWhenReady = !playing
        }, tint = p.accent)
        LinearProgressIndicator({ if (duration > 0) position.toFloat() / duration else 0f }, Modifier.weight(1f).height(3.dp), color = p.accent, trackColor = p.border)
        Text(formatTime(if (playing) position else duration), Modifier.padding(start = Space.md), style = MaterialTheme.typography.labelSmall, color = p.textSecondary)
    }
}
