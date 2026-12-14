package tbn.feature.account

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.ArrowDropDown
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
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
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch
import tbn.core.Field
import tbn.design.Level
import tbn.design.LocalPalette
import tbn.design.layer

@Composable
fun FormScreen(title: String, load: suspend () -> List<Field>, save: suspend (Map<String, String>) -> Unit, onBack: () -> Unit) {
    BackHandler(onBack = onBack)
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
        } catch (e: Exception) {
            status = e.toString()
        }
    }
    Column(Modifier.fillMaxSize().background(p.background)) {
        Row(Modifier.fillMaxWidth().layer(Level.Raised, RectangleShape, border = false).height(56.dp), verticalAlignment = Alignment.CenterVertically) {
            IconButton(onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back") }
            Text(title, style = MaterialTheme.typography.titleMedium)
        }
        val list = fields
        if (list == null) Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { if (status == null) CircularProgressIndicator() else Text(status!!, color = p.error) }
        else Column(
            Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Column(Modifier.fillMaxWidth().layer(Level.Card).padding(12.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                list.filter { it.editable }.forEach { f ->
                    if (f.options.isEmpty()) OutlinedTextField(
                        values.getValue(f.name), { values[f.name] = it }, Modifier.fillMaxWidth(),
                        label = { Text(f.label) }, shape = MaterialTheme.shapes.large,
                        singleLine = !f.multiline, minLines = if (f.multiline) 4 else 1,
                    )
                    else Select(f, values.getValue(f.name)) { values[f.name] = it }
                }
            }
            status?.let { Text(it, color = if (it == "Saved") p.online else p.error) }
            Button(
                {
                    busy = true
                    scope.launch {
                        status = try {
                            save(values.toMap())
                            "Saved"
                        } catch (e: Exception) {
                            e.toString()
                        }
                        busy = false
                    }
                },
                Modifier.align(Alignment.End),
                enabled = !busy,
            ) { Text("Save") }
        }
    }
}

@Composable
private fun Select(f: Field, value: String, onChange: (String) -> Unit) {
    var open by remember { mutableStateOf(false) }
    Box {
        OutlinedTextField(
            f.options.firstOrNull { it.first == value }?.second ?: value, {}, Modifier.fillMaxWidth(),
            readOnly = true, label = { Text(f.label) }, shape = MaterialTheme.shapes.large,
            trailingIcon = { Icon(Icons.Filled.ArrowDropDown, null) },
        )
        Box(Modifier.matchParentSize().clickable(onClickLabel = f.label) { open = true })
        DropdownMenu(open, { open = false }) {
            f.options.forEach { (v, label) -> DropdownMenuItem({ Text(label) }, { onChange(v); open = false }) }
        }
    }
}