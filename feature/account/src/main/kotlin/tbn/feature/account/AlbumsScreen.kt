package tbn.feature.account

import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.LockOpen
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.Person
import androidx.compose.material.icons.automirrored.rounded.RotateRight
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import tbn.design.PlayMark
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.grid.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.media3.exoplayer.source.MediaSource
import coil3.compose.AsyncImage
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import tbn.core.AlbumData
import tbn.core.AlbumItem
import tbn.core.Albums
import tbn.core.SiteError
import tbn.design.*

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun AlbumsScreen(albums: Albums, mediaSources: (Boolean) -> MediaSource.Factory, onBack: () -> Unit) {
    val p = LocalPalette.current
    val context = LocalContext.current
    val haptic = LocalHapticFeedback.current
    var data by remember { mutableStateOf<AlbumData?>(null) }
    val task = rememberTask(single = true)
    var error by task::error
    var progress by remember { mutableStateOf<Float?>(null) }
    val busy by task::busy
    var menu by remember { mutableStateOf<AlbumItem?>(null) }
    var deleting by remember { mutableStateOf<AlbumItem?>(null) }
    // By uid, saved: the viewer survives rotation and finds its item again in the reloaded album.
    var viewingUid by rememberSaveable { mutableStateOf<String?>(null) }
    var uploadPrivate by rememberSaveable { mutableStateOf(false) }
    var tries by remember { mutableIntStateOf(0) }
    var large by remember { mutableStateOf<Map<String, String>?>(null) }
    // The site rotates in place under the same thumbnail URL; a fragment gives the image cache a new key.
    var rotated by remember { mutableStateOf(emptyMap<String, Long>()) }
    fun run(block: suspend () -> Unit) = task.run {
        try {
            block()
            data = albums.albums()
            large = null
        } finally {
            progress = null
        }
    }

    LaunchedEffect(tries) { attempt({ error = it }) { data = albums.albums() } }
    val pick = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        if (uri != null) run {
            progress = 0f
            val file = withContext(Dispatchers.IO) { context.uploadOf(uri) }
            albums.upload(file, uploadPrivate) { progress = it }
        }
    }
    fun thumb(item: AlbumItem) = item.thumb + (rotated[item.uid]?.let { "#r$it" } ?: "")
    Column(Modifier.fillMaxSize().background(p.background)) {
        TopBar("Media", onBack, loading = busy && progress == null) { progress?.let { f -> Progress({ f }, Modifier.padding(end = Space.lg)) } }
        val d = data
        val e = error
        when {
            d == null && e != null -> ErrorState(e, {
                error = null
                tries++
            })
            d == null -> LoadingState()
            else -> {
                Notice(e, error = true)
                LazyVerticalGrid(
                    GridCells.Adaptive(Grid.album),
                    contentPadding = PaddingValues(start = Space.sm, end = Space.sm, top = Space.sm, bottom = Space.sm + LocalBottomInset.current),
                    horizontalArrangement = Arrangement.spacedBy(Space.sm),
                    verticalArrangement = Arrangement.spacedBy(Space.sm),
                ) {
                    listOf(false to "Public", true to "Private").forEach { (private, label) ->
                        item(span = { GridItemSpan(maxLineSpan) }) { Text(label, Modifier.padding(Space.xs), style = MaterialTheme.typography.titleMedium) }
                        item(key = "add$private") {
                            // Dimmed while an upload or change runs: a tap then does nothing.
                            Box(
                                Modifier.aspectRatio(1f).background(p.surface3, CardShape).combinedClickable(enabled = !busy, onClickLabel = "Add to ${label.lowercase()}", onClick = {
                                    uploadPrivate = private
                                    pick.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageAndVideo))
                                }),
                                contentAlignment = Alignment.Center,
                            ) { Icon(Icons.Rounded.Add, "Add to ${label.lowercase()}", tint = if (busy) p.textSecondary.copy(alpha = 0.4f) else p.accentInk) }
                        }
                        items(d.items.filter { it.private == private }, key = { it.uid }) { item ->
                            Box(
                                Modifier.aspectRatio(1f).background(p.media, CardShape)
                                    .combinedClickable(onLongClickLabel = "More", onLongClick = {
                                        haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                        menu = item
                                    }) { viewingUid = item.uid },
                            ) {
                                AsyncImage(peopleImage(thumb(item)), if (item.video) "Video" else "Photo", Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
                                if (item.video) PlayMark(Modifier.align(Alignment.Center))
                                if (item.uid == d.avatarUid) Text(
                                    "Profile", Modifier.align(Alignment.BottomStart).padding(Space.xs).tag(p.accent),
                                    color = p.onAccent, style = MaterialTheme.typography.labelSmall,
                                )
                                CompactMenu(menu == item, { menu = null }) {
                                    fun pickItem(action: () -> Unit) = closing({ menu = null }, action)
                                    if (!item.private && !item.video) MenuItem("Use as profile photo", Icons.Rounded.Person, pickItem { run { albums.setAvatar(item) } })
                                    MenuItem(if (item.private) "Make public" else "Make private", if (item.private) Icons.Rounded.LockOpen else Icons.Rounded.Lock, pickItem { run { albums.move(item) } })
                                    if (!item.video) MenuItem("Rotate", Icons.AutoMirrored.Rounded.RotateRight, pickItem {
                                        run {
                                            albums.rotate(item)
                                            rotated = rotated + (item.uid to System.currentTimeMillis())
                                        }
                                    })
                                    MenuItem("Delete", Icons.Rounded.Delete, pickItem { deleting = item }, destructive = true)
                                }
                            }
                        }
                    }
                }
            }
        }
    }
    deleting?.let { item ->
        TbnDialog(if (item.video) "Delete video?" else "Delete photo?", { deleting = null }, confirm = "Delete", destructive = true, onConfirm = {
            deleting = null
            run { albums.remove(item) }
        })
    }
    data?.items?.firstOrNull { it.uid == viewingUid }?.let { item ->
        // Full size: private photos have it only there.
        LaunchedEffect(Unit) { if (large == null) attempt({}) { large = albums.largePhotos() } }
        val section = data?.items.orEmpty().filter { it.private == item.private }
        MediaViewer(
            section.map { galleryPage(thumb(it), it.video, large?.get(it.uid)) }, section.indexOf(item).coerceAtLeast(0), mediaSources, { viewingUid = null },
            resolveVideo = { albums.videoUrl(section[it]) },
            saveUrl = { i ->
                val it = section[i]
                if (it.video) albums.videoUrl(it) else (large ?: albums.largePhotos().also { large = it })[it.uid] ?: throw SiteError("Not available")
            },
        )
    }
}
