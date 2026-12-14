package tbn.feature.videos

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Star
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.text.input.ImeAction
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
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import tbn.core.Comment
import tbn.core.Video
import tbn.core.VideoDetails
import tbn.core.VideoFilter
import tbn.core.Videos
import tbn.design.Avatar
import tbn.design.Level
import tbn.design.LocalPalette
import tbn.design.layer

class VideosViewModel(private val videos: Videos) : ViewModel() {
    val items = MutableStateFlow<List<Video>>(emptyList())
    val error = MutableStateFlow<String?>(null)
    val filter = MutableStateFlow(VideoFilter())
    val playing = MutableStateFlow<Video?>(null)
    val source = MutableStateFlow<String?>(null)
    val details = MutableStateFlow<VideoDetails?>(null)
    private var uids = emptyList<String>()
    private var loading = false
    private var searchJob: Job? = null

    init {
        search(VideoFilter())
    }

    private fun guarded(block: suspend () -> Unit) = viewModelScope.launch {
        try {
            block()
        } catch (e: Exception) {
            error.value = e.toString()
        }
    }

    fun search(f: VideoFilter) {
        filter.value = f
        items.value = emptyList()
        uids = emptyList()
        loading = false
        searchJob?.cancel()
        searchJob = guarded {
            uids = videos.search(f)
            error.value = null
            more()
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
        playing.value = v
        source.value = null
        details.value = null
        if (v != null) {
            guarded { source.value = videos.source(v.uuid) }
            guarded { details.value = videos.details(v.uid) }
        }
    }

    fun rate(note: Int, comment: String) = guarded {
        val v = playing.value!!
        videos.rate(v, note, comment)
        details.value = videos.details(v.uid)
    }
}

@Composable
fun VideosScreen(videos: Videos, mediaSourceFactory: MediaSource.Factory, onOpenProfile: (String) -> Unit) {
    val vm = viewModel { VideosViewModel(videos) }
    val items by vm.items.collectAsStateWithLifecycle()
    val error by vm.error.collectAsStateWithLifecycle()
    val filter by vm.filter.collectAsStateWithLifecycle()
    val playing by vm.playing.collectAsStateWithLifecycle()
    val p = LocalPalette.current
    val grid = rememberLazyGridState()
    LaunchedEffect(grid) {
        snapshotFlow { grid.layoutInfo.visibleItemsInfo.lastOrNull()?.index to grid.layoutInfo.totalItemsCount }
            .collect { (last, total) -> if (last != null && total > 0 && last >= total - 9) vm.more() }
    }
    Column(Modifier.fillMaxSize()) {
        FilterBar(filter, vm::search)
        Box(Modifier.weight(1f).fillMaxWidth()) {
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
                                .layer(Level.Card)
                                .clickable { vm.play(v) }
                                .clearAndSetSemantics { contentDescription = "Video ${v.duration} by ${v.userName} ${v.userAge}. ${v.title}" },
                        ) {
                            Box {
                                AsyncImage(v.thumb, null, Modifier.fillMaxWidth().aspectRatio(0.7f).background(p.media), contentScale = ContentScale.Crop)
                                Text(
                                    v.duration,
                                    Modifier.align(Alignment.BottomEnd).padding(4.dp).background(p.scrim, MaterialTheme.shapes.small).padding(horizontal = 4.dp),
                                    color = p.onMedia, style = MaterialTheme.typography.labelSmall,
                                )
                            }
                            Text(
                                "${v.userName} ${v.userAge}", Modifier.padding(horizontal = 6.dp, vertical = 4.dp),
                                style = MaterialTheme.typography.labelMedium, maxLines = 1, overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                }
            }
        }
    }
    playing?.let { v ->
        BackHandler { vm.play(null) }
        PlayerScreen(vm, v, mediaSourceFactory, onOpenProfile)
    }
}

private val orders = listOf("dates" to "Newest", "notes" to "Best rated", "distance" to "Nearest")
private val visits = listOf("all" to "All", "not_visited" to "Not seen", "visited" to "Seen", "my_videos" to "Mine")

@Composable
private fun FilterBar(filter: VideoFilter, onSearch: (VideoFilter) -> Unit) {
    var keyword by remember(filter) { mutableStateOf(filter.keyword) }
    Column(Modifier.fillMaxWidth().layer(Level.Raised, RectangleShape, border = false).padding(horizontal = 8.dp, vertical = 6.dp)) {
        OutlinedTextField(
            keyword, { keyword = it }, Modifier.fillMaxWidth().heightIn(min = 48.dp),
            placeholder = { Text("Search videos") }, singleLine = true, shape = MaterialTheme.shapes.large,
            leadingIcon = { Icon(Icons.Filled.Search, null) },
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
            keyboardActions = KeyboardActions(onSearch = { onSearch(filter.copy(keyword = keyword.trim())) }),
            textStyle = MaterialTheme.typography.bodyMedium,
        )
        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            orders.forEach { (k, label) -> FilterChip(filter.order == k, { onSearch(filter.copy(order = k)) }, { Text(label) }) }
            visits.forEach { (k, label) -> FilterChip(filter.visited == k, { onSearch(filter.copy(visited = k)) }, { Text(label) }) }
        }
    }
}

@Composable
private fun PlayerScreen(vm: VideosViewModel, v: Video, mediaSourceFactory: MediaSource.Factory, onOpenProfile: (String) -> Unit) {
    val source by vm.source.collectAsStateWithLifecycle()
    val details by vm.details.collectAsStateWithLifecycle()
    val p = LocalPalette.current
    Column(Modifier.fillMaxSize().background(p.background)) {
        Row(Modifier.fillMaxWidth().layer(Level.Raised, RectangleShape, border = false).height(56.dp), verticalAlignment = Alignment.CenterVertically) {
            IconButton({ vm.play(null) }) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back") }
            Text(
                "${v.userName} ${v.userAge}", Modifier.clickable { onOpenProfile(v.userUid) },
                style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis,
            )
        }
        Box(Modifier.fillMaxWidth().weight(1f).background(p.media), contentAlignment = Alignment.Center) {
            source?.let { Player(v.uuid, it, mediaSourceFactory) } ?: CircularProgressIndicator()
        }
        LazyColumn(Modifier.fillMaxWidth().weight(1f), contentPadding = PaddingValues(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            item {
                if (v.title.isNotEmpty()) Text(v.title, style = MaterialTheme.typography.titleMedium)
                details?.let { Text(it.summary, style = MaterialTheme.typography.bodySmall, color = p.textSecondary) }
            }
            item { RateForm(vm::rate) }
            details?.let { d ->
                item { Text(d.commentsTitle, style = MaterialTheme.typography.titleSmall) }
                items(d.comments, key = { it.id }) { VideoComment(it) }
            }
        }
    }
}

@Composable
private fun RateForm(onRate: (Int, String) -> Unit) {
    val p = LocalPalette.current
    var note by remember { mutableIntStateOf(0) }
    var text by remember { mutableStateOf("") }
    Column(Modifier.fillMaxWidth().layer(Level.Card).padding(10.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("Your rating", style = MaterialTheme.typography.labelLarge, modifier = Modifier.weight(1f))
            (1..5).forEach { i ->
                IconButton({ note = i }, Modifier.size(40.dp)) {
                    Icon(Icons.Filled.Star, "$i of 5", tint = if (i <= note) p.recent else p.border)
                }
            }
        }
        OutlinedTextField(
            text, { text = it.take(150) }, Modifier.fillMaxWidth(),
            placeholder = { Text("Comment (optional)") }, shape = MaterialTheme.shapes.large, maxLines = 3,
            textStyle = MaterialTheme.typography.bodyMedium,
        )
        Button({ onRate(note, text.trim()); note = 0; text = "" }, enabled = note > 0, modifier = Modifier.align(Alignment.End)) { Text("Send rating") }
    }
}

@Composable
private fun VideoComment(c: Comment) {
    val p = LocalPalette.current
    Row(Modifier.fillMaxWidth().layer(Level.Card).padding(10.dp)) {
        Avatar(c.avatar, null, 36.dp)
        Column(Modifier.padding(start = 10.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("${c.name} ${c.age}", style = MaterialTheme.typography.titleSmall, modifier = Modifier.weight(1f))
                Text("★".repeat(c.rating), color = p.recent, modifier = Modifier.clearAndSetSemantics { contentDescription = "${c.rating} of 5 stars" })
            }
            if (c.text.isNotEmpty()) Text(c.text, style = MaterialTheme.typography.bodyMedium)
            Text(c.ago, style = MaterialTheme.typography.labelSmall, color = p.textSecondary)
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
