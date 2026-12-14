package tbn.feature.videos

import android.app.Activity
import android.content.pm.ActivityInfo
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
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
import androidx.compose.material.icons.rounded.Flag
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Star
import androidx.compose.material.icons.rounded.StarOutline
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.media3.common.MediaItem
import androidx.media3.exoplayer.source.MediaSource
import coil3.compose.AsyncImage
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import tbn.core.Comment
import tbn.core.Video
import tbn.core.VideoDetails
import tbn.core.VideoFilter
import tbn.core.Videos
import tbn.design.Avatar
import tbn.design.CompactField
import tbn.design.EmptyState
import tbn.design.ErrorState
import tbn.design.HideNav
import tbn.design.IconAction
import tbn.design.Level
import tbn.design.LocalBottomInset
import tbn.design.LocalPalette
import tbn.design.NameAge
import tbn.design.Notice
import tbn.design.OnNearEnd
import tbn.design.Pager
import tbn.design.Pill
import tbn.design.Progress
import tbn.design.Pushed
import tbn.design.Radius
import tbn.design.ReportDialog
import tbn.design.Space
import tbn.design.TopBar
import tbn.design.VideoView
import tbn.design.bar
import tbn.design.guarded
import tbn.design.layer
import tbn.design.rememberPlayer

class VideosViewModel(private val videos: Videos) : ViewModel() {
    val filter = MutableStateFlow(VideoFilter())
    val pager = Pager(viewModelScope, 30, Video::uid, { videos.search(filter.value) }, videos::cards)
    val playing = MutableStateFlow<Video?>(null)
    val source = MutableStateFlow<String?>(null)
    val playerError = MutableStateFlow<String?>(null)
    val details = MutableStateFlow<VideoDetails?>(null)
    /** Loaded only when asked for. */
    val fromUploader = MutableStateFlow<List<Video>?>(null)
    val error = MutableStateFlow<String?>(null)
    val notice = MutableStateFlow<String?>(null)
    private var play: Job? = null

    init {
        pager.refresh()
    }

    fun search(f: VideoFilter) {
        filter.value = f
        pager.items.value = null
        pager.refresh()
    }

    fun play(v: Video?) {
        play?.cancel()
        playing.value = v
        source.value = null
        details.value = null
        fromUploader.value = null
        notice.value = null
        if (v == null) return
        play = guarded(playerError) {
            source.value = videos.source(v.uuid)
            details.value = videos.details(v.uid)
        }
    }

    fun retry() = play(playing.value)

    fun loadUploader() = guarded(error) { fromUploader.value = videos.byUploader(playing.value!!) }

    fun report(type: String, message: String, mine: Boolean?) = guarded(error) {
        videos.report(playing.value!!, type, message, mine)
        notice.value = "Report sent"
    }

    fun rate(note: Int, comment: String, onDone: () -> Unit) = guarded(error) {
        val v = playing.value!!
        videos.rate(v, note, comment)
        onDone()
        details.value = videos.details(v.uid)
    }
}

@Composable
fun VideosScreen(videos: Videos, mediaSources: (Boolean) -> MediaSource.Factory, onOpenProfile: (String) -> Unit) {
    val vm = viewModel { VideosViewModel(videos) }
    val items by vm.pager.items.collectAsStateWithLifecycle()
    val error by vm.pager.error.collectAsStateWithLifecycle()
    val filter by vm.filter.collectAsStateWithLifecycle()
    val playing by vm.playing.collectAsStateWithLifecycle()
    val grid = rememberLazyGridState()
    OnNearEnd(grid, 9, vm.pager::more)
    DisposableEffect(vm) { onDispose { vm.play(null) } }
    Column(Modifier.fillMaxSize()) {
        FilterBar(filter, vm::search)
        val l = items
        val e = error
        if (l != null && e != null) ErrorState(e, vm.pager::retry)
        Box(Modifier.weight(1f).fillMaxWidth()) {
            when {
                l == null && e != null -> ErrorState(e, vm.pager::retry, Modifier.align(Alignment.Center))
                l == null -> Progress(Modifier.align(Alignment.Center))
                l.isEmpty() -> EmptyState("No videos", Modifier.align(Alignment.Center))
                else -> LazyVerticalGrid(
                    GridCells.Adaptive(110.dp),
                    state = grid,
                    contentPadding = PaddingValues(start = Space.sm, end = Space.sm, top = Space.sm, bottom = Space.sm + LocalBottomInset.current),
                    horizontalArrangement = Arrangement.spacedBy(Space.sm),
                    verticalArrangement = Arrangement.spacedBy(Space.md),
                ) {
                    items(l, key = { it.uid }) { v -> VideoTile(v) { vm.play(v) } }
                }
            }
        }
    }
    Pushed(playing, { vm.play(null) }, fullWidth = true) { v -> key(v.uid) { PlayerScreen(vm, v, mediaSources(true), onOpenProfile) } }
}

@Composable
private fun VideoTile(v: Video, onClick: () -> Unit) {
    val p = LocalPalette.current
    Column(
        Modifier
            .clickable(onClick = onClick)
            .clearAndSetSemantics { contentDescription = listOf(v.title, v.duration, v.userName, v.userAge).filter { it.isNotEmpty() }.joinToString(", ") },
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
    Column(Modifier.fillMaxWidth().bar().windowInsetsPadding(WindowInsets.statusBars).padding(horizontal = 10.dp, vertical = Space.sm), verticalArrangement = Arrangement.spacedBy(Space.sm)) {
        CompactField(
            keyword, { keyword = it }, "Search", Modifier.fillMaxWidth(), leading = Icons.Rounded.Search,
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
            keyboardActions = KeyboardActions(onSearch = { onSearch(filter.copy(keyword = keyword.trim())) }),
        )
        LazyRow(horizontalArrangement = Arrangement.spacedBy(Space.sm)) {
            items(orders) { (k, label) -> Pill(filter.order == k, label, { onSearch(filter.copy(order = k)) }) }
            item { Spacer(Modifier.width(Space.xs)) }
            items(visits) { (k, label) -> Pill(filter.visited == k, label, { onSearch(filter.copy(visited = k)) }) }
        }
    }
}

@Composable
private fun PlayerScreen(vm: VideosViewModel, v: Video, sources: MediaSource.Factory, onOpenProfile: (String) -> Unit) {
    val source by vm.source.collectAsStateWithLifecycle()
    val playerError by vm.playerError.collectAsStateWithLifecycle()
    val details by vm.details.collectAsStateWithLifecycle()
    val notice by vm.notice.collectAsStateWithLifecycle()
    val error by vm.error.collectAsStateWithLifecycle()
    var reporting by remember { mutableStateOf(false) }
    var full by rememberSaveable { mutableStateOf(false) }
    val p = LocalPalette.current
    HideNav()
    val player = source?.let { url -> rememberPlayer(url, sources) { MediaItem.Builder().setUri(url).setCustomCacheKey(v.uuid).build() } }
    FullScreen(full)
    fun openProfile() {
        player?.pause()
        onOpenProfile(v.userUid)
    }
    if (full && player != null) {
        BackHandler { full = false }
        Box(Modifier.fillMaxSize().background(p.media)) { VideoView(player, Modifier.fillMaxSize(), fullscreen = true) { full = false } }
        return
    }
    Column(Modifier.fillMaxSize().background(p.background).imePadding()) {
        TopBar(v.title.ifEmpty { v.userName }, { vm.play(null) }, subtitle = "${v.userName} · ${v.duration}", onTitleClick = ::openProfile) {
            IconAction(Icons.Rounded.Flag, "Report", { reporting = true }, tint = p.textSecondary)
        }
        Notice(notice) { vm.notice.value = null }
        Notice(error, error = true)
        Box(Modifier.fillMaxWidth().weight(1.2f).background(p.media), contentAlignment = Alignment.Center) {
            val e = playerError
            when {
                player != null -> VideoView(player, Modifier.fillMaxSize()) { full = true }
                e != null -> ErrorState(e, vm::retry)
                else -> Progress(color = p.onMedia)
            }
        }
        LazyColumn(
            Modifier.fillMaxWidth().weight(1f),
            contentPadding = PaddingValues(start = Space.md, end = Space.md, top = Space.md, bottom = Space.md + LocalBottomInset.current),
            verticalArrangement = Arrangement.spacedBy(Space.md),
        ) {
            item {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    NameAge(v.userName, v.userAge, Modifier.weight(1f).clickable(onClick = ::openProfile))
                    details?.let { Text(it.summary, style = MaterialTheme.typography.labelSmall, color = p.textSecondary) }
                }
            }
            item { RateForm(vm) }
            item { FromUploader(vm, v) }
            details?.let { d ->
                item { Text(d.commentsTitle, Modifier.padding(top = Space.xs), style = MaterialTheme.typography.titleSmall) }
                items(d.comments, key = { it.id }) { VideoComment(it) }
            }
        }
    }
    if (reporting) ReportDialog({ reporting = false }) { type, message, mine ->
        vm.report(type, message, mine)
        reporting = false
    }
}

/** Landscape without system bars while [on]. */
@Composable
private fun FullScreen(on: Boolean) {
    val activity = LocalContext.current as Activity
    val view = LocalView.current
    DisposableEffect(on) {
        val bars = WindowCompat.getInsetsController(activity.window, view)
        if (on) {
            activity.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
            bars.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            bars.hide(WindowInsetsCompat.Type.systemBars())
        }
        onDispose {
            if (on) {
                activity.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
                bars.show(WindowInsetsCompat.Type.systemBars())
            }
        }
    }
}

@Composable
private fun FromUploader(vm: VideosViewModel, v: Video) {
    val p = LocalPalette.current
    val list by vm.fromUploader.collectAsStateWithLifecycle()
    val l = list
    when {
        l == null -> Text(
            "More from ${v.userName}", Modifier.clip(RoundedCornerShape(Radius.sm)).clickable(onClick = vm::loadUploader).padding(vertical = Space.xs),
            color = p.accent, style = MaterialTheme.typography.labelLarge,
        )
        l.isEmpty() -> Text("No other videos", style = MaterialTheme.typography.bodySmall, color = p.textSecondary)
        else -> Column(verticalArrangement = Arrangement.spacedBy(Space.xs)) {
            Text("More from ${v.userName}", style = MaterialTheme.typography.titleSmall)
            LazyRow(horizontalArrangement = Arrangement.spacedBy(Space.sm)) {
                items(l, key = { it.uid }) { o -> Box(Modifier.width(110.dp)) { VideoTile(o) { vm.play(o) } } }
            }
        }
    }
}

@Composable
private fun RateForm(vm: VideosViewModel) {
    val p = LocalPalette.current
    var note by rememberSaveable { mutableIntStateOf(0) }
    var text by rememberSaveable { mutableStateOf("") }
    Column(Modifier.fillMaxWidth().layer(Level.Card).padding(Space.xs)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            (1..5).forEach { i ->
                IconAction(if (i <= note) Icons.Rounded.Star else Icons.Rounded.StarOutline, "$i of 5", { note = i }, tint = if (i <= note) p.recent else p.textSecondary)
            }
            Spacer(Modifier.weight(1f))
            IconAction(Icons.AutoMirrored.Rounded.Send, "Rate", {
                vm.rate(note, text.trim()) {
                    note = 0
                    text = ""
                }
            }, tint = p.accent, enabled = note > 0)
        }
        CompactField(text, { text = it.take(150) }, "Comment", Modifier.fillMaxWidth().padding(Space.xs))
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
                Row(Modifier.clearAndSetSemantics { contentDescription = "${c.rating} of 5" }) {
                    repeat(c.rating) { Icon(Icons.Rounded.Star, null, Modifier.size(14.dp), tint = p.recent) }
                }
            }
            if (c.text.isNotEmpty()) Text(c.text, style = MaterialTheme.typography.bodyMedium)
            Text(c.ago, style = MaterialTheme.typography.labelSmall, color = p.textSecondary)
        }
    }
}
