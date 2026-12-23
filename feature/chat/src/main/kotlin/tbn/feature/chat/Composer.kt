package tbn.feature.chat

import androidx.compose.runtime.LaunchedEffect
import androidx.compose.material.icons.automirrored.rounded.Notes
import androidx.compose.material.icons.rounded.Timer
import androidx.compose.material.icons.rounded.EmojiEmotions
import androidx.compose.material.icons.rounded.LocationOn
import androidx.compose.material.icons.rounded.Mic
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.PhotoLibrary
import tbn.feature.shared.rememberLocationPermission
import tbn.feature.shared.deviceLocation
import android.location.Location
import android.Manifest
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.result.PickVisualMediaRequest
import androidx.compose.animation.*
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.*
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.foundation.lazy.grid.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.automirrored.rounded.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.unit.*
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.Lifecycle
import coil3.compose.AsyncImage
import java.io.File
import kotlinx.coroutines.delay
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.job
import kotlinx.coroutines.launch
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext
import tbn.core.Message
import tbn.design.*
import tbn.design.CloseOnLoadError

// What is sent: the message box, the pickers behind its plus, and the voice recorder.

private val Tile = Grid.media

/** What was typed and not sent, by conversation: it outlives the page, in the tab, a page or a bubble alike. Cleared at sign-out. */
val drafts = HashMap<String, String>()

@Composable
internal fun Composer(vm: ThreadViewModel, initialText: String, replyTo: Message?, onReplyDone: () -> Unit) {
    val p = LocalPalette.current
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val haptic = LocalHapticFeedback.current
    var text by rememberSaveable { mutableStateOf(initialText.ifEmpty { drafts[vm.uid].orEmpty() }) }
    LaunchedEffect(text) { if (text.isEmpty()) drafts.remove(vm.uid) else drafts[vm.uid] = text }
    val busy by vm.busy.collectAsStateWithLifecycle()
    val progress by vm.progress.collectAsStateWithLifecycle()
    var attach by remember { mutableStateOf(false) }
    var expiring by rememberSaveable { mutableStateOf(false) }
    var showAlbum by remember { mutableStateOf(false) }
    var showPredefined by remember { mutableStateOf(false) }
    var smileys by rememberSaveable { mutableStateOf(false) }
    Back(smileys) { smileys = false }
    var recording by remember { mutableStateOf(false) }
    var location by remember { mutableStateOf<Location?>(null) }
    var locating by remember { mutableStateOf(false) }
    // Always a fresh fix, as for the own position: a held one may be minutes and streets away.
    fun locate() = scope.launch {
        locating = true
        try {
            location = deviceLocation(context, 0)
        } finally {
            locating = false
        }
        if (location == null) vm.error.value = "No location yet"
    }
    val mic = rememberPermission(Manifest.permission.RECORD_AUDIO) { vm.error.value = "Microphone access needed" }
    val access = rememberLocationPermission { vm.error.value = "Location access needed" }
    val pickDevice = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { u ->
        if (u != null) scope.launch { vm.sendFromDevice(withContext(Dispatchers.IO) { context.uploadOf(u) }, expiring) }
    }
    fun pick(action: () -> Unit) = closing({ attach = false }, action)
    Column(Modifier.fillMaxWidth().bar(hairlineTop = true, hairlineBottom = false).padding(horizontal = Space.sm, vertical = 5.dp)) {
        val other = vm.conversation.collectAsStateWithLifecycle().value?.name.orEmpty()
        if (locating) Text("Locating…", Modifier.padding(start = Space.xs, bottom = Space.xs), style = MaterialTheme.typography.bodySmall, color = p.textSecondary)
        replyTo?.let { q ->
            Row(Modifier.fillMaxWidth().padding(start = Space.xs, bottom = Space.xs), verticalAlignment = Alignment.CenterVertically) {
                QuoteBlock(if (q.senderUid == vm.myUid) "You" else other, q.text.ifEmpty { q.kind() }, Modifier.weight(1f), lines = 1)
                IconAction(Icons.Rounded.Close, "Cancel reply", onReplyDone)
            }
        }
        // The site's smileys, two rows of five over the field (one row when wide); one tap sends one and closes them.
        if (smileys) Column(Modifier.fillMaxWidth().padding(bottom = Space.xs)) {
            SMILEY_IDS.chunked(if (isWide()) 10 else 5).forEach { row ->
                Row {
                    row.forEach { id ->
                        Box(
                            Modifier.weight(1f).height(52.dp).clip(RoundedCornerShape(Radius.sm)).tap(label = "Send smiley $id") {
                                haptic.performHapticFeedback(HapticFeedbackType.Confirm)
                                vm.send(smileyCode(id), replyTo)
                                smileys = false
                                onReplyDone()
                            }.padding(Space.xs),
                            contentAlignment = Alignment.Center,
                        ) { SmileyImage(id, p.text, Modifier.fillMaxHeight().aspectRatio(1f)) }
                    }
                }
            }
        }
        Row(verticalAlignment = Alignment.Bottom) {
            Box {
                val f = progress
                if (busy) Box(Modifier.size(48.dp), contentAlignment = Alignment.Center) { if (f != null) Progress({ f }) else Progress(small = true) }
                else IconAction(
                    if (expiring) Icons.Rounded.Timer else Icons.Rounded.Add, if (expiring) "Attach, view once" else "Attach", { attach = true },
                    tint = if (expiring) p.accentInk else p.textSecondary,
                )
                CompactMenu(attach, { attach = false }) {
                    MenuItem("Gallery", Icons.Rounded.PhotoLibrary, pick { pickDevice.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageAndVideo)) })
                    MenuItem("Private album", Icons.Rounded.Lock, pick {
                        vm.loadAlbum()
                        showAlbum = true
                    })
                    MenuItem("Voice message", Icons.Rounded.Mic, pick { mic { recording = true } })
                    MenuItem("Location", Icons.Rounded.LocationOn, pick {
                        access { locate() }
                    })
                    MenuItem("Quick replies", Icons.AutoMirrored.Rounded.Notes, pick {
                        vm.loadPredefined()
                        showPredefined = true
                    })
                    MenuItem("Smileys", Icons.Rounded.EmojiEmotions, pick { smileys = !smileys }, selected = smileys)
                    MenuItem("View once", Icons.Rounded.Timer, { expiring = !expiring }, selected = expiring)
                }
            }
            CompactField(text, {
                text = it
                vm.onInput()
            }, "Message", Modifier.weight(1f).padding(vertical = Space.xs), singleLine = false, maxLines = 6)
            // Always there: a quiet disc with nothing to send, lit in the accent and grown to full size with text.
            val ready = text.isNotBlank()
            val fill by animateColorAsState(if (ready) p.accent else p.surface3, motion(), label = "send")
            val rim by animateColorAsState(if (ready) p.accent else p.border, motion(), label = "send rim")
            val ink by animateColorAsState(if (ready) p.onAccent else p.textSecondary, motion(), label = "send ink")
            val grown = animateFloatAsState(if (ready) 1f else 0.88f, pop(), label = "send size")
            Box(
                Modifier.size(48.dp).clip(CircleShape).tap(enabled = ready) {
                    haptic.performHapticFeedback(HapticFeedbackType.Confirm)
                    vm.send(text.trim(), replyTo)
                    text = ""
                    onReplyDone()
                },
                contentAlignment = Alignment.Center,
            ) {
                Box(
                    Modifier.graphicsLayer { scaleX = grown.value; scaleY = grown.value }.size(36.dp).clip(CircleShape).background(fill).border(Hairline, rim, CircleShape),
                    contentAlignment = Alignment.Center,
                ) { Icon(Icons.AutoMirrored.Rounded.Send, "Send", Modifier.size(IconSize.sm), tint = ink) }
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
            attempt({ vm.error.value = it }) { text += vm.usePredefined(id) }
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

@Composable
internal fun <T> TileGrid(items: List<T>, key: (T) -> String, tile: @Composable BoxScope.(T) -> Unit) =
    LazyVerticalGrid(GridCells.Adaptive(Tile), Modifier.height(360.dp), horizontalArrangement = Arrangement.spacedBy(Space.xs), verticalArrangement = Arrangement.spacedBy(Space.xs)) {
        items(items.size, key = { key(items[it]) }) { Box(Modifier.aspectRatio(1f).clip(CardShape)) { tile(items[it]) } }
    }

@Composable
private fun AlbumPicker(vm: ThreadViewModel, onDismiss: () -> Unit, onSend: (List<String>) -> Unit) {
    val items by vm.privateAlbum.collectAsStateWithLifecycle()
    val error by vm.error.collectAsStateWithLifecycle()
    val p = LocalPalette.current
    val selected = remember { mutableStateListOf<String>() }
    CloseOnLoadError(error, items != null, onDismiss)
    PickerDialog(
        "Private album", items, "No private media", onDismiss,
        confirm = if (selected.isEmpty()) "Send" else "Send ${selected.size}", confirmEnabled = selected.isNotEmpty(), onConfirm = { onSend(selected.toList()) },
    ) { list ->
        TileGrid(list, { it.uid }) { item ->
            val on = item.uid in selected
            AsyncImage(
                peopleImage(item.thumb), if (item.video) "Video" else "Photo",
                Modifier.matchParentSize().border(if (on) 3.dp else 0.dp, p.accentInk, CardShape).clickable { if (on) selected.remove(item.uid) else selected.add(item.uid) },
                contentScale = ContentScale.Crop,
            )
            if (on) Icon(Icons.Rounded.CheckCircle, "Selected", Modifier.align(Alignment.TopEnd).padding(Space.xs).size(IconSize.md), tint = p.accentInk)
        }
    }
}

@Composable
private fun PredefinedPicker(vm: ThreadViewModel, onDismiss: () -> Unit, onPick: (String) -> Unit) {
    val items by vm.predefined.collectAsStateWithLifecycle()
    val error by vm.error.collectAsStateWithLifecycle()
    CloseOnLoadError(error, items != null, onDismiss)
    PickerDialog("Quick replies", items, "No quick replies", onDismiss) { list ->
        ChoiceList(list, null, onPick, lines = 3)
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
    LifecycleEventEffect(Lifecycle.Event.ON_STOP) { onDismiss() }
    LaunchedEffect(Unit) {
        // Made whole even if the dialog closes meanwhile, then let go at once: the microphone is never left recording.
        val job = coroutineContext.job
        val r = withContext(NonCancellable + Dispatchers.IO) { Mp3Recorder(file).also { if (job.isCancelled) it.cancel() } }
        if (r.started) recorder = r else failed = true
    }
    DisposableEffect(Unit) {
        onDispose { recorder?.let { if (!finishing) vm.cancelRecording(it) } }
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
        modal = true,
        confirm = "Send",
        confirmEnabled = recorder != null && !finishing && seconds >= 1,
        onConfirm = {
            finishing = true
            vm.finishRecording(recorder!!, file)
            onDismiss()
        },
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Rounded.Mic, null, tint = if (recorder != null) p.error else p.textSecondary)
            Text(if (failed) "No microphone" else formatTime(seconds * 1000L), Modifier.padding(start = Space.md), style = MaterialTheme.typography.titleMedium)
        }
    }
}
