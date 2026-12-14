package tbn.feature.account

import tbn.core.friendly
import tbn.design.LocalBottomInset
import androidx.activity.compose.BackHandler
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
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import coil3.compose.AsyncImage
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import tbn.core.AlbumData
import tbn.core.AlbumItem
import tbn.core.Albums
import androidx.compose.material.icons.rounded.AccountCircle
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.LockOpen
import tbn.design.CompactMenu
import tbn.design.HideNav
import tbn.design.MenuItem
import tbn.design.TopBar
import tbn.design.Level
import tbn.design.LocalPalette
import tbn.design.layer

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun AlbumsScreen(albums: Albums, onBack: () -> Unit) {
    BackHandler(onBack = onBack)
    HideNav()
    val p = LocalPalette.current
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var data by remember { mutableStateOf<AlbumData?>(null) }
    var status by remember { mutableStateOf<String?>(null) }
    var menu by remember { mutableStateOf<AlbumItem?>(null) }
    var uploadPrivate by remember { mutableStateOf(false) }
    fun run(block: suspend () -> Unit) = scope.launch {
        try {
            block()
            data = albums.albums()
            status = null
        } catch (e: Exception) {
            status = e.friendly()
        }
    }
    LaunchedEffect(Unit) { run {} }
    val pick = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        if (uri != null) run {
            status = "Uploading…"
            val (bytes, mime) = withContext(Dispatchers.IO) {
                context.contentResolver.openInputStream(uri)!!.use { it.readBytes() } to context.contentResolver.getType(uri)!!
            }
            albums.upload(bytes, "upload." + mime.substringAfter('/'), mime, uploadPrivate)
        }
    }
    Box(Modifier.fillMaxSize().background(p.background)) {
        Column(Modifier.fillMaxSize()) {
            TopBar("Photos and videos", onBack)
            status?.let { Text(it, Modifier.padding(12.dp), color = p.textSecondary) }
            val d = data
            if (d == null) Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
            else LazyVerticalGrid(
                GridCells.Adaptive(104.dp),
                contentPadding = PaddingValues(start = 8.dp, end = 8.dp, top = 8.dp, bottom = 8.dp + LocalBottomInset.current),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                listOf(false to "Public", true to "Private").forEach { (private, label) ->
                    item(span = { GridItemSpan(maxLineSpan) }) { Text(label, style = MaterialTheme.typography.titleSmall, modifier = Modifier.padding(4.dp)) }
                    items(d.items.filter { it.private == private }, key = { it.uid }) { item ->
                        Box(Modifier.layer(Level.Card).aspectRatio(1f).combinedClickable(onClick = { menu = item }, onLongClick = { menu = item })) {
                            AsyncImage(item.thumb, if (item.video) "Video" else "Photo", Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
                            if (item.video) Icon(Icons.Filled.PlayArrow, null, Modifier.align(Alignment.Center).background(p.scrim, MaterialTheme.shapes.small), tint = p.onMedia)
                            if (item.uid == d.avatarUid) Text(
                                "Profile", Modifier.align(Alignment.BottomStart).padding(4.dp).background(p.accent, MaterialTheme.shapes.small).padding(horizontal = 4.dp),
                                color = p.onAccent, style = MaterialTheme.typography.labelSmall,
                            )
                            CompactMenu(menu == item, { menu = null }) {
                                if (!item.private && !item.video) MenuItem("Use as profile photo", Icons.Rounded.AccountCircle, { menu = null; run { albums.setAvatar(item) } })
                                MenuItem(if (item.private) "Make public" else "Make private", if (item.private) Icons.Rounded.LockOpen else Icons.Rounded.Lock, { menu = null; run { albums.move(item) } })
                                MenuItem("Delete", Icons.Rounded.Delete, { menu = null; run { albums.remove(item) } }, destructive = true)
                            }
                        }
                    }
                    item(span = { GridItemSpan(maxLineSpan) }) {
                        Text(
                            "Add to ${label.lowercase()}",
                            Modifier.fillMaxWidth().padding(vertical = 4.dp).layer(Level.Card, MaterialTheme.shapes.small)
                                .combinedClickable(onClick = { uploadPrivate = private; pick.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageAndVideo)) })
                                .padding(12.dp),
                            color = p.accent, style = MaterialTheme.typography.labelLarge,
                        )
                    }
                }
            }
        }
    }
}
