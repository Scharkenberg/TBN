package tbn.feature.profile

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.Chat
import androidx.compose.material.icons.rounded.Block
import androidx.compose.material.icons.rounded.Bolt
import androidx.compose.material.icons.rounded.Favorite
import androidx.compose.material.icons.rounded.FavoriteBorder
import androidx.compose.material.icons.rounded.Flag
import androidx.compose.material.icons.rounded.Map
import androidx.compose.material.icons.rounded.Person
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import kotlinx.coroutines.launch
import tbn.core.Member
import tbn.core.Profiles
import tbn.design.ChoiceList
import tbn.design.closing
import tbn.design.CompactMenu
import tbn.design.LocalNotify
import tbn.design.PickerDialog
import tbn.design.MenuItem
import tbn.design.ReportDialog
import tbn.design.TbnDialog
import tbn.design.attempt

private enum class Ask { Flash, Block, Report }

/**
 * A member's long-press menu on the members grid and list: the profile page's actions without opening it (profile,
 * message, favorite, flash, map, block, report), with the same dialogs. Results show in the app's notice bar.
 */
@Composable
fun MemberMenu(
    profiles: Profiles,
    m: Member,
    open: Boolean,
    onDismiss: () -> Unit,
    onProfile: () -> Unit,
    onMessage: () -> Unit,
    onFavorite: (Boolean) -> Unit,
    onShowOnMap: (Double, Double) -> Unit,
    onBlocked: () -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var ask by remember { mutableStateOf<Ask?>(null) }
    var texts by remember { mutableStateOf<List<Pair<String, String>>?>(null) }
    // Results in the app's notice bar, like every screen's own.
    val say = LocalNotify.current
    fun run(block: suspend () -> Unit) {
        scope.launch { attempt(say) { block() } }
    }
    fun pick(action: () -> Unit) = closing({ onDismiss() }, action)
    CompactMenu(open, onDismiss) {
        MenuItem("Open profile", Icons.Rounded.Person, pick(onProfile))
        MenuItem("Message", Icons.AutoMirrored.Rounded.Chat, pick(onMessage))
        MenuItem(
            if (m.favorite) "Remove from favorites" else "Add to favorites", if (m.favorite) Icons.Rounded.Favorite else Icons.Rounded.FavoriteBorder,
            pick { run { onFavorite(profiles.toggleFavorite(m.uid)) } },
        )
        MenuItem("Send a flash", Icons.Rounded.Bolt, pick {
            texts = null
            ask = Ask.Flash
            run { texts = profiles.flashTexts(m.uid) }
        })
        MenuItem("Show on map", Icons.Rounded.Map, pick {
            run { profiles.location(m.uid)?.let { (lat, lng) -> onShowOnMap(lat, lng) } ?: say("Location hidden") }
        })
        MenuItem("Block", Icons.Rounded.Block, pick { ask = Ask.Block }, destructive = true)
        MenuItem("Report", Icons.Rounded.Flag, pick { ask = Ask.Report })
    }
    val done = { ask = null }
    when (ask) {
        Ask.Flash -> FlashDialog(texts, done) { id ->
            run {
                profiles.flash(m.uid, id)
                say("Flash sent")
            }
        }
        Ask.Block -> TbnDialog("Block ${m.name}?", done, confirm = "Block", destructive = true, onConfirm = {
            done()
            run {
                profiles.block(m.uid)
                onBlocked()
            }
        })
        Ask.Report -> ReportDialog(done) { type, message, mine ->
            done()
            run {
                profiles.report(m.uid, type, message, mine)
                say("Report sent")
            }
        }
        null -> {}
    }
}

/** Choosing and sending a flash: the profile page's and the member menu's one dialog. [texts] null while loading. */
@Composable
internal fun FlashDialog(texts: List<Pair<String, String>>?, onDismiss: () -> Unit, onSend: (String) -> Unit) {
    var chosen by remember { mutableStateOf<String?>(null) }
    PickerDialog("Send a flash", texts, "No flash texts", onDismiss, confirm = "Send", confirmEnabled = chosen != null, onConfirm = {
        val id = chosen!!
        onDismiss()
        onSend(id)
    }) { ChoiceList(it, chosen, { id -> chosen = id }) }
}
