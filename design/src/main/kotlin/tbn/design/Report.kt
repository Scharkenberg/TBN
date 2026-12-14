package tbn.design

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.*
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import tbn.core.STOLEN_PHOTOS
import tbn.core.reportTypes

@Composable
fun ReportDialog(onDismiss: () -> Unit, onSend: (String, String, Boolean?) -> Unit) {
    val p = LocalPalette.current
    var type by remember { mutableStateOf<String?>(null) }
    var message by remember { mutableStateOf("") }
    var mine by remember { mutableStateOf<Boolean?>(null) }
    TbnDialog(
        title = "Report",
        onDismiss = onDismiss,
        confirm = "Send",
        onConfirm = { onSend(type!!, message.trim(), mine) },
        confirmEnabled = type != null && message.isNotBlank() && (type != STOLEN_PHOTOS || mine != null),
    ) {
        Column(Modifier.heightIn(max = 420.dp).verticalScroll(rememberScrollState())) {
            Text("Serious cases only. False reports can get you banned.", style = MaterialTheme.typography.bodySmall, color = p.textSecondary)
            reportTypes.forEach { (v, l) -> MenuItem(l, null, { type = v }, selected = type == v) }
            if (type == STOLEN_PHOTOS) Row(horizontalArrangement = Arrangement.spacedBy(Space.sm)) {
                Pill(mine == true, "Mine", { mine = true })
                Pill(mine == false, "Someone else's", { mine = false })
            }
            CompactField(message, { message = it }, "Details", Modifier.fillMaxWidth().padding(top = Space.sm), singleLine = false, maxLines = 5)
        }
    }
}
