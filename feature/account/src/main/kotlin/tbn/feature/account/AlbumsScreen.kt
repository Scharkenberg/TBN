package tbn.feature.account

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.grid.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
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
import androidx.compose.ui.unit.dp
import androidx.media3.exoplayer.source.MediaSource
import coil3.compose.AsyncImage
import kotlinx.coroutines.CancellationException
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
    val scope = rememberCoroutineScope()
    var data by remember { mutableStateOf<AlbumData?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    var progress by remember { mutableStateOf<Float?>(null) }
    var busy by remember { mutableStateOf(false) }
    var menu by remember { mutableStateOf<AlbumItem?>(null) }
    var deleting by remember { mutableStateOf<AlbumItem?>(null) }
    var viewing by remember { mutableStateOf<AlbumItem?>(null) }
    var uploadPrivate by rememberSaveable { mutableStateOf(false) }
    var tries by remember { mutableIntStateOf(0) }
    var large by remember { mutableStateOf<Map<String, String>?>(null) }
    // The site rotates in place under the same thumbnail URL; a fragment gives the image cache a new key.
    var rotated by remember { mutableStateOf(emptyMap<String, Long>()) }
    fun run(block: suspend () -> Unit) {
        if (busy) return
        busy = true
        error = null
        scope.launch {
            try {
                attempt({ error = it }) {
                    block()
                    data = albums.albums()
                    large = null
                }
            } finally {
                busy = false
                progress = null
            }
        }
    }
    LaunchedEffect(tries) { attempt({ error = it }) { data = albums.albums() } }
    val pick = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        if (uri != null) run {
            progress = 0f
            val file = withContext(Dispatchers.IO) { context.uploadOf(uri) }
            albums.upload(file, uploadPrivate) { f -> scope.launch { progress = f } }
        }
    }
    fun thumb(item: AlbumItem) = item.thumb + (rotated[item.uid]?.let { "#r$it" } ?: "")
    Column(Modifier.fillMaxSize().background(p.background)) {
        TopBar("Media", onBack, loading = busy && progress == null)
        progress?.let { f -> Progress({ f }, Modifier.padding(horizontal = Space.lg)) }
        val d = data
        val e = error
        when {
            d == null && e != null -> ErrorState(e, {
                error = null
                tries++
            })
            d == null -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { Progress() }
            else -> {
                Notice(e, error = true)
                LazyVerticalGrid(
                    GridCells.Adaptive(104.dp),
                    contentPadding = PaddingValues(start = Space.sm, end = Space.sm, top = Space.sm, bottom = Space.sm + LocalBottomInset.current),
                    horizontalArrangement = Arrangement.spacedBy(Space.sm),
                    verticalArrangement = Arrangement.spacedBy(Space.sm),
                ) {
                    listOf(false to "Public", true to "Private").forEach { (private, label) ->
                        item(span = { GridItemSpan(maxLineSpan) }) { Text(label, Modifier.padding(Space.xs), style = MaterialTheme.typography.titleSmall) }
                        item(key = "add$private") {
                            Box(
                                Modifier.aspectRatio(1f).background(p.surface3, CardShape).combinedClickable(enabled = !busy, onClickLabel = "Add to ${label.lowercase()}", onClick = {
                                    uploadPrivate = private
                                    pick.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageAndVideo))
                                }),
                                contentAlignment = Alignment.Center,
                            ) { Icon(Icons.Rounded.Add, "Add to ${label.lowercase()}", tint = p.accent) }
                        }
                        items(d.items.filter { it.private == private }, key = { it.uid }) { item ->
                            Box(
                                Modifier.aspectRatio(1f).background(p.media, CardShape)
                                    .combinedClickable(onClick = { viewing = item }, onLongClick = { menu = item }),
                            ) {
                                AsyncImage(thumb(item), if (item.video) "Video" else "Photo", Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
                                if (item.video) Icon(Icons.Rounded.PlayArrow, null, Modifier.align(Alignment.Center).background(p.scrim, CircleShape), tint = p.onMedia)
                                if (item.uid == d.avatarUid) Text(
                                    "Profile", Modifier.align(Alignment.BottomStart).padding(Space.xs).background(p.accent, RoundedCornerShape(Radius.xs)).padding(horizontal = Space.xs),
                                    color = p.onAccent, style = MaterialTheme.typography.labelSmall,
                                )
                                CompactMenu(menu == item, { menu = null }) {
                                    fun pickItem(action: () -> Unit): () -> Unit = {
                                        menu = null
                                        action()
                                    }
                                    if (!item.private && !item.video) MenuItem("Use as profile photo", null, pickItem { run { albums.setAvatar(item) } })
                                    MenuItem(if (item.private) "Make public" else "Make private", null, pickItem { run { albums.move(item) } })
                                    if (!item.video) MenuItem("Rotate", null, pickItem {
                                        run {
                                            albums.rotate(item)
                                            rotated = rotated + (item.uid to System.currentTimeMillis())
                                        }
                                    })
                                    MenuItem("Delete", null, pickItem { deleting = item }, destructive = true)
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
    viewing?.let { item ->
        // Full-size URLs of the own album (public and private) before the viewer opens; the thumbnail only if that fails.
        var failed by remember { mutableStateOf(false) }
        LaunchedEffect(item) { if (large == null) attempt({ failed = true }) { large = albums.largePhotos() } }
        val l = large
        if (l == null && !failed) return@let LoadingDialog { viewing = null }
        val section = data?.items.orEmpty().filter { it.private == item.private }
        MediaViewer(
            section.map { MediaPage(l?.get(it.uid) ?: thumb(it), it.video) }, section.indexOf(item).coerceAtLeast(0), mediaSources, { viewing = null },
            resolveVideo = { albums.videoUrl(section[it]) },
            saveUrl = { i ->
                val it = section[i]
                if (it.video) albums.videoUrl(it) else (large ?: albums.largePhotos().also { m -> large = m })[it.uid] ?: throw SiteError("Not available")
            },
        )
    }
}
