package tbn.design

import android.content.Context
import android.os.Build
import androidx.compose.animation.*
import androidx.compose.animation.core.animate
import androidx.compose.foundation.*
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.gestures.rememberTransformableState
import androidx.compose.foundation.gestures.transformable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.unit.*
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.DialogWindowProvider
import androidx.compose.ui.window.SecureFlagPolicy
import androidx.core.view.WindowCompat
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.Lifecycle
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.exoplayer.DefaultLoadControl
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.MediaSource
import androidx.media3.ui.compose.modifiers.resizeWithContentScale
import androidx.media3.ui.compose.PlayerSurface
import androidx.media3.ui.compose.state.rememberPresentationState
import androidx.media3.ui.compose.SURFACE_TYPE_SURFACE_VIEW
import androidx.media3.ui.compose.SURFACE_TYPE_TEXTURE_VIEW
import coil3.compose.AsyncImage
import coil3.compose.AsyncImagePainter
import coil3.request.CachePolicy
import coil3.request.ImageRequest
import kotlin.math.abs
import kotlin.math.sign
import kotlinx.coroutines.delay
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import tbn.core.friendly

/**
 * A [muted] one neither plays sound nor takes the audio focus from what else is playing. A decoder that does not start gives way to the next:
 * an iPhone's Dolby Vision video also plays as plain HEVC.
 */
internal fun newPlayer(context: Context, muted: Boolean): ExoPlayer = ExoPlayer.Builder(context, DefaultRenderersFactory(context).setEnableDecoderFallback(true))
    .setLoadControl(DefaultLoadControl.Builder().setBufferDurationsMs(5_000, 15_000, 1_000, 2_000).build())
    .setAudioAttributes(AudioAttributes.Builder().setUsage(C.USAGE_MEDIA).setContentType(C.AUDIO_CONTENT_TYPE_MOVIE).build(), !muted)
    .setHandleAudioBecomingNoisy(true)
    .build().apply { if (muted) volume = 0f }

/**
 * Pauses in the background and takes audio focus; video players keep the screen on while playing.
 * Built after the first frame (not inside a push transition) and null until then; buffers 15 s ahead at most.
 */
@Composable
fun rememberPlayer(key: Any, factory: MediaSource.Factory, video: Boolean = true, autoplay: Boolean = true, item: () -> MediaItem): ExoPlayer? {
    val context = LocalContext.current
    var built by remember(key) { mutableStateOf<ExoPlayer?>(null) }
    LaunchedEffect(key) {
        withFrameNanos {}
        built = newPlayer(context, muted = false).apply {
            setMediaSource(factory.createMediaSource(item()))
            playWhenReady = autoplay
            prepare()
        }
    }
    val player = built ?: return null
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

/** [events] hears [player] while this is composed. */
@Composable
fun PlayerEvents(player: Player, events: () -> Player.Listener) = DisposableEffect(player) {
    val l = events()
    player.addListener(l)
    onDispose { player.removeListener(l) }
}

/** Position and duration; polled only while playing. */
@Composable
fun rememberProgress(player: Player): Pair<Long, Long> {
    fun duration() = player.duration.coerceAtLeast(0)
    var position by remember { mutableLongStateOf(player.currentPosition) }
    var duration by remember { mutableLongStateOf(duration()) }
    var playing by remember { mutableStateOf(player.isPlaying) }
    PlayerEvents(player) { object : Player.Listener {
        override fun onIsPlayingChanged(isPlaying: Boolean) {
            playing = isPlaying
            position = player.currentPosition
        }

        override fun onPlaybackStateChanged(state: Int) {
            duration = duration()
            position = player.currentPosition
        }
    } }
    LaunchedEffect(playing) {
        while (playing) {
            position = player.currentPosition
            duration = duration()
            delay(500)
        }
    }
    return position to duration
}

/** A video's thumbnail ([preview], in memory as a rule) in its place until the first frame is there; [waiting]: with the spinner. Opaque: the
 * surface behind it takes the video's shape only with that frame. */
@Composable
fun VideoCover(preview: String, waiting: Boolean = true) = Box(Modifier.fillMaxSize().background(LocalPalette.current.media), contentAlignment = Alignment.Center) {
    if (preview.isNotEmpty()) AsyncImage(peopleImage(preview), null, Modifier.fillMaxSize(), contentScale = ContentScale.Fit)
    if (waiting) Progress(color = LocalPalette.current.onMedia)
}

@Composable
fun VideoView(player: ExoPlayer, preview: String, modifier: Modifier = Modifier, fullscreen: Boolean = false, pip: Boolean = true, onFullscreen: (() -> Unit)? = null) {
    val p = LocalPalette.current
    // Any video may go picture-in-picture when the user leaves the app (not view-once media: [pip] false).
    if (pip) PipCandidate(player)
    val inPip = LocalPip.current.inPip
    val presentation = rememberPresentationState(player)
    var controls by remember { mutableStateOf(true) }
    var playing by remember { mutableStateOf(player.isPlaying || player.playWhenReady) }
    var buffering by remember { mutableStateOf(player.playbackState == Player.STATE_BUFFERING) }
    var error by remember { mutableStateOf<String?>(null) }
    var seeking by remember { mutableStateOf<Float?>(null) }
    PlayerEvents(player) { object : Player.Listener {
        override fun onIsPlayingChanged(isPlaying: Boolean) {
            playing = isPlaying || (player.playWhenReady && player.playbackState == Player.STATE_BUFFERING)
        }

        override fun onPlaybackStateChanged(state: Int) {
            buffering = state == Player.STATE_BUFFERING
            if (state == Player.STATE_ENDED) controls = true
        }

        override fun onPlayerError(e: PlaybackException) {
            // The player wraps its causes; 4000 to 4999 are the decoders'.
            error = if (e.errorCode in 4000..4999) "This phone can't play this video" else (e.cause ?: e).friendly()
            playing = false
            controls = true
        }
    } }
    // A surface new or of another size may stay black until the next frame; seek in place.
    LaunchedEffect(player, fullscreen) { if (player.playbackState == Player.STATE_READY && !player.playWhenReady) player.seekTo(player.currentPosition) }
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
        if (presentation.coverSurface) VideoCover(preview, waiting = false)
        // Around the pause button while that shows.
        if (buffering && (playing || presentation.coverSurface)) Progress(Modifier.size(68.dp), color = p.onMedia)
        AnimatedVisibility(controls && !inPip, Modifier.fillMaxSize(), enter = fadeIn(motion(120)), exit = fadeOut(motion(120))) {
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
                    TbnSlider(
                        listOf(seeking ?: position.toFloat()), { seeking = it[0] }, 0f..duration.coerceAtLeast(1).toFloat(), Modifier.weight(1f).padding(horizontal = Space.md),
                        onDone = {
                            seeking?.let { player.seekTo(it.toLong()) }
                            seeking = null
                        },
                        inactive = p.onMedia.copy(alpha = 0.3f), thumbFill = p.onMedia,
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

/** The one mark of a video on its picture: small on a tile, 44 dp on a large one. */
@Composable
fun PlayMark(modifier: Modifier = Modifier, size: Dp = 28.dp, description: String? = null) = Icon(
    Icons.Rounded.PlayArrow, description, modifier.size(size).background(LocalPalette.current.scrim, CircleShape).padding(size / 5), tint = LocalPalette.current.onMedia,
)

/** [preview]: a smaller copy already at hand (the thumbnail), shown until [url] has loaded. An empty [url] is asked for as the page shows. */
class MediaPage(val url: String, val video: Boolean, val preview: String = "")

/**
 * Another file of a public photo by [name]: its signed link is good for each of them. The lists give thumbnails cut square;
 * "medium" (about 400 px) and "large" (up to 1400) are the whole picture. Every other link stays as it is: for profile
 * pictures, private and chat photos the site answers another name with a stand-in, not an error.
 */
fun photoFile(url: String, name: String): String {
    val path = url.substringBefore('?')
    return if ("/public-photo/" in path) path.substringBeforeLast('/') + "/$name.webp" + url.drop(path.length) else url
}

/** A site photo, sharp: the medium copy at once, the large one in its place when in (the same picture, so nothing jumps). [onSuccess]: the first of them. */
@Composable
fun SitePhoto(url: String, description: String?, modifier: Modifier, contentScale: ContentScale, onSuccess: ((AsyncImagePainter.State.Success) -> Unit)? = null) = Box(modifier) {
    val medium = photoFile(url, "medium")
    val large = photoFile(url, "large")
    val both = large != medium && !LocalUiPrefs.current.discreet.on
    // By path: a link signed anew is the same photo.
    var sharp by remember(large.substringBefore('?'), both) { mutableStateOf(false) }
    if (!sharp) AsyncImage(peopleImage(medium), description, Modifier.fillMaxSize(), contentScale = contentScale, onSuccess = onSuccess)
    if (both) AsyncImage(
        peopleImage(large), description.takeIf { sharp }, Modifier.fillMaxSize(), contentScale = contentScale,
        onSuccess = {
            if (!sharp) onSuccess?.invoke(it)
            sharp = true
        },
        onError = { sharp = false },
    )
}

/**
 * A gallery page: the whole photo at full size, held by its medium copy, never by the square thumbnail (the swap from a cut
 * picture to the whole one jumped). [large]: the gallery's own link, for private photos.
 */
fun galleryPage(thumb: String, video: Boolean, large: String? = null) =
    if (video) MediaPage(thumb, true, preview = thumb) else MediaPage(large ?: photoFile(thumb, "large"), false, preview = photoFile(thumb, "medium"))

/**
 * [cache] false keeps view-once media out of every cache and off screenshots; [onShown] fires once a page is visible.
 * [resolve]: the file of a video, or of a photo that came without its url. [saveUrl] gives the largest variant the site offers for a page, which is what Save downloads.
 */
@Composable
fun MediaViewer(
    pages: List<MediaPage>,
    start: Int,
    mediaSources: (Boolean) -> MediaSource.Factory,
    onDismiss: () -> Unit,
    cache: Boolean = true,
    onShown: () -> Unit = {},
    resolve: suspend (Int) -> String = { pages[it].url },
    saveUrl: suspend (Int) -> String = { if (pages[it].video) resolve(it) else pages[it].url.ifEmpty { resolve(it) } },
) {
    val p = LocalPalette.current
    val secure = if (cache) SecureFlagPolicy.Inherit else SecureFlagPolicy.SecureOn
    Dialog(onDismiss, DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false, securePolicy = secure)) {
        DialogWindowEffects()
        val pager = rememberPagerState(start) { pages.size }
        var notice by remember { mutableStateOf<String?>(null) }
        val save = rememberSaveMedia { notice = it }
        var zoomed by remember { mutableStateOf(false) }
        // Thrown away up or down: the page follows the finger, and what is behind comes through.
        var pull by remember { mutableFloatStateOf(0f) }
        var settling by remember { mutableStateOf<Job?>(null) }
        var height by remember { mutableIntStateOf(1) }
        val fling = with(LocalDensity.current) { 900.dp.toPx() }
        // Photos swiped back to are not asked for again.
        val links = remember { HashMap<Int, String>() }
        // Its own window: dark bars with light icons over the media colour; nothing is drawn under them.
        val view = LocalView.current
        SideEffect {
            val window = ((view as? DialogWindowProvider) ?: (view.parent as? DialogWindowProvider))?.window ?: return@SideEffect
            @Suppress("DEPRECATION")
            if (Build.VERSION.SDK_INT < 29) window.navigationBarColor = p.media.toArgb()
            WindowCompat.getInsetsController(window, view).run {
                isAppearanceLightStatusBars = false
                isAppearanceLightNavigationBars = false
            }
        }
        Box(
            Modifier.fillMaxSize().onSizeChanged { height = it.height }
                .drawBehind { drawRect(p.media, alpha = 1f - (abs(pull) * 1.6f / height).coerceAtMost(1f)) }
                .draggable(
                    rememberDraggableState { pull += it }, Orientation.Vertical, enabled = !zoomed,
                    // Caught again on its way.
                    onDragStarted = { settling?.cancel() },
                    onDragStopped = { speed ->
                        val way = pull.sign
                        settling = launch {
                            if (speed * way > fling || abs(pull) > height / 6 && speed * way > -fling) {
                                animate(pull, way * height, animationSpec = motion(160)) { v, _ -> pull = v }
                                onDismiss()
                            } else animate(pull, 0f, animationSpec = pop()) { v, _ -> pull = v }
                        }
                    },
                )
                .safeDrawingPadding(),
        ) {
            HorizontalPager(pager, Modifier.fillMaxSize().graphicsLayer { translationY = pull }, userScrollEnabled = !zoomed, beyondViewportPageCount = 0) { i ->
                val page = pages[i]
                val label = if (pages.size > 1) "${if (page.video) "Video" else "Photo"} ${i + 1} of ${pages.size}" else null
                if (page.video) {
                    // Resolved only once settled: neighbours are not requested from the site.
                    if (pager.settledPage == i) VideoPage(i, page.preview, resolve, mediaSources(cache), cache, onShown) else VideoCover(page.preview)
                } else ZoomableImage({ page.url.ifEmpty { links.getOrPut(i) { resolve(i) } } }, page.preview, cache, label, onShown, onZoom = { zoomed = it })
            }
            if (pages.size > 1) Text(
                "${pager.currentPage + 1}/${pages.size}",
                Modifier.align(Alignment.TopCenter).padding(top = Space.row),
                color = p.onMedia, style = MaterialTheme.typography.labelLarge,
            )
            Row(Modifier.align(Alignment.TopEnd).padding(Space.xs)) {
                val i = pager.currentPage
                IconAction(Icons.Rounded.Download, "Save to gallery", {
                    save(if (pages[i].video) MediaKind.Video else MediaKind.Image) { saveUrl(i) }
                }, tint = p.onMedia)
                IconAction(Icons.Rounded.Close, "Close", onDismiss, tint = p.onMedia)
            }
            // The viewer is its own window, so it carries its own notice line: under the buttons, clear of a video's controls.
            if (notice != null || save.busy) Box(Modifier.align(Alignment.TopCenter).padding(start = Space.lg, top = 56.dp, end = Space.lg).widthIn(max = 360.dp).clip(CardShape).bar(hairlineBottom = false)) {
                Notice(notice, save) { notice = null }
            }
        }
    }
}

@Composable
private fun VideoPage(i: Int, preview: String, resolve: suspend (Int) -> String, sources: MediaSource.Factory, cache: Boolean, onShown: () -> Unit) {
    val p = LocalPalette.current
    var url by remember { mutableStateOf<String?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    var tries by remember { mutableIntStateOf(0) }
    LaunchedEffect(i, tries) {
        error = null
        attempt({ error = it }) { url = resolve(i) }
    }
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        val u = url
        when {
            u != null -> {
                // Cache key is the path; the signature changes per request.
                val player = rememberPlayer(u, sources) { MediaItem.Builder().setUri(u).setCustomCacheKey(u.substringBefore('?')).build() } ?: return@Box VideoCover(preview)
                PlayerEvents(player) { object : Player.Listener {
                    override fun onRenderedFirstFrame() = onShown()
                } }
                VideoView(player, preview, Modifier.fillMaxSize().navigationBarsPadding(), pip = cache)
            }
            error != null -> Box(Modifier.background(p.surface3, CardShape)) { ErrorState(error!!, { tries++ }) }
            else -> VideoCover(preview)
        }
    }
}

private enum class Load { Loading, Shown, Failed }

@Composable
private fun ZoomableImage(resolve: suspend () -> String, preview: String, cache: Boolean, label: String?, onShown: () -> Unit, onZoom: (Boolean) -> Unit) {
    val p = LocalPalette.current
    var scale by remember { mutableFloatStateOf(1f) }
    var offset by remember { mutableStateOf(Offset.Zero) }
    var box by remember { mutableStateOf(IntSize.Zero) }
    var tries by remember { mutableIntStateOf(0) }
    var state by remember(tries) { mutableStateOf(Load.Loading) }
    var error by remember { mutableStateOf("") }
    var url by remember { mutableStateOf("") }
    LaunchedEffect(tries) {
        attempt({
            error = it
            state = Load.Failed
        }) { url = resolve() }
    }
    fun clamp(o: Offset): Offset {
        val maxX = box.width * (scale - 1) / 2
        val maxY = box.height * (scale - 1) / 2
        return Offset(o.x.coerceIn(-maxX, maxX), o.y.coerceIn(-maxY, maxY))
    }
    // Zooms around the fingers: the point under the centroid stays put.
    val transform = rememberTransformableState { centroid: Offset, zoom: Float, pan: Offset, _: Float ->
        val next = (scale * zoom).coerceIn(1f, 5f)
        val c = centroid - Offset(box.width / 2f, box.height / 2f)
        val applied = next / scale
        scale = next
        offset = if (scale == 1f) Offset.Zero else clamp(offset * applied + c * (1 - applied) + pan)
        onZoom(scale > 1f)
    }
    Box(Modifier.fillMaxSize().onSizeChanged { box = it }, contentAlignment = Alignment.Center) {
        // The thumbnail (in memory already) holds the place until the full size is in: no spinner, no blank swap.
        if (preview.isNotEmpty() && state != Load.Shown) AsyncImage(peopleImage(preview), null, Modifier.fillMaxSize(), contentScale = ContentScale.Fit)
        // 1.5× the viewport: sharp into the zoom at about half the memory of twice; never the original size. No crossfade: it began
        // from nothing while the copy beneath went in the same frame, a dip on every first load; the full size simply
        // takes the copy's place, the same picture sharper.
        // Discreet mode holds here too, but for view-once media, which opens only this once.
        if (box != IntSize.Zero && url.isNotEmpty()) key(tries) { AsyncImage(
            if (cache && LocalUiPrefs.current.discreet.on) peopleImage(url) else ImageRequest.Builder(LocalContext.current).data(url).size(box.width * 3 / 2, box.height * 3 / 2).apply {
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
                state = Load.Shown
                onShown()
            },
            onError = {
                error = it.result.throwable.friendly()
                state = Load.Failed
            },
        ) }
        when (state) {
            Load.Loading -> if (preview.isEmpty()) Progress(color = p.onMedia)
            Load.Failed -> Box(Modifier.background(p.surface3, CardShape)) { ErrorState(error, { tries++ }) }
            Load.Shown -> {}
        }
    }
}
