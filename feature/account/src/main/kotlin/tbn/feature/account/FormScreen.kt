package tbn.feature.account

import tbn.design.Space
import tbn.design.Progress
import tbn.core.friendly
import tbn.design.LocalBottomInset
import androidx.compose.foundation.layout.imePadding
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.UnfoldMore
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch
import tbn.core.Field
import tbn.design.CompactField
import tbn.design.CompactMenu
import tbn.design.HideNav
import tbn.design.IconAction
import tbn.design.Level
import tbn.design.ListRow
import tbn.design.LocalPalette
import tbn.design.MenuItem
import tbn.design.SectionHeader
import tbn.design.TopBar
import tbn.design.layer

@Composable
fun FormScreen(title: String, load: suspend () -> List<Field>, save: suspend (Map<String, String>) -> Unit, onValues: (Map<String, String>) -> Unit = {}, onBack: () -> Unit) {
    HideNav()
    val p = LocalPalette.current
    var fields by remember { mutableStateOf<List<Field>?>(null) }
    val values = remember { mutableStateMapOf<String, String>() }
    var status by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    LaunchedEffect(Unit) {
        try {
            val f = load()
            f.forEach { values[it.name] = it.value }
            fields = f
            onValues(values.toMap())
        } catch (e: Exception) {
            status = e.friendly()
        }
    }
    Column(Modifier.fillMaxSize().background(p.background)) {
        TopBar(title, onBack) {
            if (busy) Box(Modifier.size(48.dp), contentAlignment = Alignment.Center) { Progress(Modifier.size(20.dp), strokeWidth = 2.dp) }
            else IconAction(Icons.Rounded.Check, "Save", {
                if (fields.orEmpty().filter { it.secret }.any { values[it.name].orEmpty() != values[it.name + "#confirm"].orEmpty() }) {
                    status = "Passwords do not match"
                    return@IconAction
                }
                busy = true
                scope.launch {
                    status = try {
                        save(values.filterKeys { !it.endsWith("#confirm") })
                        onValues(values.toMap())
                        "Saved"
                    } catch (e: Exception) {
                        e.friendly()
                    }
                    busy = false
                }
            }, tint = p.accent, enabled = fields != null)
        }
        val list = fields
        if (list == null) Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            if (status == null) Progress(Modifier.size(28.dp), strokeWidth = 2.5.dp) else Text(status!!, color = p.error)
        }
        else Column(Modifier.fillMaxSize().imePadding().verticalScroll(rememberScrollState()).padding(start = Space.lg, end = Space.lg, top = Space.xs, bottom = Space.lg + LocalBottomInset.current)) {
            status?.let { Text(it, Modifier.padding(Space.md), color = if (it == "Saved") p.online else p.error, style = MaterialTheme.typography.bodySmall) }
            val (texts, selects) = list.filter { it.editable }.partition { it.options.isEmpty() }
            if (texts.isNotEmpty()) Column(Modifier.padding(top = Space.lg).fillMaxWidth().layer(Level.Card)) {
                texts.forEachIndexed { i, f ->
                    if (i > 0) HorizontalDivider(Modifier.padding(start = 14.dp), thickness = 0.5.dp, color = p.border)
                    InlineField(f, values.getValue(f.name)) { values[f.name] = it }
                    if (f.secret && values[f.name].orEmpty().isNotEmpty()) {
                        HorizontalDivider(Modifier.padding(start = 14.dp), thickness = 0.5.dp, color = p.border)
                        InlineField(f.copy(label = "Repeat new password"), values[f.name + "#confirm"].orEmpty()) { values[f.name + "#confirm"] = it }
                    }
                }
            }
            if (selects.isNotEmpty()) {
                SectionHeader("Options")
                Column(Modifier.fillMaxWidth().layer(Level.Card)) {
                    selects.forEachIndexed { i, f ->
                        if (i > 0) HorizontalDivider(Modifier.padding(start = 14.dp), thickness = 0.5.dp, color = p.border)
                        Select(f, values.getValue(f.name)) { values[f.name] = it }
                    }
                }
            }
        }
    }
}

@Composable
private fun InlineField(f: Field, value: String, onChange: (String) -> Unit) {
    val p = LocalPalette.current
    val label = f.label.trimEnd(':').replace(Regex("\\s*\\((optional|recommended)\\)", RegexOption.IGNORE_CASE), "")
    Column(Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = Space.md)) {
        Text(label, style = MaterialTheme.typography.labelMedium, color = p.textSecondary)
        androidx.compose.foundation.text.BasicTextField(
            value, onChange, Modifier.fillMaxWidth().padding(top = Space.xxs),
            singleLine = !f.multiline, maxLines = if (f.multiline) 10 else 1,
            visualTransformation = if (f.secret) androidx.compose.ui.text.input.PasswordVisualTransformation() else androidx.compose.ui.text.input.VisualTransformation.None,
            keyboardOptions = if (f.secret) androidx.compose.foundation.text.KeyboardOptions(keyboardType = androidx.compose.ui.text.input.KeyboardType.Password) else androidx.compose.foundation.text.KeyboardOptions.Default,
            textStyle = MaterialTheme.typography.bodyLarge.copy(color = p.text),
            cursorBrush = androidx.compose.ui.graphics.SolidColor(p.accent),
            decorationBox = { inner -> Box { if (value.isEmpty()) Text(if (f.secret) "Unchanged" else "—", style = MaterialTheme.typography.bodyLarge, color = p.textSecondary); inner() } },
        )
    }
}

@Composable
private fun Select(f: Field, value: String, onChange: (String) -> Unit) {
    var open by remember { mutableStateOf(false) }
    val p = LocalPalette.current
    Box {
        ListRow(f.label.trimEnd(':'), null, { open = true }, value = f.options.firstOrNull { it.first == value }?.second ?: value, trailing = {
            Icon(Icons.Rounded.UnfoldMore, null, Modifier.padding(start = Space.xs).size(16.dp), tint = p.textSecondary)
        })
        CompactMenu(open, { open = false }) {
            f.options.forEach { (v, label) -> MenuItem(label, if (v == value) Icons.Rounded.Check else null, { onChange(v); open = false }) }
        }
    }
}
