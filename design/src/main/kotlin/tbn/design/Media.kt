package tbn.design

import android.os.Build
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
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
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.SecureFlagPolicy
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.MediaSource
import androidx.media3.ui.compose.PlayerSurface
import androidx.media3.ui.compose.SURFACE_TYPE_SURFACE_VIEW
import androidx.media3.ui.compose.SURFACE_TYPE_TEXTURE_VIEW
import androidx.media3.ui.compose.modifiers.resizeWithContentScale
import androidx.media3.ui.compose.state.rememberPresentationState
import coil3.compose.AsyncImage
import coil3.request.CachePolicy
import coil3.request.ImageRequest
import coil3.size.Size
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import tbn.core.friendly

/** Pauses in the background and takes audio focus; video players keep the screen on while playing. */
@Composable
fun rememberPlayer(key: Any, factory: MediaSource.Factory, video: Boolean = true, item: () -> MediaItem): ExoPlayer {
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
                if (video) view.keepScreenOn = isPlaying
            }
        }
        player.addListener(listener)
        onDispose {
            if (video) view.keepScreenOn = false
            player.removeListener(listener)
            player.release()
        }
    }
    LifecycleEventEffect(Lifecycle.Event.ON_STOP) { player.pause() }
    return player
}

/** Position and duration; polled only while playing. */
@Composable
fun rememberProgress(player: Player): Pair<Long, Long> {
    fun duration() = player.duration.coerceAtLeast(0)
    var position by remember { mutableLongStateOf(player.currentPosition) }
    var duration by remember { mutableLongStateOf(duration()) }
    var playing by remember { mutableStateOf(player.isPlaying) }
    DisposableEffect(player) {
        val l = object : Player.Listener {
            override fun onIsPlayingChanged(isPlaying: Boolean) {
                playing = isPlaying
                position = player.currentPosition
            }

            override fun onPlaybackStateChanged(state: Int) {
                duration = duration()
                position = player.currentPosition
            }
        }
        player.addListener(l)
        onDispose { player.removeListener(l) }
    }
    LaunchedEffect(playing) {
        while (playing) {
            position = player.currentPosition
            duration = duration()
            delay(500)
        }
    }
    return position to duration
}

@Composable
fun VideoView(player: ExoPlayer, modifier: Modifier = Modifier, fullscreen: Boolean = false, onFullscreen: (() -> Unit)? = null) {
    val p = LocalPalette.current
    val presentation = rememberPresentationState(player)
    var controls by remember { mutableStateOf(true) }
    var playing by remember { mutableStateOf(player.isPlaying || player.playWhenReady) }
    var error by remember { mutableStateOf<String?>(null) }
    var seeking by remember { mutableStateOf<Float?>(null) }
    DisposableEffect(player) {
        val l = object : Player.Listener {
            override fun onIsPlayingChanged(isPlaying: Boolean) {
                playing = isPlaying || (player.playWhenReady && player.playbackState == Player.STATE_BUFFERING)
            }

            override fun onPlaybackStateChanged(state: Int) {
                if (state == Player.STATE_ENDED) controls = true
            }

            override fun onPlayerError(e: PlaybackException) {
                error = e.friendly()
                playing = false
                controls = true
            }
        }
        player.addListener(l)
        onDispose { player.removeListener(l) }
    }
    // A new TextureView stays black until the next frame; seek in place.
    LaunchedEffect(player) { if (player.playbackState == Player.STATE_READY && !player.playWhenReady) player.seekTo(player.currentPosition) }
    LaunchedEffect(controls, playing, seeking) {
        if (controls && playing && seeking == null) {
            delay(3000)
            controls = false
        }
    }
    Box(modifier.clipToBounds().clickable(remember { MutableInteractionSource() }, null) { controls = !controls }, contentAlignment = Alignment.Center) {
        // TextureView on API 24-25 only: there SurfaceView ignores clipping.
        PlayerSurface(
            player, Modifier.resizeWithContentScale(ContentScale.Fit, presentation.videoSizeDp),
            surfaceType = if (Build.VERSION.SDK_INT >= 26) SURFACE_TYPE_SURFACE_VIEW else SURFACE_TYPE_TEXTURE_VIEW,
        )
        AnimatedVisibility(controls, Modifier.fillMaxSize(), enter = fadeIn(), exit = fadeOut()) {
            Box(Modifier.fillMaxSize().background(p.scrim.copy(alpha = 0.35f))) {
                Icon(
                    if (playing) Icons.Rounded.Pause else Icons.Rounded.PlayArrow, if (playing) "Pause" else "Play",
                    Modifier.align(Alignment.Center).size(56.dp).background(p.scrim, CircleShape).clickable {
                        error = null
                        if (player.playbackState == Player.STATE_IDLE) player.prepare()
                        if (player.playbackState == Player.STATE_ENDED) player.seekTo(0)
                        player.playWhenReady = !playing
                        playing = !playing
                    }.padding(10.dp),
                    tint = p.onMedia,
                )
                error?.let { Text(it, Modifier.align(Alignment.TopCenter).padding(Space.lg), color = p.onMedia, style = MaterialTheme.typography.bodySmall) }
                val (position, duration) = rememberProgress(player)
                Row(Modifier.align(Alignment.BottomCenter).fillMaxWidth().padding(horizontal = 10.dp, vertical = Space.xs), verticalAlignment = Alignment.CenterVertically) {
                    Text(formatTime(seeking?.toLong() ?: position), style = MaterialTheme.typography.labelSmall, color = p.onMedia)
                    Slider(
                        seeking ?: position.toFloat(), { seeking = it }, Modifier.weight(1f).padding(horizontal = Space.md),
                        valueRange = 0f..duration.coerceAtLeast(1).toFloat(),
                        onValueChangeFinished = {
                            seeking?.let { player.seekTo(it.toLong()) }
                            seeking = null
                        },
                        colors = SliderDefaults.colors(thumbColor = p.onMedia, activeTrackColor = p.accent, inactiveTrackColor = p.onMedia.copy(alpha = 0.3f)),
                    )
                    Text(formatTime(duration), style = MaterialTheme.typography.labelSmall, color = p.onMedia)
                    if (onFullscreen != null) IconAction(
                        if (fullscreen) Icons.Rounded.FullscreenExit else Icons.Rounded.Fullscreen, if (fullscreen) "Exit full screen" else "Full screen",
                        onFullscreen, tint = p.onMedia,
                    )
                }
            }
        }
    }
}

class MediaPage(val url: String, val video: Boolean)

/** [cache] false keeps view-once media out of every cache and off screenshots; [onShown] fires once a page is visible. */
@Composable
fun MediaViewer(
    pages: List<MediaPage>,
    start: Int,
    mediaSources: (Boolean) -> MediaSource.Factory,
    onDismiss: () -> Unit,
    cache: Boolean = true,
    onShown: () -> Unit = {},
    resolveVideo: suspend (Int) -> String = { pages[it].url },
) {
    val p = LocalPalette.current
    val secure = if (cache) SecureFlagPolicy.Inherit else SecureFlagPolicy.SecureOn
    Dialog(onDismiss, DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false, securePolicy = secure)) {
        val pager = rememberPagerState(start) { pages.size }
        var zoomed by remember { mutableStateOf(false) }
        Box(Modifier.fillMaxSize().background(p.media)) {
            HorizontalPager(pager, Modifier.fillMaxSize(), userScrollEnabled = !zoomed, beyondViewportPageCount = 1) { i ->
                val page = pages[i]
                val label = if (pages.size > 1) "${if (page.video) "Video" else "Photo"} ${i + 1} of ${pages.size}" else null
                if (page.video) {
                    // Resolved only once settled: neighbours are not requested from the site.
                    if (pager.settledPage == i) VideoPage(i, resolveVideo, mediaSources(cache), onShown)
                } else ZoomableImage(page.url, cache, label, onShown, onZoom = { zoomed = it })
            }
            if (pages.size > 1) Text(
                "${pager.currentPage + 1} / ${pages.size}",
                Modifier.align(Alignment.TopCenter).statusBarsPadding().padding(top = Space.row),
                color = p.onMedia, style = MaterialTheme.typography.labelLarge,
            )
            IconAction(Icons.Rounded.Close, "Close", onDismiss, Modifier.align(Alignment.TopEnd).statusBarsPadding().padding(Space.xs), tint = p.onMedia)
        }
    }
}

@Composable
private fun VideoPage(i: Int, resolve: suspend (Int) -> String, sources: MediaSource.Factory, onShown: () -> Unit) {
    val p = LocalPalette.current
    var url by remember { mutableStateOf<String?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    var attempt by remember { mutableIntStateOf(0) }
    LaunchedEffect(i, attempt) {
        error = null
        url = try {
            resolve(i)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            error = e.friendly()
            null
        }
    }
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        val u = url
        when {
            u != null -> {
                // Cache key is the path; the signature changes per request.
                val player = rememberPlayer(u, sources) { MediaItem.Builder().setUri(u).setCustomCacheKey(u.substringBefore('?')).build() }
                DisposableEffect(player) {
                    val l = object : Player.Listener {
                        override fun onRenderedFirstFrame() = onShown()
                    }
                    player.addListener(l)
                    onDispose { player.removeListener(l) }
                }
                VideoView(player, Modifier.fillMaxSize().navigationBarsPadding())
            }
            error != null -> Box(Modifier.background(p.surface3, CardShape)) { ErrorState(error!!, { attempt++ }) }
            else -> Progress(color = p.onMedia)
        }
    }
}

@Composable
private fun ZoomableImage(url: String, cache: Boolean, label: String?, onShown: () -> Unit, onZoom: (Boolean) -> Unit) {
    val p = LocalPalette.current
    var scale by remember { mutableFloatStateOf(1f) }
    var offset by remember { mutableStateOf(Offset.Zero) }
    var box by remember { mutableStateOf(IntSize.Zero) }
    var state by remember { mutableIntStateOf(0) } // 0 loading, 1 shown, 2 failed
    fun clamp(o: Offset): Offset {
        val maxX = box.width * (scale - 1) / 2
        val maxY = box.height * (scale - 1) / 2
        return Offset(o.x.coerceIn(-maxX, maxX), o.y.coerceIn(-maxY, maxY))
    }
    val transform = rememberTransformableState { zoom, pan, _ ->
        scale = (scale * zoom).coerceIn(1f, 5f)
        offset = if (scale == 1f) Offset.Zero else clamp(offset + pan)
        onZoom(scale > 1f)
    }
    Box(Modifier.fillMaxSize().onSizeChanged { box = it }, contentAlignment = Alignment.Center) {
        AsyncImage(
            ImageRequest.Builder(LocalContext.current).data(url).size(Size.ORIGINAL).apply {
                if (!cache) diskCachePolicy(CachePolicy.DISABLED).memoryCachePolicy(CachePolicy.DISABLED)
            }.build(),
            label ?: "Photo",
            Modifier
                .fillMaxSize()
                .pointerInput(Unit) {
                    detectTapGestures(onDoubleTap = {
                        scale = if (scale > 1f) 1f else 2.5f
                        offset = Offset.Zero
                        onZoom(scale > 1f)
                    })
                }
                .transformable(transform, canPan = { scale > 1f })
                .graphicsLayer {
                    scaleX = scale
                    scaleY = scale
                    translationX = offset.x
                    translationY = offset.y
                },
            contentScale = ContentScale.Fit,
            onSuccess = {
                state = 1
                onShown()
            },
            onError = { state = 2 },
        )
        when (state) {
            0 -> Progress(color = p.onMedia)
            2 -> Text("Failed", color = p.onMedia, style = MaterialTheme.typography.bodyMedium)
        }
    }
}