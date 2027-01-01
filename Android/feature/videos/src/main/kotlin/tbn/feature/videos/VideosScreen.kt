package tbn.feature.videos

import android.app.Activity
import android.content.pm.ActivityInfo
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.foundation.lazy.grid.*
import androidx.compose.material.icons.automirrored.rounded.Send
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.ExperimentalMaterial3Api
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
import androidx.compose.ui.text.style.TextOverflow
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.lifecycle.viewModelScope
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.exoplayer.source.MediaSource
import coil3.compose.AsyncImage
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import tbn.core.Comment
import tbn.core.stored
import tbn.core.Moment
import tbn.core.Video
import tbn.core.VideoDetails
import tbn.core.VideoFilter
import tbn.core.videoFilterOf
import tbn.core.Videos
import tbn.design.*

/** The Videos filter's own-videos choice; notifications open it. */
const val MY_VIDEOS = "my_videos"

/** [stored] keeps the order, visited and age choices (not the keyword) over restarts. */
class VideosViewModel(private val videos: Videos, private val stored: UiPrefs.Line) : ViewModel() {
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
    val rating = MutableStateFlow(false)
    val loadingUploader = MutableStateFlow(false)
    private val rater = task(error, rating)
    private val uploader = task(error, loadingUploader)
    private var play: Job? = null

    init {
        // The last first page for this filter shows at once; the fresh one replaces it in place.
        viewModelScope.launch {
            val kept = videos.cached(filter.value)
            if (kept.isNotEmpty()) pager.items.compareAndSet(null, kept)
        }
        pager.refresh()
        viewModelScope.launch { unblurred.collect { pager.refresh() } }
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
        // Closed: the page keeps what it shows while it slides out.
        if (v == null) return
        source.value = null
        details.value = null
        fromUploader.value = null
        notice.value = null
        error.value = null
        play = guarded(playerError) {
            source.value = videos.source(v.uuid)
            details.value = videos.details(v.uid)
        }
    }

    fun retry() = play(playing.value)

    // An answer that comes after another video was opened is not that one's.
    fun loadUploader() = uploader.run {
        val v = playing.value!!
        videos.byUploader(v).let { if (playing.value == v) fromUploader.value = it }
    }

    fun report(type: String, message: String, mine: Boolean?) = guarded(error) {
        videos.report(playing.value!!, type, message, mine)
        notice.value = "Report sent"
    }

    fun watched(v: Video, seconds: Double) {
        viewModelScope.launch { attempt({}) { videos.watched(v.uid, seconds) } }
    }

    fun rate(note: Int, comment: String) = rater.run {
        val v = playing.value!!
        videos.rate(v, note, comment)
        if (playing.value == v) notice.value = "Rated"
        videos.details(v.uid).let { if (playing.value == v) details.value = it }
    }
}

/** [showMine] changes when a notification asks for the own videos. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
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
    OnTabReselect {
        vm.play(null)
        grid.animateScrollToItem(0)
    }
    ScrollTopOnReset(vm.pager) { grid.scrollToItem(0) }
    OnNearEnd(grid, 9, vm.pager)
    DisposableEffect(vm) { onDispose { vm.play(null) } }
    Column(Modifier.fillMaxSize()) {
        FilterBar(filter, vm::search)
        val l = items
        val e = error
        RefreshError(vm.pager, e)
        val refreshing by vm.pager.refreshing.collectAsStateWithLifecycle()
        // Pull to refresh, as on Members and Chats; its indicator also shows while a filter change loads over the grid.
        PullToRefreshBox(refreshing && l != null, vm.pager::refresh, Modifier.weight(1f).fillMaxWidth()) {
            when {
                l == null && e != null -> ErrorState(e, vm.pager::retry, Modifier.align(Alignment.Center))
                l == null -> LoadingState()
                l.isEmpty() -> EmptyState("No videos", Modifier.align(Alignment.Center), Icons.Rounded.VideoLibrary)
                else -> LazyVerticalGrid(
                    GridCells.Adaptive(Grid.video),
                    state = grid,
                    contentPadding = PaddingValues(start = Space.sm, end = Space.sm, top = Space.sm, bottom = Space.sm + LocalBottomInset.current),
                    horizontalArrangement = Arrangement.spacedBy(Space.sm),
                    verticalArrangement = Arrangement.spacedBy(Space.md),
                ) {
                    items(l, key = { it.uid }) { v -> Box(Modifier.animateItem(fadeInSpec = null, fadeOutSpec = null)) { VideoTile(v, mediaSources(true), { vm.sourceOf(v) }) { vm.play(v) } } }
                    pageError(vm.pager, e)
                }
            }
        }
    }
    Pushed(playing, { vm.play(null) }) { v -> key(v.uid) { PlayerScreen(vm, v, mediaSources(true), onOpenProfile) } }
}

private fun statsLine(stats: String, posted: Moment?) = listOfNotNull(stats.ifEmpty { null }, posted?.label()).joinToString(" · ")

/** The press-and-hold preview of a video: it plays muted, with its title, uploader, stars and the site's stats beneath. */
@Composable
private fun VideoPeek(v: Video, sources: MediaSource.Factory, source: suspend () -> String) {
    val p = LocalPalette.current
    Column(Modifier.layer(Level.Overlay, CardShape)) {
        PeekMedia(v.thumb, true, sources, maxHeightFraction = 0.65f, resolveVideo = source)
        Column(Modifier.padding(Space.md), verticalArrangement = Arrangement.spacedBy(Space.xxs)) {
            if (v.title.isNotEmpty()) Text(v.title, style = MaterialTheme.typography.titleSmall, maxLines = 2, overflow = TextOverflow.Ellipsis)
            Row(verticalAlignment = Alignment.CenterVertically) {
                NameAge(v.userName, v.userAge, Modifier.weight(1f))
                Text(v.duration, style = MaterialTheme.typography.labelMedium, color = p.textSecondary)
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                Stars(v.rating)
                Text(statsLine(v.stats, v.posted), Modifier.padding(start = Space.sm), style = MaterialTheme.typography.labelSmall, color = p.textSecondary, maxLines = 1, overflow = TextOverflow.Ellipsis)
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
                contentDescription = listOf(v.title, v.duration, v.userName, v.userAge, if (v.rating > 0) "${v.rating} of 5" else "", statsLine(v.stats, v.posted)).filter { it.isNotEmpty() }.joinToString(", ")
                onClick("Open") { onOpen(); true }
            },
    ) {
        Box(Modifier.clip(CardShape)) {
            AsyncImage(peopleImage(v.thumb), null, Modifier.fillMaxWidth().aspectRatio(1f).background(p.media), contentScale = ContentScale.Crop)
            Text(
                v.duration,
                Modifier.align(Alignment.BottomEnd).padding(Space.xs).mediaTag(),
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
private val visits = listOf("all" to "All", "not_visited" to "Unseen", "visited" to "Seen")

@Composable
private fun FilterBar(filter: VideoFilter, onSearch: (VideoFilter) -> Unit) {
    var keyword by remember(filter.keyword) { mutableStateOf(filter.keyword) }
    val mine = filter.visited == MY_VIDEOS
    SearchHeader(
        keyword, { keyword = it }, { onSearch(filter.copy(keyword = "")) }, { onSearch(filter.copy(keyword = keyword.trim())) },
        pills = {
            items(orders) { (k, label) -> Pill(filter.order == k, label, { onSearch(filter.copy(order = k)) }) }
            item { Spacer(Modifier.width(Space.xs)) }
            items(visits) { (k, label) -> Pill(filter.visited == k, label, { onSearch(filter.copy(visited = k)) }) }
        },
    ) {
        // Own videos, a switch like the chats' unread-only: the round action every tab's head has.
        IconAction(Icons.Rounded.VideoLibrary, if (mine) "My videos, on" else "My videos", { onSearch(filter.copy(visited = if (mine) "all" else MY_VIDEOS)) }, active = mine, filled = true)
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
    if (player != null && LocalUiPrefs.current.showVisits.on) WatchTime(player) { vm.watched(v, it) }
    FullScreen(full)
    if (full) HideNav()
    fun openProfile() {
        player?.pause()
        onOpenProfile(v.userUid)
    }
    // Full screen, or the picture-in-picture window: the video alone, in the same place in the tree, so its surface lives on.
    val alone = player != null && (full || LocalPip.current.inPip)
    Back(full && alone) { full = false }
    Column(Modifier.fillMaxSize().background(if (alone) p.media else p.background).then(if (alone) Modifier else Modifier.imePadding())) {
        if (!alone) {
            TopBar(v.title.ifEmpty { v.userName }, { vm.play(null) }, subtitle = "${v.userName} · ${v.duration}", onTitleClick = ::openProfile) {
                source?.let { s -> IconAction(Icons.Rounded.Download, "Save to gallery", { save(MediaKind.Video) { s } }, tint = p.textSecondary) }
                IconAction(Icons.Rounded.Flag, "Report", { reporting = true }, tint = p.textSecondary)
            }
            Notice(notice, save) { vm.notice.value = null }
            Notice(error, error = true)
        }
        Split(if (alone) 1f else 0.55f, Modifier.weight(1f), {
            Box(Modifier.background(p.media), contentAlignment = Alignment.Center) {
                val e = playerError
                when {
                    player != null -> VideoView(player, v.thumb, Modifier.fillMaxSize(), fullscreen = alone) { full = !alone }
                    e != null -> ErrorState(e, vm::retry)
                    else -> VideoCover(v.thumb)
                }
            }
        }) {
            if (!alone) LazyColumn(
                contentPadding = PaddingValues(start = Space.md, end = Space.md, top = Space.md, bottom = Space.md + LocalBottomInset.current),
                verticalArrangement = Arrangement.spacedBy(Space.md),
            ) {
                // What stands outside a card starts where the text of a profile does, a little inside the cards' edge.
                item {
                    // The uploader as a person everywhere is: picture (its card on a tap), presence, name and age (the profile).
                    // The video pauses for the profile; the card opens over it.
                    val open = LocalOpenProfile.current
                    val uploader = memberOf(v.userUid)
                    CompositionLocalProvider(LocalOpenProfile provides { _: String -> openProfile() }.takeIf { open != null }) {
                        PersonRow(uploader?.avatar.orEmpty(), uploader?.presence, v.userName, v.userAge, v.userUid, Modifier.offset(x = -Space.md), avatarSize = AvatarSize.sm, secondary = statsLine(details?.stats ?: v.stats, details?.posted ?: v.posted))
                    }
                }
                item { RateForm(vm, details?.mine ?: 0, details?.myComment.orEmpty()) }
                item { FromUploader(vm, v, sources) }
                details?.let { d ->
                    item { Text(d.commentsTitle, Modifier.padding(start = Space.sm, top = Space.xs), style = MaterialTheme.typography.titleMedium) }
                    items(d.comments, key = { it.id }) { CommentCard(it) }
                }
            }
        }
    }
    if (reporting && !alone) ReportDialog({ reporting = false }) { type, message, mine ->
        vm.report(type, message, mine)
        reporting = false
    }
}

/** With "Show my visits": tells how far the video was watched, as the site's page does every 10 s; here only while it really plays, and once at its end. */
@Composable
private fun WatchTime(player: Player, tell: (Double) -> Unit) {
    var playing by remember { mutableStateOf(player.isPlaying) }
    fun now() = tell(player.currentPosition / 1000.0)
    PlayerEvents(player) { object : Player.Listener {
        override fun onIsPlayingChanged(isPlaying: Boolean) {
            playing = isPlaying
        }

        override fun onPlaybackStateChanged(state: Int) {
            if (state == Player.STATE_ENDED) now()
        }
    } }
    LaunchedEffect(playing) {
        while (playing) {
            delay(10_000)
            now()
        }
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
        l == null -> TbnTextButton({ vm.loadUploader() }, Modifier.offset(x = -Space.sm), color = p.accentInk) {
            Text("More from ${v.userName}")
            if (vm.loadingUploader.collectAsStateWithLifecycle().value) Progress(Modifier.padding(start = Space.sm), small = true)
        }
        l.isEmpty() -> Text("No other videos", Modifier.padding(start = Space.sm), style = MaterialTheme.typography.bodySmall, color = p.textSecondary)
        else -> Column(verticalArrangement = Arrangement.spacedBy(Space.xs)) {
            Text("More from ${v.userName}", Modifier.padding(start = Space.sm), style = MaterialTheme.typography.titleMedium)
            LazyRow(horizontalArrangement = Arrangement.spacedBy(Space.sm)) {
                items(l, key = { it.uid }) { o -> Box(Modifier.width(Grid.video)) { VideoTile(o, sources, { vm.sourceOf(o) }) { vm.play(o) } } }
            }
        }
    }
}

@Composable
private fun RateForm(vm: VideosViewModel, mine: Int, myComment: String) {
    val p = LocalPalette.current
    val rating by vm.rating.collectAsStateWithLifecycle()
    // Starts at the grade already given, as on the site; sending again changes it.
    var note by rememberSaveable(mine) { mutableIntStateOf(mine) }
    var text by rememberSaveable(myComment) { mutableStateOf(myComment) }
    Column(Modifier.fillMaxWidth().layer(Level.Card).padding(Space.xs)) {
        Row {
            (1..5).forEach { i ->
                IconAction(if (i <= note) Icons.Rounded.Star else Icons.Rounded.StarOutline, "$i of 5", { note = i }, tint = if (i <= note) p.recent else p.textSecondary)
            }
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            CompactField(text, { text = it.take(150) }, "Comment", Modifier.weight(1f).padding(Space.xs))
            // The site takes 150 characters.
            if (text.length > 120) Text("${text.length}/150", style = MaterialTheme.typography.labelSmall, color = p.textSecondary)
            IconAction(Icons.AutoMirrored.Rounded.Send, "Rate", {
                vm.rate(note, text.trim())
            }, tint = p.accentInk, enabled = note > 0 && !rating)
        }
    }
}
