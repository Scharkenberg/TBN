package tbn.feature.profile

import tbn.design.LocalNotifyError
import androidx.compose.material.icons.automirrored.rounded.Chat
import androidx.compose.material.icons.Icons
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
import kotlinx.coroutines.launch
import tbn.core.Member
import tbn.core.Profiles
import tbn.design.attempt
import tbn.design.closing
import tbn.design.CompactMenu
import tbn.design.LocalMyUid
import tbn.design.LocalNotify
import tbn.design.MenuItem

/** A member's long-press menu on the members grid and list: the profile page's actions without opening it. Results show in the notice bar. */
@Composable
fun MemberMenu(
    profiles: Profiles,
    m: Member,
    open: Boolean,
    onDismiss: () -> Unit,
    onProfile: () -> Unit,
    onMessage: () -> Unit,
    onShowOnMap: (Double, Double) -> Unit,
    onBlocked: () -> Unit,
) {
    val scope = rememberCoroutineScope()
    var ask by remember { mutableStateOf<MemberAsk?>(null) }
    val say = LocalNotify.current
    val fail = LocalNotifyError.current
    fun act(block: suspend () -> Unit) {
        scope.launch { attempt(fail) { block() } }
    }
    val actions = remember(m.uid) { MemberActions(profiles, m.uid, ::act, say) }
    fun pick(action: () -> Unit) = closing({ onDismiss() }, action)
    // Oneself: the profile and the map only.
    val other = m.uid != LocalMyUid.current
    CompactMenu(open, onDismiss) {
        MenuItem("Open profile", Icons.Rounded.Person, pick(onProfile))
        if (other) {
            MenuItem("Message", Icons.AutoMirrored.Rounded.Chat, pick(onMessage))
            MenuItem(
                if (m.favorite) "Remove from favorites" else "Add to favorites", if (m.favorite) Icons.Rounded.Favorite else Icons.Rounded.FavoriteBorder,
                pick { act { profiles.toggleFavorite(m.uid) } },
            )
            MenuItem("Send a flash", Icons.Rounded.Bolt, pick {
                ask = MemberAsk.Flash
                actions.loadFlashTexts()
            })
        }
        MenuItem("Show on map", Icons.Rounded.Map, pick { actions.showOnMap(onShowOnMap) })
        if (other) {
            MenuItem("Block", Icons.Rounded.Block, pick { ask = MemberAsk.Block }, destructive = true)
            MenuItem("Report", Icons.Rounded.Flag, pick { ask = MemberAsk.Report })
        }
    }
    MemberPrompts(actions, m.name, ask, { ask = null }, onBlocked)
}