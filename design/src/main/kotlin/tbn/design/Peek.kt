package tbn.design

import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.indication
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.PressInteraction
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.ripple
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.draw.clip
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.media3.common.MediaItem
import androidx.media3.exoplayer.source.MediaSource
import androidx.media3.ui.compose.PlayerSurface
import androidx.media3.ui.compose.state.rememberPresentationState
import androidx.media3.ui.compose.SURFACE_TYPE_TEXTURE_VIEW
import coil3.compose.AsyncImage

/** The one press-and-hold preview: what a [peek] modifier hands over shows while the finger stays down. */
private val LocalPeek = staticCompositionLocalOf<MutableState<(@Composable () -> Unit)?>> { error("no peek host") }

/** Hosts the preview over [content]: a scrim and the preview, scaling in on press and out on release. */
@Composable
fun PeekHost(content: @Composable () -> Unit) {
    val peek = remember { mutableStateOf<(@Composable () -> Unit)?>(null) }
    val last = remember { arrayOfNulls<@Composable () -> Unit>(1) }
    peek.value?.let { last[0] = it }
    CompositionLocalProvider(LocalPeek provides peek) {
        Box(Modifier.fillMaxSize()) {
            content()
            AnimatedVisibility(peek.value != null, enter = fadeIn(motion(160)), exit = fadeOut(motion(140))) {
                Box(Modifier.fillMaxSize().background(LocalPalette.current.scrim.copy(alpha = 0.55f)), contentAlignment = Alignment.Center) {
                    AnimatedVisibility(peek.value != null, enter = scaleIn(motion(), 0.88f), exit = scaleOut(motion(140), 0.94f)) {
                        Box(Modifier.padding(Space.xl).widthIn(max = ReadableWidth)) { last[0]?.invoke() }
                    }
                }
            }
        }
    }
}

/** A tap runs [onClick]; pressing and holding shows [preview] until release. Nothing is sent anywhere by a preview. */
@Composable
fun Modifier.peek(onClick: () -> Unit = {}, preview: @Composable () -> Unit): Modifier {
    val host = LocalPeek.current
    val haptic = LocalHapticFeedback.current
    val click by rememberUpdatedState(onClick)
    val shown by rememberUpdatedState(preview)
    // A ripple like every row and tile: the press is reported to the indication by hand.
    val interaction = remember { MutableInteractionSource() }
    return indication(interaction, ripple()).pointerInput(Unit) {
        detectTapGestures(
            onTap = { click() },
            onLongPress = {
                haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                host.value = { shown() }
            },
            onPress = { at ->
                val press = PressInteraction.Press(at)
                interaction.emit(press)
                // Also when the item goes mid-press (the list scrolled it away): the preview never stays behind.
                var released = false
                try {
                    released = tryAwaitRelease()
                } finally {
                    host.value = null
                    interaction.tryEmit(if (released) PressInteraction.Release(press) else PressInteraction.Cancel(press))
                }
            },
        )
    }
}

/**
 * A photo, or a video playing muted, in its own proportions (the thumbnail's until the video reports its size; the frame
 * eases between them), as large as [maxHeightFraction] of the space allows. Discreet mode holds here too: the mosaic, no video.
 */
@Composable
fun PeekMedia(url: String, video: Boolean, sources: MediaSource.Factory, maxHeightFraction: Float = 0.85f, resolveVideo: suspend () -> String) {
    // A photo shows once its whole medium copy is in (from memory, as a rule), at its own proportions from the first frame: the thumbnail
    // is cut square, and a frame resized under the picture jumped. A video shows at once on its thumbnail.
    var ratio by remember { mutableFloatStateOf(0f) }
    var visible by remember { mutableStateOf(video) }
    val shown = remember { Animatable(0.8f) }
    LaunchedEffect(ratio) {
        if (ratio > 0f) if (visible) shown.animateTo(ratio, motion()) else {
            shown.snapTo(ratio)
            visible = true
        }
    }
    var source by remember { mutableStateOf<String?>(null) }
    val plays = video && !LocalUiPrefs.current.discreet.on
    if (plays) LaunchedEffect(url) { attempt({}) { source = resolveVideo() } }
    val s = source
    val player = if (s == null) null else rememberPlayer(s, sources, muted = true) { MediaItem.fromUri(s) }
    val presentation = player?.let { rememberPresentationState(it) }
    presentation?.videoSizeDp?.let { if (it.width > 0f && it.height > 0f) ratio = it.width / it.height }
    BoxWithConstraints(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
        val r = shown.value
        val height = minOf(maxWidth / r, maxHeight * maxHeightFraction)
        Box(
            Modifier.size(height * r, height).graphicsLayer { alpha = if (visible) 1f else 0f }.clip(CardShape).background(LocalPalette.current.media),
            contentAlignment = Alignment.Center,
        ) {
            // A photo: the whole medium copy (in memory from the carousel) at once, the large one over it when in.
            if (!video) AsyncImage(
                peopleImage(photoFile(url, "medium")), null, Modifier.fillMaxSize(), contentScale = ContentScale.Fit,
                onSuccess = { r -> r.painter.intrinsicSize.let { if (it.width > 0f && it.height > 0f) ratio = it.width / it.height } },
            )
            AsyncImage(
                peopleImage(if (video) url else photoFile(url, "large")), null, Modifier.fillMaxSize(), contentScale = ContentScale.Fit,
                onSuccess = { r -> r.painter.intrinsicSize.let { if (it.width > 0f && it.height > 0f && player == null) ratio = it.width / it.height } },
            )
            if (player != null) PlayerSurface(player, Modifier.fillMaxSize(), SURFACE_TYPE_TEXTURE_VIEW)
            else if (plays) Progress(color = LocalPalette.current.onMedia)
        }
    }
}