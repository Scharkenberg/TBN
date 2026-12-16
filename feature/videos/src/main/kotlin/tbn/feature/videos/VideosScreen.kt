package tbn.feature.videos

import android.app.Activity
import android.content.pm.ActivityInfo
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.foundation.lazy.grid.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.automirrored.rounded.Send
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.lifecycle.viewModelScope
import androidx.media3.common.MediaItem
import androidx.media3.exoplayer.source.MediaSource
import coil3.compose.AsyncImage
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import tbn.core.Comment
import tbn.core.stored
import tbn.core.Video
import tbn.core.VideoDetails
import tbn.core.VideoFilter
import tbn.core.videoFilterOf
import tbn.core.Videos
import tbn.design.*

/** The Videos filter's own-videos choice; notifications open it. */
const val MY_VIDEOS = "my_videos"

/** [stored] keeps the order, visited and age choices (not the keyword) over restarts. */
class VideosViewModel(private val videos: Videos, private val stored: UiPrefs.Text) : ViewModel() {
    val filter = MutableStateFlow(videoFilterOf(stored.value))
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
        // The last first page for this filter shows at once; the fresh one replaces it in place.
        viewModelScope.launch {
            val kept = videos.cached(filter.value)
            if (kept.isNotEmpty()) pager.items.compareAndSet(null, kept)
        }
        pager.refresh()
    }

    /** A video's MP4, for a preview; it does not count as playing. */
    suspend fun sourceOf(v: Video) = videos.source(v.uuid)

    fun search(f: VideoFilter) {
        filter.value = f
        stored.set(f.stored())
        // The shown grid stays while the new one loads (a bar says so); the tiles then move into their new places.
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
/** [showMine] changes when a notification asks for the own videos. */
@OptIn(ExperimentalMaterial3Api::class)
fun VideosScreen(videos: Videos, mediaSources: (Boolean) -> MediaSource.Factory, onOpenProfile: (String) -> Unit, showMine: Int) {
    val stored = LocalUiPrefs.current.videoFilter
    val vm = viewModel { VideosViewModel(videos, stored) }
    val items by vm.pager.items.collectAsStateWithLifecycle()
    val error by vm.pager.error.collectAsStateWithLifecycle()
    val filter by vm.filter.collectAsStateWithLifecycle()
    var seenMine by rememberSaveable { mutableIntStateOf(showMine) }
    LaunchedEffect(showMine) {
        if (showMine != seenMine) {
            seenMine = showMine
            vm.search(filter.copy(visited = MY_VIDEOS))
        }
    }
    // Comments on the own videos: the Mine list or a video's comments shows them.
    if (filter.visited == MY_VIDEOS) ClearNotification(NotificationTag.VIDEO_COMMENTS)
    val playing by vm.playing.collectAsStateWithLifecycle()
    val grid = rememberLazyGridState()
    OnTabReselect { grid.animateScrollToItem(0) }
    OnDiscreetChange { vm.pager.refresh() }
    ScrollTopOnReset(vm.pager) { grid.scrollToItem(0) }
    OnNearEnd(grid, 9, vm.pager::more)
    DisposableEffect(vm) { onDispose { vm.play(null) } }
    Column(Modifier.fillMaxSize()) {
        FilterBar(filter, vm::search)
        val l = items
        val e = error
        if (l != null && e != null) ErrorState(e, vm.pager::retry)
        val loading by vm.pager.loading.collectAsStateWithLifecycle()
        // Pull to refresh, as on Members and Chats; its indicator also shows while a filter change loads over the grid.
        PullToRefreshBox(loading && l != null, vm.pager::refresh, Modifier.weight(1f).fillMaxWidth()) {
            when {
                l == null && e != null -> ErrorState(e, vm.pager::retry, Modifier.align(Alignment.Center))
                l == null -> LoadingState()
                l.isEmpty() -> EmptyState("No videos", Modifier.align(Alignment.Center))
                else -> LazyVerticalGrid(
                    GridCells.Adaptive(110.dp),
                    state = grid,
                    contentPadding = PaddingValues(start = Space.sm, end = Space.sm, top = Space.sm, bottom = Space.sm + LocalBottomInset.current),
                    horizontalArrangement = Arrangement.spacedBy(Space.sm),
                    verticalArrangement = Arrangement.spacedBy(Space.md),
                ) {
                    items(l, key = { it.uid }) { v -> Box(Modifier.animateItem()) { VideoTile(v, mediaSources(true), { vm.sourceOf(v) }) { vm.play(v) } } }
                }
            }
        }
    }
    Pushed(playing, { vm.play(null) }, fullWidth = true) { v -> key(v.uid) { PlayerScreen(vm, v, mediaSources(true), onOpenProfile) } }
}

/** The press-and-hold preview of a video: it plays muted, with its title, uploader, stars and the site's stats beneath. */
@Composable
private fun VideoPeek(v: Video, sources: MediaSource.Factory, source: suspend () -> String) {
    val p = LocalPalette.current
    Column(Modifier.layer(Level.Overlay, CardShape)) {
        PeekMedia(v.thumb, true, sources, maxHeightFraction = 0.65f, resolveVideo = source)
        Column(Modifier.padding(Space.md), verticalArrangement = Arrangement.spacedBy(Space.xxs)) {
            if (v.title.isNotEmpty()) Text(v.title, style = MaterialTheme.typography.titleSmall, maxLines = 2, overflow = TextOverflow.Ellipsis)
            Row(verticalAlignment = Alignment.CenterVertically) {
                NameAge(v.userName, v.userAge, Modifier.weight(1f, false))
                Spacer(Modifier.weight(1f))
                Text(v.duration, style = MaterialTheme.typography.labelMedium, color = p.textSecondary)
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                repeat(5) { i -> Icon(Icons.Rounded.Star, null, Modifier.size(IconSize.xs), tint = if (i < v.rating) p.recent else p.border) }
                Text(v.stats, Modifier.padding(start = Space.sm), style = MaterialTheme.typography.labelSmall, color = p.textSecondary, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
    }
}
@Composable
private fun VideoTile(v: Video, sources: MediaSource.Factory, source: suspend () -> String, onOpen: () -> Unit) {
    val p = LocalPalette.current
    Column(
        Modifier
            // A tap opens the video, paused; press and hold plays it muted with its details, until release.
            .peek(onOpen) { VideoPeek(v, sources, source) }
            .clearAndSetSemantics {
                contentDescription = listOf(v.title, v.duration, v.userName, v.userAge, if (v.rating > 0) "${v.rating} of 5" else "", v.stats).filter { it.isNotEmpty() }.joinToString(", ")
                onClick("Open") { onOpen(); true }
            },
    ) {
        Box(Modifier.clip(CardShape)) {
            AsyncImage(v.thumb, null, Modifier.fillMaxWidth().aspectRatio(0.72f).background(p.media).discreet(LocalUiPrefs.current.discreet.on, p.media), contentScale = ContentScale.Crop)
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
private val visits = listOf("all" to "All", "not_visited" to "Unseen", "visited" to "Seen", MY_VIDEOS to "Mine")

@Composable
private fun FilterBar(filter: VideoFilter, onSearch: (VideoFilter) -> Unit) {
    var keyword by remember(filter) { mutableStateOf(filter.keyword) }
    Column(Modifier.fillMaxWidth().bar().windowInsetsPadding(WindowInsets.statusBars).padding(horizontal = 10.dp, vertical = Space.sm), verticalArrangement = Arrangement.spacedBy(Space.sm)) {
        CompactField(
            keyword, { keyword = it }, "Search", Modifier.fillMaxWidth(), leading = Icons.Rounded.Search,
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
            onAction = { onSearch(filter.copy(keyword = keyword.trim())) },
            onClear = { onSearch(filter.copy(keyword = "")) },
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
    if (details != null) ClearNotification(NotificationTag.VIDEO_COMMENTS)
    val notice by vm.notice.collectAsStateWithLifecycle()
    val error by vm.error.collectAsStateWithLifecycle()
    var reporting by remember { mutableStateOf(false) }
    var full by rememberSaveable { mutableStateOf(false) }
    val save = rememberSaveMedia { vm.notice.value = it }
    val p = LocalPalette.current
    val player = source?.let { url -> rememberPlayer(url, sources, autoplay = false) { MediaItem.Builder().setUri(url).setCustomCacheKey(v.uuid).build() } }
    FullScreen(full)
    fun openProfile() {
        player?.pause()
        onOpenProfile(v.userUid)
    }
    // Full screen, or the picture-in-picture window: the video alone.
    if ((full || LocalPip.current.inPip) && player != null) {
        BackHandler(full) { full = false }
        Box(Modifier.fillMaxSize().background(p.media)) { VideoView(player, Modifier.fillMaxSize(), fullscreen = true) { full = false } }
        return
    }
    Column(Modifier.fillMaxSize().background(p.background).imePadding()) {
        TopBar(v.title.ifEmpty { v.userName }, { vm.play(null) }, subtitle = "${v.userName} · ${v.duration}", onTitleClick = ::openProfile) {
            source?.let { s -> IconAction(Icons.Rounded.Download, "Save to gallery", { save(MediaKind.Video) { s } }, tint = p.textSecondary) }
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
            item { RateForm(vm, details?.mine ?: 0, details?.myComment.orEmpty()) }
            item { FromUploader(vm, v, sources) }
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
private fun FromUploader(vm: VideosViewModel, v: Video, sources: MediaSource.Factory) {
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
                items(l, key = { it.uid }) { o -> Box(Modifier.width(110.dp)) { VideoTile(o, sources, { vm.sourceOf(o) }) { vm.play(o) } } }
            }
        }
    }
}

@Composable
private fun RateForm(vm: VideosViewModel, mine: Int, myComment: String) {
    val p = LocalPalette.current
    // Starts at the grade already given, as on the site; sending again changes it.
    var note by rememberSaveable(mine) { mutableIntStateOf(mine) }
    var text by rememberSaveable(myComment) { mutableStateOf(myComment) }
    Column(Modifier.fillMaxWidth().layer(Level.Card).padding(Space.xs)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            (1..5).forEach { i ->
                IconAction(if (i <= note) Icons.Rounded.Star else Icons.Rounded.StarOutline, "$i of 5", { note = i }, tint = if (i <= note) p.recent else p.textSecondary)
            }
            Spacer(Modifier.weight(1f))
            IconAction(Icons.AutoMirrored.Rounded.Send, "Rate", {
                vm.rate(note, text.trim()) {}
            }, tint = p.accent, enabled = note > 0)
        }
        CompactField(text, { text = it.take(150) }, "Comment", Modifier.fillMaxWidth().padding(Space.xs))
    }
}

@Composable
private fun VideoComment(c: Comment) {
    val p = LocalPalette.current
    Row(Modifier.fillMaxWidth().padding(vertical = Space.xxs)) {
        Avatar(c.avatar, null, 34.dp, uid = c.userUid)
        Column(Modifier.padding(start = 10.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                NameAge(c.name, c.age, Modifier.weight(1f), uid = c.userUid.ifEmpty { null })
                Row(Modifier.clearAndSetSemantics { contentDescription = "${c.rating} of 5" }) {
                    repeat(c.rating) { Icon(Icons.Rounded.Star, null, Modifier.size(IconSize.xs), tint = p.recent) }
                }
            }
            if (c.text.isNotEmpty()) Text(c.text, style = MaterialTheme.typography.bodyMedium)
            Text(c.ago, style = MaterialTheme.typography.labelSmall, color = p.textSecondary)
        }
    }
}
