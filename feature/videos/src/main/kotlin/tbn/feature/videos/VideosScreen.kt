package tbn.feature.videos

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
import androidx.compose.material3.CircularProgressIndicator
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
                items.isEmpty() && !searching -> Text("No videos", Modifier.align(Alignment.Center), color = p.textSecondary)
                items.isEmpty() -> CircularProgressIndicator(Modifier.align(Alignment.Center).size(28.dp), strokeWidth = 2.5.dp)
                else -> LazyVerticalGrid(
                    GridCells.Fixed(if (landscape) 6 else 3),
                    state = grid,
                    contentPadding = PaddingValues(start = 8.dp, end = 8.dp, top = 8.dp, bottom = 8.dp + LocalBottomInset.current),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    items(items, key = { it.uid }) { v -> VideoTile(v) { vm.play(v) } }
                    if (error != null) item(span = { GridItemSpan(maxLineSpan) }) { ErrorState(error!!, vm::more) }
                }
            }
        }
    }
    playing?.let { v ->
        BackHandler { vm.play(null) }
        PlayerScreen(vm, v, mediaSourceFactory, onOpenProfile)
    }
}

@Composable
private fun VideoTile(v: Video, onClick: () -> Unit) {
    val p = LocalPalette.current
    val interaction = remember { MutableInteractionSource() }
    Column(
        Modifier
            .pressScale(interaction)
            .clickable(interaction, null, onClick = onClick)
            .clearAndSetSemantics { contentDescription = "${v.title.ifEmpty { "Video" }}, ${v.duration}, by ${v.userName} ${v.userAge}" },
    ) {
        Box(Modifier.layer(Level.Card)) {
            AsyncImage(v.thumb, null, Modifier.fillMaxWidth().aspectRatio(0.72f).background(p.media), contentScale = ContentScale.Crop)
            Text(
                v.duration,
                Modifier.align(Alignment.BottomEnd).padding(4.dp).background(p.scrim, RoundedCornerShape(5.dp)).padding(horizontal = 4.dp),
                color = p.onMedia, style = MaterialTheme.typography.labelSmall,
            )
        }
        Text(
            v.title.ifEmpty { v.userName }, Modifier.padding(top = 4.dp, start = 2.dp, end = 2.dp),
            style = MaterialTheme.typography.labelMedium, maxLines = 2, overflow = TextOverflow.Ellipsis,
        )
        if (v.title.isNotEmpty()) Text(
            v.userName, Modifier.padding(horizontal = 2.dp),
            style = MaterialTheme.typography.labelSmall, color = p.textSecondary, maxLines = 1, overflow = TextOverflow.Ellipsis,
        )
    }
}

private val orders = listOf("dates" to "Newest", "notes" to "Top rated", "distance" to "Nearby")
private val visits = listOf("all" to "All", "not_visited" to "Unseen", "visited" to "Seen", "my_videos" to "Mine")

@Composable
private fun FilterBar(filter: VideoFilter, onSearch: (VideoFilter) -> Unit) {
    var keyword by remember(filter) { mutableStateOf(filter.keyword) }
    Column(Modifier.fillMaxWidth().glass().padding(horizontal = 10.dp, vertical = 6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        CompactField(
            keyword, { keyword = it }, "Search videos", Modifier.fillMaxWidth(), leading = Icons.Rounded.Search,
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
            keyboardActions = KeyboardActions(onSearch = { onSearch(filter.copy(keyword = keyword.trim())) }),
        )
        LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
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
    val p = LocalPalette.current
    HideNav()
    Column(Modifier.fillMaxSize().background(p.background).imePadding()) {
        TopBar(v.title.ifEmpty { v.userName }, { vm.play(null) }, subtitle = "${v.userName} · ${v.duration}", onTitleClick = { onOpenProfile(v.userUid) })
        Box(Modifier.fillMaxWidth().weight(1.2f).background(p.media), contentAlignment = Alignment.Center) {
            source?.let { Player(v.uuid, it, mediaSourceFactory) } ?: CircularProgressIndicator(Modifier.size(28.dp), strokeWidth = 2.5.dp, color = p.onMedia)
        }
        LazyColumn(Modifier.fillMaxWidth().weight(1f), contentPadding = PaddingValues(start = 12.dp, end = 12.dp, top = 12.dp, bottom = 12.dp + LocalBottomInset.current), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            item {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    NameAge(v.userName, v.userAge, Modifier.weight(1f).clickable { onOpenProfile(v.userUid) })
                    details?.let { Text(it.summary, style = MaterialTheme.typography.labelSmall, color = p.textSecondary) }
                }
            }
            item { RateForm(vm::rate) }
            details?.let { d ->
                item { Text(d.commentsTitle, style = MaterialTheme.typography.titleSmall, modifier = Modifier.padding(top = 4.dp)) }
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
    Row(Modifier.fillMaxWidth().layer(Level.Card).padding(start = 4.dp, end = 2.dp, top = 4.dp, bottom = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        (1..5).forEach { i ->
            IconAction(if (i <= note) Icons.Rounded.Star else Icons.Rounded.StarOutline, "Rate $i of 5", { note = i }, tint = if (i <= note) p.recent else p.textSecondary)
        }
        CompactField(text, { text = it.take(150) }, "Comment", Modifier.weight(1f).padding(horizontal = 4.dp))
        IconAction(Icons.AutoMirrored.Rounded.Send, "Send rating", { onRate(note, text.trim()); note = 0; text = "" }, tint = p.accent, enabled = note > 0)
    }
}

@Composable
private fun VideoComment(c: Comment) {
    val p = LocalPalette.current
    Row(Modifier.fillMaxWidth().padding(vertical = 2.dp)) {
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

@Composable
private fun Player(uuid: String, url: String, mediaSourceFactory: MediaSource.Factory) {
    val player = rememberPlayer(uuid, mediaSourceFactory) { MediaItem.Builder().setUri(url).setCustomCacheKey(uuid).build() }
    val presentation = rememberPresentationState(player)
    PlayerSurface(
        player,
        Modifier
            .resizeWithContentScale(ContentScale.Fit, presentation.videoSizeDp)
            .clickable { player.playWhenReady = !player.playWhenReady },
    )
}

/** Pauses when the app goes to the background, takes audio focus, keeps the screen on while playing. */
@Composable
private fun rememberPlayer(key: Any, factory: MediaSource.Factory, item: () -> MediaItem): ExoPlayer {
    val context = LocalContext.current
    val player = remember(key) {
        ExoPlayer.Builder(context).setMediaSourceFactory(factory)
            .setAudioAttributes(AudioAttributes.Builder().setUsage(C.USAGE_MEDIA).setContentType(C.AUDIO_CONTENT_TYPE_MOVIE).build(), true)
            .setHandleAudioBecomingNoisy(true)
            .build().apply {
                setMediaItem(item())
                playWhenReady = true
                prepare()
            }
    }
    val view = LocalView.current
    DisposableEffect(player) {
        val listener = object : Player.Listener {
            override fun onIsPlayingChanged(isPlaying: Boolean) {
                view.keepScreenOn = isPlaying
            }
        }
        player.addListener(listener)
        onDispose {
            view.keepScreenOn = false
            player.removeListener(listener)
            player.release()
        }
    }
    LifecycleEventEffect(Lifecycle.Event.ON_STOP) { player.pause() }
    return player
}
