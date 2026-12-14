package tbn.design

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import tbn.core.reportTypes
@Composable
fun ReportDialog(onDismiss: () -> Unit, onSend: (String, String, Boolean?) -> Unit) {
    val p = LocalPalette.current
    var type by remember { mutableStateOf<String?>(null) }
    var message by remember { mutableStateOf("") }
    var mine by remember { mutableStateOf<Boolean?>(null) }
    AlertDialog(
        onDismissRequest = onDismiss, containerColor = p.surface3,
        title = { Text("Report", style = MaterialTheme.typography.titleMedium) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                Text("Only for dangerous people or serious facts. Abusive reports can get you banned; for disagreements use Block.", style = MaterialTheme.typography.bodySmall, color = p.textSecondary)
                reportTypes.forEach { (v, l) -> MenuItem(l, if (type == v) Icons.Rounded.Check else null, { type = v }) }
                if (type == "usurpation") Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Pill(mine == true, "They are my photos", { mine = true })
                    Pill(mine == false, "Someone else's", { mine = false })
                }
                CompactField(message, { message = it }, "Details", Modifier.fillMaxWidth().padding(top = 6.dp), singleLine = false, maxLines = 5)
            }
        },
        confirmButton = { TextButton({ onSend(type!!, message.trim(), mine) }, enabled = type != null && message.isNotBlank() && (type != "usurpation" || mine != null)) { Text("Send", color = p.error) } },
        dismissButton = { TextButton(onDismiss) { Text("Cancel") } },
    )
}
