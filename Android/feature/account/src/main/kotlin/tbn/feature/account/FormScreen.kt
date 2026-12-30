package tbn.feature.account

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import kotlinx.coroutines.launch
import tbn.core.Field
import tbn.design.*

private const val CONFIRM = "#confirm"

/** [more]: under the form, what is not saved with it. */
@Composable
fun FormScreen(title: String, load: suspend () -> List<Field>, save: suspend (Map<String, String>) -> Unit, onValues: (Map<String, String>) -> Unit = {}, more: @Composable () -> Unit = {}, onBack: () -> Unit) {
    val p = LocalPalette.current
    var fields by remember { mutableStateOf<List<Field>?>(null) }
    val values = remember { mutableStateMapOf<String, String>() }
    var initial by remember { mutableStateOf(emptyMap<String, String>()) }
    var error by remember { mutableStateOf<String?>(null) }
    var saved by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    var discard by remember { mutableStateOf(false) }
    var tries by remember { mutableIntStateOf(0) }
    val scope = rememberCoroutineScope()
    val dirty = fields != null && values.toMap() != initial
    LaunchedEffect(tries) {
        error = null
        attempt({ error = it }) {
            val f = load()
            f.forEach { values[it.name] = it.value }
            initial = values.toMap()
            fields = f
            onValues(initial)
        }
    }
    fun submit() {
        val list = fields ?: return
        if (list.filter { it.secret }.any { values[it.name].orEmpty() != values[it.name + CONFIRM].orEmpty() }) {
            error = "Passwords differ"
            return
        }
        busy = true
        error = null
        scope.launch {
            try {
                attempt({ error = it }) {
                    save(values.filterKeys { !it.endsWith(CONFIRM) })
                    list.filter { it.secret }.forEach {
                        values[it.name] = ""
                        values.remove(it.name + CONFIRM)
                    }
                    initial = values.toMap()
                    onValues(initial)
                    saved = true
                }
            } finally {
                busy = false
            }
        }
    }
    Back(dirty) { discard = true }
    Column(Modifier.fillMaxSize().background(p.background)) {
        TopBar(title, { if (dirty) discard = true else onBack() }, loading = busy) {
            TbnTextButton(::submit, enabled = dirty && !busy, color = p.accentInk) { Text("Save") }
        }
        val list = fields
        val e = error
        when {
            list == null && e != null -> ErrorState(e, { tries++ })
            list == null -> LoadingState()
            else -> Column(Modifier.fillMaxSize()) {
                Notice(e, error = true)
                Notice(if (saved) "Saved" else null) { saved = false }
                Column(
                    Modifier.fillMaxSize().imePadding().verticalScroll(rememberScrollState()).readable()
                        .padding(start = Space.lg, end = Space.lg, bottom = Space.lg + LocalBottomInset.current),
                ) {
                    val (texts, selects) = list.filter { it.editable }.partition { it.options.isEmpty() }
                    // One group needs no name.
                    val named = texts.isNotEmpty() && selects.isNotEmpty()
                    if (named) SectionHeader("Details") else Spacer(Modifier.height(Space.lg))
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
                        if (named) SectionHeader("Options")
                        Group {
                            selects.forEachIndexed { i, f ->
                                if (i > 0) Divider()
                                Select(f, values.getValue(f.name)) { values[f.name] = it }
                            }
                        }
                    }
                    more()
                }
            }
        }
    }
    if (discard) TbnDialog("Discard changes?", { discard = false }, confirm = "Discard", destructive = true, onConfirm = {
        discard = false
        onBack()
    })
}

private val labelNote = Regex("\\s*\\((optional|recommended)\\)", RegexOption.IGNORE_CASE)

private fun Field.cleanLabel() = label.trimEnd(':').replace(labelNote, "")

@Composable
private fun Input(f: Field, value: String, onChange: (String) -> Unit) {
    CompactField(
        value, onChange, if (f.secret) "Unchanged" else "Not set", Modifier.fillMaxWidth(),
        label = f.cleanLabel(), singleLine = !f.multiline, maxLines = if (f.multiline) 10 else 1,
        secret = f.secret, boxed = false,
    )
}

@Composable
private fun Select(f: Field, value: String, onChange: (String) -> Unit) {
    var open by remember { mutableStateOf(false) }
    ListRow(f.cleanLabel(), { open = true }, value = f.options.firstOrNull { it.first == value }?.second ?: value, end = RowEnd.Push)
    if (open) TbnDialog(f.cleanLabel(), { open = false }) {
        ChoiceList(f.options, value, {
            onChange(it)
            open = false
        })
    }
}
