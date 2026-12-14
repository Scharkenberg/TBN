package tbn.feature.account

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import coil3.compose.AsyncImage
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import tbn.core.AlbumData
import tbn.core.AlbumItem
import tbn.core.Albums
import tbn.core.friendly
import tbn.design.CardShape
import tbn.design.CompactMenu
import tbn.design.ErrorState
import tbn.design.HideNav
import tbn.design.LocalBottomInset
import tbn.design.LocalPalette
import tbn.design.MediaPage
import tbn.design.MediaViewer
import tbn.design.MenuItem
import tbn.design.Notice
import tbn.design.Progress
import tbn.design.Radius
import tbn.design.Space
import tbn.design.TbnDialog
import tbn.design.TopBar
import tbn.design.uploadOf

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun AlbumsScreen(albums: Albums, onBack: () -> Unit) {
    HideNav()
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
    var attempt by remember { mutableIntStateOf(0) }
    // The site rotates in place under the same thumbnail URL; a fragment gives the image cache a new key.
    var rotated by remember { mutableStateOf(emptyMap<String, Long>()) }
    fun run(block: suspend () -> Unit) {
        if (busy) return
        busy = true
        error = null
        scope.launch {
            try {
                block()
                data = albums.albums()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                error = e.friendly()
            } finally {
                busy = false
                progress = null
            }
        }
    }
    LaunchedEffect(attempt) {
        try {
            data = albums.albums()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            error = e.friendly()
        }
    }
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
                attempt++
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
                                    .combinedClickable(onClick = { if (item.video) menu = item else viewing = item }, onLongClick = { menu = item }),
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
        val photos = data?.items.orEmpty().filter { !it.video && it.private == item.private }
        MediaViewer(photos.map { MediaPage(thumb(it), false) }, photos.indexOf(item).coerceAtLeast(0), { DefaultMediaSourceFactory(context) }, { viewing = null })
    }
}
