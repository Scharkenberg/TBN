package tbn.design

import android.util.Rational
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.media3.common.Player
import androidx.media3.common.VideoSize

/**
 * Picture-in-picture: the video on screen that may shrink into a window when the user leaves the app, and whether the
 * app is in that window now. The activity reads [player], [playing] and [aspect] to set its PiP parameters; videos read
 * [inPip] to show nothing but the picture.
 */
class PipState {
    var player by mutableStateOf<Player?>(null)
    var playing by mutableStateOf(false)
    var aspect by mutableStateOf(Rational(16, 9))
    var inPip by mutableStateOf(false)
}

val LocalPip = staticCompositionLocalOf { PipState() }

/** Offers [player] for picture-in-picture while it is composed; the last one offered wins. */
@Composable
fun PipCandidate(player: Player) {
    val pip = LocalPip.current
    DisposableEffect(player) {
        fun aspectOf(v: VideoSize) {
            // The platform takes ratios between 1:2.39 and 2.39:1.
            if (v.width > 0 && v.height > 0) pip.aspect = Rational(v.width, v.height).let {
                when {
                    it.toFloat() > 2.39f -> Rational(239, 100)
                    it.toFloat() < 1 / 2.39f -> Rational(100, 239)
                    else -> it
                }
            }
        }
        val l = object : Player.Listener {
            override fun onIsPlayingChanged(isPlaying: Boolean) {
                if (pip.player === player) pip.playing = isPlaying
            }

            override fun onVideoSizeChanged(videoSize: VideoSize) {
                if (pip.player === player) aspectOf(videoSize)
            }
        }
        pip.player = player
        pip.playing = player.isPlaying
        aspectOf(player.videoSize)
        player.addListener(l)
        onDispose {
            player.removeListener(l)
            if (pip.player === player) {
                pip.player = null
                pip.playing = false
            }
        }
    }
}
