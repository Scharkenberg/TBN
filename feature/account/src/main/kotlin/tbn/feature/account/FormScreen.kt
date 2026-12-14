package tbn.feature.account

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.UnfoldMore
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardType
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import tbn.core.Field
import tbn.core.friendly
import tbn.design.CompactField
import tbn.design.CompactMenu
import tbn.design.Divider
import tbn.design.ErrorState
import tbn.design.Group
import tbn.design.HideNav
import tbn.design.ListRow
import tbn.design.LocalBottomInset
import tbn.design.LocalPalette
import tbn.design.MenuItem
import tbn.design.Notice
import tbn.design.Progress
import tbn.design.SectionHeader
import tbn.design.Space
import tbn.design.TbnDialog
import tbn.design.TbnTextButton
import tbn.design.TopBar

private const val CONFIRM = "#confirm"

@Composable
fun FormScreen(title: String, load: suspend () -> List<Field>, save: suspend (Map<String, String>) -> Unit, onValues: (Map<String, String>) -> Unit = {}, onBack: () -> Unit) {
    HideNav()
    val p = LocalPalette.current
    var fields by remember { mutableStateOf<List<Field>?>(null) }
    val values = remember { mutableStateMapOf<String, String>() }
    var initial by remember { mutableStateOf(emptyMap<String, String>()) }
    var error by remember { mutableStateOf<String?>(null) }
    var saved by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    var discard by remember { mutableStateOf(false) }
    var attempt by remember { mutableIntStateOf(0) }
    val scope = rememberCoroutineScope()
    val dirty = fields != null && values.toMap() != initial
    LaunchedEffect(attempt) {
        error = null
        try {
            val f = load()
            f.forEach { values[it.name] = it.value }
            initial = values.toMap()
            fields = f
            onValues(initial)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            error = e.friendly()
        }
    }
    fun submit() {
        val list = fields ?: return
        if (list.filter { it.secret }.any { values[it.name].orEmpty() != values[it.name + CONFIRM].orEmpty() }) {
            error = "Passwords do not match"
            return
        }
        busy = true
        error = null
        scope.launch {
            try {
                save(values.filterKeys { !it.endsWith(CONFIRM) })
                list.filter { it.secret }.forEach {
                    values[it.name] = ""
                    values.remove(it.name + CONFIRM)
                }
                initial = values.toMap()
                onValues(initial)
                saved = true
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                error = e.friendly()
            } finally {
                busy = false
            }
        }
    }
    BackHandler(dirty) { discard = true }
    Column(Modifier.fillMaxSize().background(p.background)) {
        TopBar(title, { if (dirty) discard = true else onBack() }, loading = busy) {
            TbnTextButton(::submit, enabled = dirty && !busy, color = p.accent) { Text("Save") }
        }
        val list = fields
        val e = error
        when {
            list == null && e != null -> ErrorState(e, { attempt++ })
            list == null -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { Progress() }
            else -> Column(
                Modifier.fillMaxSize().imePadding().verticalScroll(rememberScrollState())
                    .padding(start = Space.lg, end = Space.lg, top = Space.xs, bottom = Space.lg + LocalBottomInset.current),
            ) {
                Notice(e, error = true)
                Notice(if (saved) "Saved" else null) { saved = false }
                val (texts, selects) = list.filter { it.editable }.partition { it.options.isEmpty() }
                if (texts.isNotEmpty()) Group {
                    texts.forEachIndexed { i, f ->
                        if (i > 0) Divider()
                        Input(f, values.getValue(f.name)) { values[f.name] = it }
                        if (f.secret && values[f.name].orEmpty().isNotEmpty()) {
                            Divider()
                            Input(f.copy(label = "Repeat new password"), values[f.name + CONFIRM].orEmpty()) { values[f.name + CONFIRM] = it }
                        }
                    }
                }
                if (selects.isNotEmpty()) {
                    SectionHeader("Options")
                    Group {
                        selects.forEachIndexed { i, f ->
                            if (i > 0) Divider()
                            Select(f, values.getValue(f.name)) { values[f.name] = it }
                        }
                    }
                }
            }
        }
    }
    if (discard) TbnDialog("Discard changes?", { discard = false }, confirm = "Discard", destructive = true, onConfirm = {
        discard = false
        onBack()
    })
}

private fun Field.cleanLabel() = label.trimEnd(':').replace(Regex("\\s*\\((optional|recommended)\\)", RegexOption.IGNORE_CASE), "")

@Composable
private fun Input(f: Field, value: String, onChange: (String) -> Unit) {
    CompactField(
        value, onChange, if (f.secret) "Unchanged" else "", Modifier.fillMaxWidth().padding(horizontal = Space.sm, vertical = Space.xs),
        label = f.cleanLabel(), singleLine = !f.multiline, maxLines = if (f.multiline) 10 else 1,
        keyboardOptions = if (f.secret) KeyboardOptions(keyboardType = KeyboardType.Password) else KeyboardOptions.Default,
    )
}

@Composable
private fun Select(f: Field, value: String, onChange: (String) -> Unit) {
    var open by remember { mutableStateOf(false) }
    val p = LocalPalette.current
    Box {
        ListRow(f.cleanLabel(), { open = true }, value = f.options.firstOrNull { it.first == value }?.second ?: value, trailing = {
            Icon(Icons.Rounded.UnfoldMore, null, Modifier.padding(start = Space.xs), tint = p.textSecondary)
        })
        CompactMenu(open, { open = false }) {
            f.options.forEach { (v, label) ->
                MenuItem(label, null, {
                    onChange(v)
                    open = false
                }, selected = v == value)
            }
        }
    }
}
