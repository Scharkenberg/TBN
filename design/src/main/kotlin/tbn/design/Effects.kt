package tbn.design

import android.content.Context
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.ui.MotionDurationScale
import androidx.compose.ui.platform.compositionContext
import androidx.compose.ui.platform.createLifecycleAwareWindowRecomposer
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.window.DialogWindowProvider

/** The phone's own animation speed (its accessibility and developer settings); 0 when animations are off there. */
internal fun systemAnimationScale(context: Context) = Settings.Global.getFloat(context.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f)

/** The clock every Compose animation reads as it starts: with Effects off its length is 0, so it ends at once. */
private class EffectsClock(private val prefs: UiPrefs, context: Context) : MotionDurationScale {
    private val system = systemAnimationScale(context)
    override val scaleFactor get() = if (prefs.effects.on) system else 0f
}

/**
 * The content of an app window, on a clock that the Effects switch rules. It covers every animation in the window and in
 * the dialogs, sheets, menus and popups over it, the app's own and Material's (ripples, sheets, scrolls), without a check at
 * each. [LocalEffects] is only for what is no animation of Compose's: a pressed button's size, a pause, the map's camera.
 */
fun ComponentActivity.setAppContent(prefs: UiPrefs, content: @Composable () -> Unit) {
    window.decorView.run { compositionContext = createLifecycleAwareWindowRecomposer(EffectsClock(prefs, this@setAppContent), lifecycle) }
    setContent(content = content)
}

/** In a dialog: with Effects off its window comes and goes at once too; that fade is Android's, not Compose's. */
@Composable
internal fun DialogWindowEffects() {
    val effects = LocalEffects.current
    val view = LocalView.current
    if (!effects) SideEffect { ((view as? DialogWindowProvider) ?: (view.parent as? DialogWindowProvider))?.window?.setWindowAnimations(0) }
}
