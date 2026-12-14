package tbn.feature.videos

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.media3.common.MediaItem
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.MediaSource
import androidx.media3.ui.compose.PlayerSurface
import androidx.media3.ui.compose.modifiers.resizeWithContentScale
import androidx.media3.ui.compose.state.rememberPresentationState
import coil3.compose.AsyncImage
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import tbn.core.Video
import tbn.core.Videos
import tbn.design.LocalPalette

class VideosViewModel(private val videos: Videos) : ViewModel() {
    val items = MutableStateFlow<List<Video>>(emptyList())
    val error = MutableStateFlow<String?>(null)
    val source = MutableStateFlow<Pair<String, String>?>(null)
    private var uids = emptyList<String>()
    private var loading = false

    init {
        guarded { uids = videos.search(); more() }
    }

    private fun guarded(block: suspend () -> Unit) = viewModelScope.launch {
        try {
            block()
        } catch (e: Exception) {
            error.value = e.toString()
        }
    }

    fun more() {
        val start = items.value.size
        if (loading || start >= uids.size) return
        loading = true
        guarded {
            items.value += videos.cards(uids.subList(start, minOf(start + 30, uids.size)))
            loading = false
        }
    }

    fun play(v: Video?) {
        source.value = null
        if (v != null) guarded { source.value = v.uuid to videos.source(v.uuid) }
    }
}

@Composable
fun VideosScreen(videos: Videos, mediaSourceFactory: MediaSource.Factory) {
    val vm = viewModel { VideosViewModel(videos) }
    val items by vm.items.collectAsStateWithLifecycle()
    val error by vm.error.collectAsStateWithLifecycle()
    val source by vm.source.collectAsStateWithLifecycle()
    var playing by rememberSaveable { mutableStateOf(false) }
    val p = LocalPalette.current
    val grid = rememberLazyGridState()
    LaunchedEffect(grid) {
        snapshotFlow { grid.layoutInfo.visibleItemsInfo.lastOrNull()?.index to grid.layoutInfo.totalItemsCount }
            .collect { (last, total) -> if (last != null && last >= total - 9) vm.more() }
    }
    Box(Modifier.fillMaxSize()) {
        when {
            items.isEmpty() && error != null -> Text(error!!, Modifier.align(Alignment.Center).padding(24.dp))
            items.isEmpty() -> CircularProgressIndicator(Modifier.align(Alignment.Center))
            else -> LazyVerticalGrid(
                GridCells.Adaptive(110.dp),
                state = grid,
                contentPadding = PaddingValues(8.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                items(items, key = { it.uid }) { v ->
                    Column(
                        Modifier
                            .clickable { playing = true; vm.play(v) }
                            .clearAndSetSemantics { contentDescription = "Video ${v.duration} by ${v.userName} ${v.userAge}. ${v.title}" },
                    ) {
                        Box {
                            AsyncImage(v.thumb, null, Modifier.fillMaxWidth().aspectRatio(0.7f).background(p.media, MaterialTheme.shapes.medium), contentScale = ContentScale.Crop)
                            Text(
                                v.duration,
                                Modifier.align(Alignment.BottomEnd).padding(4.dp).background(p.scrim, MaterialTheme.shapes.small).padding(horizontal = 4.dp),
                                color = p.onMedia, style = MaterialTheme.typography.labelSmall,
                            )
                        }
                        Text("${v.userName} ${v.userAge}", style = MaterialTheme.typography.labelMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                }
            }
        }
        if (playing) {
            BackHandler { playing = false; vm.play(null) }
            Box(Modifier.fillMaxSize().background(p.media), contentAlignment = Alignment.Center) {
                source?.let { (uuid, url) -> Player(uuid, url, mediaSourceFactory) } ?: CircularProgressIndicator()
            }
        }
    }
}

@Composable
private fun Player(uuid: String, url: String, mediaSourceFactory: MediaSource.Factory) {
    val context = LocalContext.current
    val player = remember(uuid) {
        ExoPlayer.Builder(context).setMediaSourceFactory(mediaSourceFactory).build().apply {
            setMediaItem(MediaItem.Builder().setUri(url).setCustomCacheKey(uuid).build())
            playWhenReady = true
            prepare()
        }
    }
    DisposableEffect(player) { onDispose { player.release() } }
    val presentation = rememberPresentationState(player)
    PlayerSurface(
        player,
        Modifier
            .resizeWithContentScale(ContentScale.Fit, presentation.videoSizeDp)
            .clickable { player.playWhenReady = !player.playWhenReady },
    )
}
