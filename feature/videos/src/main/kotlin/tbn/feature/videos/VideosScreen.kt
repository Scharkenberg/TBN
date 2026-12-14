package tbn.feature.videos

import androidx.compose.material.icons.rounded.Flag
import tbn.design.EmptyState
import androidx.compose.material.icons.rounded.VideoLibrary
import tbn.design.Space
import tbn.design.Radius
import tbn.design.Progress
import androidx.compose.ui.draw.clip
import tbn.design.Pushed
import kotlinx.coroutines.Dispatchers
import tbn.design.VideoView
import android.app.Activity
import android.content.pm.ActivityInfo
import androidx.compose.runtime.saveable.rememberSaveable
import tbn.design.rememberPlayer
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.Player
import androidx.compose.ui.platform.LocalView
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.Lifecycle
import androidx.compose.foundation.lazy.grid.GridItemSpan
import tbn.core.friendly
import tbn.design.ErrorState
import androidx.compose.foundation.layout.imePadding
import android.content.res.Configuration
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.Send
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Star
import androidx.compose.material.icons.rounded.StarOutline
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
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
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalConfiguration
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
import tbn.design.CompactField
import tbn.design.HideNav
import tbn.design.IconAction
import tbn.design.Level
import tbn.design.LocalBottomInset
import tbn.design.LocalPalette
import tbn.design.NameAge
import tbn.design.Pill
import tbn.design.TopBar
import tbn.design.glass
import tbn.design.layer
import tbn.design.pressScale

class VideosViewModel(private val videos: Videos) : ViewModel() {
    val items = MutableStateFlow<List<Video>>(emptyList())
    val error = MutableStateFlow<String?>(null)
    val filter = MutableStateFlow(VideoFilter())
    val playing = MutableStateFlow<Video?>(null)
    val source = MutableStateFlow<String?>(null)
    val details = MutableStateFlow<VideoDetails?>(null)
    val searching = MutableStateFlow(true)
    /** Loaded only when the user asks for them. */
    val fromUploader = MutableStateFlow<List<Video>?>(null)
    val notice = MutableStateFlow<String?>(null)
    private var uids = emptyList<String>()
    private var loading = false
    private var searchJob: Job? = null

    init {
        search(VideoFilter())
    }

    private fun guarded(block: suspend () -> Unit) = viewModelScope.launch(Dispatchers.Default) {
        try {
            block()
        } catch (e: Exception) {
            if (e is kotlinx.coroutines.CancellationException) throw e
            error.value = e.friendly()
        }
    }

    fun search(f: VideoFilter) {
        filter.value = f
        items.value = emptyList()
        uids = emptyList()
        loading = false
        searchJob?.cancel()
        searching.value = true
        searchJob = guarded {
            try {
                uids = videos.search(f)
                error.value = null
            } finally {
                searching.value = false
            }
            more()
        }
    }

    fun more() {
        val start = items.value.size
        if (loading || start >= uids.size) return
        loading = true
        guarded {
            try {
                items.value += videos.cards(uids.subList(start, minOf(start + 30, uids.size)))
                error.value = null
            } finally {
                loading = false
            }
        }
    }

    fun play(v: Video?) {
        playing.value = v
        source.value = null
        details.value = null
        fromUploader.value = null
        notice.value = null
        if (v != null) {
            guarded { source.value = videos.source(v.uuid) }
            guarded { details.value = videos.details(v.uid) }
        }
    }

    fun loadUploader() = guarded { fromUploader.value = videos.byUploader(playing.value!!) }

    fun report(type: String, message: String, mine: Boolean?) = guarded {
        videos.report(playing.value!!, type, message, mine)
        notice.value = "Report sent"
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
    val searching by vm.searching.collectAsStateWithLifecycle()
    val p = LocalPalette.current
    val landscape = LocalConfiguration.current.orientation == Configuration.ORIENTATION_LANDSCAPE
    val grid = rememberLazyGridState()
    LaunchedEffect(grid) {
        snapshotFlow { grid.layoutInfo.visibleItemsInfo.lastOrNull()?.index to grid.layoutInfo.totalItemsCount }
            .collect { (last, total) -> if (last != null && total > 0 && last >= total - 9) vm.more() }
    }
    Column(Modifier.fillMaxSize()) {
        FilterBar(filter, vm::search)
        Box(Modifier.weight(1f).fillMaxWidth()) {
            when {
                items.isEmpty() && error != null -> ErrorState(error!!, { vm.search(filter) }, Modifier.align(Alignment.Center))
                items.isEmpty() && !searching -> EmptyState(Icons.Rounded.VideoLibrary, "No videos", Modifier.align(Alignment.Center))
                items.isEmpty() -> Progress(Modifier.align(Alignment.Center).size(28.dp), strokeWidth = 2.5.dp)
                else -> LazyVerticalGrid(
                    GridCells.Adaptive(110.dp),
                    state = grid,
                    contentPadding = PaddingValues(start = 8.dp, end = 8.dp, top = 8.dp, bottom = 8.dp + LocalBottomInset.current),
                    horizontalArrangement = Arrangement.spacedBy(Space.sm),
                    verticalArrangement = Arrangement.spacedBy(Space.md),
                ) {
                    items(items, key = { it.uid }, contentType = { 0 }) { v -> VideoTile(v) { vm.play(v) } }
                    if (error != null) item(span = { GridItemSpan(maxLineSpan) }) { ErrorState(error!!, vm::more) }
                }
            }
        }
    }
    Pushed(playing, { vm.play(null) }, fullWidth = true) { v -> PlayerScreen(vm, v, mediaSourceFactory, onOpenProfile) }
}

@Composable
private fun VideoTile(v: Video, onClick: () -> Unit) {
    val p = LocalPalette.current
    Column(
        Modifier
            .clickable(onClick = onClick)
            .clearAndSetSemantics { contentDescription = "${v.title.ifEmpty { "Video" }}, ${v.duration}, by ${v.userName} ${v.userAge}" },
    ) {
        Box(Modifier.clip(RoundedCornerShape(Radius.md))) {
            AsyncImage(v.thumb, null, Modifier.fillMaxWidth().aspectRatio(0.72f).background(p.media), contentScale = ContentScale.Crop)
            Text(
                v.duration,
                Modifier.align(Alignment.BottomEnd).padding(Space.xs).background(p.scrim, RoundedCornerShape(Radius.xs)).padding(horizontal = Space.xs),
                color = p.onMedia, style = MaterialTheme.typography.labelSmall,
            )
        }
        Text(
            v.title.ifEmpty { v.userName }, Modifier.padding(top = Space.xs, start = Space.xxs, end = Space.xxs),
            style = MaterialTheme.typography.labelMedium, maxLines = 2, overflow = TextOverflow.Ellipsis,
        )
        if (v.title.isNotEmpty()) Text(
            v.userName, Modifier.padding(horizontal = Space.xxs),
            style = MaterialTheme.typography.labelSmall, color = p.textSecondary, maxLines = 1, overflow = TextOverflow.Ellipsis,
        )
    }
}

private val orders = listOf("dates" to "Newest", "notes" to "Top rated", "distance" to "Nearby")
private val visits = listOf("all" to "All", "not_visited" to "Unseen", "visited" to "Seen", "my_videos" to "Mine")

@Composable
private fun FilterBar(filter: VideoFilter, onSearch: (VideoFilter) -> Unit) {
    var keyword by remember(filter) { mutableStateOf(filter.keyword) }
    Column(Modifier.fillMaxWidth().glass().padding(horizontal = 10.dp, vertical = Space.sm), verticalArrangement = Arrangement.spacedBy(Space.sm)) {
        CompactField(
            keyword, { keyword = it }, "Search videos", Modifier.fillMaxWidth(), leading = Icons.Rounded.Search,
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
            keyboardActions = KeyboardActions(onSearch = { onSearch(filter.copy(keyword = keyword.trim())) }),
        )
        LazyRow(horizontalArrangement = Arrangement.spacedBy(Space.sm)) {
            items(orders) { (k, label) -> Pill(filter.order == k, label, { onSearch(filter.copy(order = k)) }) }
            item { Spacer(Modifier.width(4.dp)) }
            items(visits) { (k, label) -> Pill(filter.visited == k, label, { onSearch(filter.copy(visited = k)) }) }
        }
    }
}

@Composable
private fun PlayerScreen(vm: VideosViewModel, v: Video, mediaSourceFactory: MediaSource.Factory, onOpenProfile: (String) -> Unit) {
    val source by vm.source.collectAsStateWithLifecycle()
    val details by vm.details.collectAsStateWithLifecycle()
    val fromUploader by vm.fromUploader.collectAsStateWithLifecycle()
    val notice by vm.notice.collectAsStateWithLifecycle()
    var reporting by remember { mutableStateOf(false) }
    val p = LocalPalette.current
    HideNav()
    var full by rememberSaveable { mutableStateOf(false) }
    val player = source?.let { url -> rememberPlayer(v.uuid, mediaSourceFactory) { MediaItem.Builder().setUri(url).setCustomCacheKey(v.uuid).build() } }
    val activity = LocalContext.current as Activity
    DisposableEffect(full) {
        activity.requestedOrientation = if (full) ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE else ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
        onDispose { activity.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED }
    }
    if (full && player != null) {
        BackHandler { full = false }
        Box(Modifier.fillMaxSize().background(p.media)) { VideoView(player, Modifier.fillMaxSize(), fullscreen = true) { full = false } }
        return
    }
    Column(Modifier.fillMaxSize().background(p.background).imePadding()) {
        TopBar(v.title.ifEmpty { v.userName }, { vm.play(null) }, subtitle = "${v.userName} · ${v.duration}", onTitleClick = { onOpenProfile(v.userUid) }) {
            IconAction(Icons.Rounded.Flag, "Report video", { reporting = true })
        }
        notice?.let { Text(it, Modifier.padding(horizontal = Space.lg, vertical = Space.xs), color = p.online, style = MaterialTheme.typography.bodySmall) }
        Box(Modifier.fillMaxWidth().weight(1.2f).background(p.media), contentAlignment = Alignment.Center) {
            if (player != null) VideoView(player, Modifier.fillMaxSize()) { full = true } else Progress(Modifier.size(28.dp), strokeWidth = 2.5.dp, color = p.onMedia)
        }
        LazyColumn(Modifier.fillMaxWidth().weight(1f), contentPadding = PaddingValues(start = 12.dp, end = 12.dp, top = 12.dp, bottom = 12.dp + LocalBottomInset.current), verticalArrangement = Arrangement.spacedBy(Space.md)) {
            item {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    NameAge(v.userName, v.userAge, Modifier.weight(1f).clickable { onOpenProfile(v.userUid) })
                    details?.let { Text(it.summary, style = MaterialTheme.typography.labelSmall, color = p.textSecondary) }
                }
            }
            item { RateForm(vm::rate) }
            item {
                val list = fromUploader
                if (list == null) Text(
                    "More from ${v.userName}", Modifier.clip(RoundedCornerShape(Radius.sm)).clickable(onClick = vm::loadUploader).padding(vertical = Space.xs),
                    color = p.accent, style = MaterialTheme.typography.labelLarge,
                )
                else if (list.isEmpty()) Text("No other videos from ${v.userName}", style = MaterialTheme.typography.bodySmall, color = p.textSecondary)
                else Column(verticalArrangement = Arrangement.spacedBy(Space.xs)) {
                    Text("More from ${v.userName}", style = MaterialTheme.typography.titleSmall)
                    LazyRow(horizontalArrangement = Arrangement.spacedBy(Space.sm)) {
                        items(list, key = { it.uid }) { o -> Box(Modifier.width(110.dp)) { VideoTile(o) { vm.play(o) } } }
                    }
                }
            }
            details?.let { d ->
                item { Text(d.commentsTitle, style = MaterialTheme.typography.titleSmall, modifier = Modifier.padding(top = Space.xs)) }
                items(d.comments, key = { it.id }) { VideoComment(it) }
            }
        }
    }
    if (reporting) ReportVideo(vm) { reporting = false }
}

@Composable
private fun ReportVideo(vm: VideosViewModel, onDone: () -> Unit) = tbn.design.ReportDialog(onDone) { type, message, mine -> vm.report(type, message, mine); onDone() }

@Composable
private fun RateForm(onRate: (Int, String) -> Unit) {
    val p = LocalPalette.current
    var note by remember { mutableIntStateOf(0) }
    var text by remember { mutableStateOf("") }
    Row(Modifier.fillMaxWidth().layer(Level.Card).padding(start = Space.xs, end = Space.xxs, top = Space.xs, bottom = Space.xs), verticalAlignment = Alignment.CenterVertically) {
        (1..5).forEach { i ->
            IconAction(if (i <= note) Icons.Rounded.Star else Icons.Rounded.StarOutline, "Rate $i of 5", { note = i }, tint = if (i <= note) p.recent else p.textSecondary)
        }
        CompactField(text, { text = it.take(150) }, "Comment", Modifier.weight(1f).padding(horizontal = Space.xs))
        IconAction(Icons.AutoMirrored.Rounded.Send, "Send rating", { onRate(note, text.trim()); note = 0; text = "" }, tint = p.accent, enabled = note > 0)
    }
}

@Composable
private fun VideoComment(c: Comment) {
    val p = LocalPalette.current
    Row(Modifier.fillMaxWidth().padding(vertical = Space.xxs)) {
        Avatar(c.avatar, null, 34.dp)
        Column(Modifier.padding(start = 10.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                NameAge(c.name, c.age, Modifier.weight(1f))
                Text("★".repeat(c.rating), color = p.recent, style = MaterialTheme.typography.labelMedium, modifier = Modifier.clearAndSetSemantics { contentDescription = "${c.rating} of 5 stars" })
            }
            if (c.text.isNotEmpty()) Text(c.text, style = MaterialTheme.typography.bodyMedium)
            Text(c.ago, style = MaterialTheme.typography.labelSmall, color = p.textSecondary)
        }
    }
}


