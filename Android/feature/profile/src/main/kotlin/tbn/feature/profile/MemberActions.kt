package tbn.feature.profile

import tbn.design.LocalNotify
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import tbn.core.Profiles
import tbn.design.ChoiceList
import tbn.design.PickerDialog
import tbn.design.ReportDialog
import tbn.design.TbnDialog

enum class MemberAsk { Flash, Block, Report }

/** Flash, block, report and show-on-map for one member: the member menu, the profile page and the thread share them. */
class MemberActions(private val profiles: Profiles, private val uid: String, private val run: (suspend () -> Unit) -> Unit, private val say: (String) -> Unit) {
    /** The flash texts; null while loading. */
    var texts by mutableStateOf<List<Pair<String, String>>?>(null)
        private set
    /** Their load failed (said where [run] says it): the picker closes instead of loading forever. */
    var textsFailed by mutableStateOf(false)
        private set

    fun loadFlashTexts() {
        texts = null
        textsFailed = false
        run {
            try {
                texts = profiles.flashTexts(uid)
            } catch (e: Exception) {
                textsFailed = true
                throw e
            }
        }
    }

    fun flash(textId: String) = run {
        profiles.flash(uid, textId)
        say("Flash sent")
    }

    fun block(onDone: () -> Unit) = run {
        profiles.block(uid)
        onDone()
    }

    fun report(type: String, message: String, mine: Boolean?) = run {
        profiles.report(uid, type, message, mine)
        say("Report sent")
    }

    fun showOnMap(onFound: (Double, Double) -> Unit) = run {
        profiles.location(uid)?.let { (lat, lng) -> onFound(lat, lng) } ?: say("Location hidden")
    }
}

/** The flash, block and report dialogs, the same wherever they open. */
@Composable
fun MemberPrompts(actions: MemberActions, name: String, ask: MemberAsk?, onDone: () -> Unit, onBlocked: () -> Unit) {
    // In the app's bar: the profile or chat it was done from closes.
    val notify = LocalNotify.current
    when (ask) {
        MemberAsk.Flash -> {
            LaunchedEffect(actions.textsFailed) { if (actions.textsFailed) onDone() }
            FlashDialog(actions.texts, onDone, actions::flash)
        }
        MemberAsk.Block -> TbnDialog("Block $name?", onDone, confirm = "Block", destructive = true, onConfirm = {
            onDone()
            actions.block {
                notify("Blocked")
                onBlocked()
            }
        })
        MemberAsk.Report -> ReportDialog(onDone) { type, message, mine ->
            onDone()
            actions.report(type, message, mine)
        }
        null -> {}
    }
}

/** Choosing and sending a flash. [texts] null while loading. */
@Composable
private fun FlashDialog(texts: List<Pair<String, String>>?, onDismiss: () -> Unit, onSend: (String) -> Unit) {
    var chosen by remember { mutableStateOf<String?>(null) }
    PickerDialog("Send a flash", texts, "No flash texts", onDismiss, confirm = "Send", confirmEnabled = chosen != null, onConfirm = {
        val id = chosen!!
        onDismiss()
        onSend(id)
    }) { ChoiceList(it, chosen, { id -> chosen = id }) }
}