package tbn.design

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.rememberTransformableState
import androidx.compose.foundation.gestures.transformable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Fullscreen
import androidx.compose.material.icons.rounded.FullscreenExit
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.MediaSource
import androidx.media3.ui.compose.PlayerSurface
import androidx.media3.ui.compose.SURFACE_TYPE_TEXTURE_VIEW
import androidx.compose.ui.draw.clipToBounds
import androidx.media3.ui.compose.modifiers.resizeWithContentScale
import androidx.media3.ui.compose.state.rememberPresentationState
import coil3.compose.AsyncImage
import coil3.request.CachePolicy
import coil3.request.ImageRequest
import kotlinx.coroutines.delay

/** Pauses when the app goes to the background, takes audio focus, keeps the screen on while playing. */
@Composable
fun rememberPlayer(key: Any, factory: MediaSource.Factory, autoplay: Boolean = true, item: () -> MediaItem): ExoPlayer {
    val context = LocalContext.current
    val player = remember(key) {
        ExoPlayer.Builder(context).setMediaSourceFactory(factory)
            .setAudioAttributes(AudioAttributes.Builder().setUsage(C.USAGE_MEDIA).setContentType(C.AUDIO_CONTENT_TYPE_MOVIE).build(), true)
            .setHandleAudioBecomingNoisy(true)
            .build().apply {
                setMediaItem(item())
                playWhenReady = autoplay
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

fun formatTime(ms: Long): String {
    val s = (ms / 1000).coerceAtLeast(0)
    return if (s >= 3600) "%d:%02d:%02d".format(s / 3600, s / 60 % 60, s % 60) else "%d:%02d".format(s / 60, s % 60)
}

/** Position and duration, polled only while playing. */
@Composable
fun rememberProgress(player: Player): Pair<Long, Long> {
    var position by remember { mutableLongStateOf(player.currentPosition) }
    var duration by remember { mutableLongStateOf(player.duration.coerceAtLeast(0)) }
    var playing by remember { mutableStateOf(player.isPlaying) }
    DisposableEffect(player) {
        val l = object : Player.Listener {
            override fun onIsPlayingChanged(isPlaying: Boolean) {
                playing = isPlaying
                position = player.currentPosition
            }

            override fun onPlaybackStateChanged(state: Int) {
                duration = player.duration.coerceAtLeast(0)
                position = player.currentPosition
            }
        }
        player.addListener(l)
        onDispose { player.removeListener(l) }
    }
    LaunchedEffect(playing) {
        while (playing) {
            position = player.currentPosition
            duration = player.duration.coerceAtLeast(0)
            delay(250)
        }
    }
    return position to duration
}

/** Video surface with tap-to-show controls: play/pause, seek bar, time, optional fullscreen toggle. */
@Composable
fun VideoView(player: ExoPlayer, modifier: Modifier = Modifier, fullscreen: Boolean = false, onFullscreen: (() -> Unit)? = null) {
    val p = LocalPalette.current
    val presentation = rememberPresentationState(player)
    var controls by remember { mutableStateOf(true) }
    var playing by remember { mutableStateOf(player.isPlaying || player.playWhenReady) }
    DisposableEffect(player) {
        val l = object : Player.Listener {
            override fun onIsPlayingChanged(isPlaying: Boolean) {
                playing = isPlaying || (player.playWhenReady && player.playbackState == Player.STATE_BUFFERING)
            }
        }
        player.addListener(l)
        onDispose { player.removeListener(l) }
    }
    val (position, duration) = rememberProgress(player)
    // A new TextureView (e.g. after switching to fullscreen) stays black until the next frame; seek in place to redraw a paused video.
    LaunchedEffect(player) { if (!player.isPlaying) player.seekTo(player.currentPosition) }
    var seeking by remember { mutableStateOf<Float?>(null) }
    LaunchedEffect(controls, playing) {
        if (controls && playing) {
            delay(3000)
            controls = false
        }
    }
    Box(modifier.clipToBounds().clickable(remember { MutableInteractionSource() }, null) { controls = !controls }, contentAlignment = Alignment.Center) {
        // TextureView: a SurfaceView is not clipped by its parent on older Android and covered the whole window on API 24.
        PlayerSurface(player, Modifier.resizeWithContentScale(ContentScale.Fit, presentation.videoSizeDp), surfaceType = SURFACE_TYPE_TEXTURE_VIEW)
        AnimatedVisibility(controls, Modifier.fillMaxSize(), enter = fadeIn(), exit = fadeOut()) {
            Box(Modifier.fillMaxSize().background(p.scrim.copy(alpha = 0.35f))) {
                Icon(
                    if (playing) Icons.Rounded.Pause else Icons.Rounded.PlayArrow, if (playing) "Pause" else "Play",
                    Modifier.align(Alignment.Center).size(56.dp).background(p.scrim, CircleShape).clickable {
                        if (player.playbackState == Player.STATE_ENDED) player.seekTo(0)
                        player.playWhenReady = !playing
                        playing = !playing
                    }.padding(10.dp),
                    tint = p.onMedia,
                )
                Row(Modifier.align(Alignment.BottomCenter).fillMaxWidth().padding(horizontal = 10.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(formatTime(seeking?.toLong() ?: position), style = MaterialTheme.typography.labelSmall, color = p.onMedia)
                    Slider(
                        seeking ?: position.toFloat(), { seeking = it }, Modifier.weight(1f).padding(horizontal = 8.dp),
                        valueRange = 0f..duration.coerceAtLeast(1).toFloat(),
                        onValueChangeFinished = { seeking?.let { player.seekTo(it.toLong()) }; seeking = null },
                        colors = SliderDefaults.colors(thumbColor = p.onMedia, activeTrackColor = p.accent, inactiveTrackColor = p.onMedia.copy(alpha = 0.3f)),
                    )
                    Text(formatTime(duration), style = MaterialTheme.typography.labelSmall, color = p.onMedia)
                    if (onFullscreen != null) IconAction(if (fullscreen) Icons.Rounded.FullscreenExit else Icons.Rounded.Fullscreen, if (fullscreen) "Exit fullscreen" else "Fullscreen", onFullscreen, tint = p.onMedia)
                }
            }
        }
    }
}

class MediaPage(val url: String, val video: Boolean)

/**
 * Fullscreen viewer: swipe between pages, pinch or double-tap to zoom photos, videos play inline.
 * [cache] false keeps view-once media out of every cache.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun MediaViewer(pages: List<MediaPage>, start: Int, mediaSources: (Boolean) -> MediaSource.Factory, onDismiss: () -> Unit, cache: Boolean = true, resolveVideo: suspend (Int) -> String = { pages[it].url }) {
    val p = LocalPalette.current
    Dialog(onDismiss, DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false)) {
        val pager = rememberPagerState(start) { pages.size }
        var zoomed by remember { mutableStateOf(false) }
        Box(Modifier.fillMaxSize().background(p.media)) {
            HorizontalPager(pager, Modifier.fillMaxSize(), userScrollEnabled = !zoomed, beyondViewportPageCount = 0) { i ->
                val page = pages[i]
                if (page.video) {
                    var url by remember { mutableStateOf<String?>(null) }
                    LaunchedEffect(i) { url = runCatching { resolveVideo(i) }.getOrNull() }
                    if (pager.currentPage == i) url?.let { u ->
                        // Signed URLs change per request; the cache key is the path so a replay hits the cache.
                        val player = rememberPlayer(u, mediaSources(cache)) { MediaItem.Builder().setUri(u).setCustomCacheKey(u.substringBefore('?')).build() }
                        VideoView(player, Modifier.fillMaxSize().navigationBarsPadding())
                    }
                } else ZoomableImage(page.url, cache, onZoom = { zoomed = it })
            }
            if (pages.size > 1) Text(
                "${pager.currentPage + 1}/${pages.size}",
                Modifier.align(Alignment.TopCenter).statusBarsPadding().padding(top = 14.dp),
                color = p.onMedia, style = MaterialTheme.typography.labelLarge,
            )
            IconAction(Icons.Rounded.Close, "Close", onDismiss, Modifier.align(Alignment.TopEnd).statusBarsPadding().padding(4.dp), tint = p.onMedia)
        }
    }
}

@Composable
private fun ZoomableImage(url: String, cache: Boolean, onZoom: (Boolean) -> Unit) {
    var scale by remember { mutableFloatStateOf(1f) }
    var offset by remember { mutableStateOf(Offset.Zero) }
    val state = rememberTransformableState { zoom, pan, _ ->
        scale = (scale * zoom).coerceIn(1f, 5f)
        offset = if (scale == 1f) Offset.Zero else offset + pan
        onZoom(scale > 1f)
    }
    AsyncImage(
        ImageRequest.Builder(LocalContext.current).data(url).apply {
            if (!cache) diskCachePolicy(CachePolicy.DISABLED).memoryCachePolicy(CachePolicy.DISABLED)
        }.build(),
        null,
        Modifier
            .fillMaxSize()
            .pointerInput(Unit) {
                detectTapGestures(onDoubleTap = {
                    scale = if (scale > 1f) 1f else 2.5f
                    offset = Offset.Zero
                    onZoom(scale > 1f)
                })
            }
            .transformable(state, canPan = { scale > 1f })
            .graphicsLayer {
                scaleX = scale
                scaleY = scale
                translationX = offset.x
                translationY = offset.y
            },
        contentScale = ContentScale.Fit,
    )
}
