package tbn.design

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material3.Icon
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import tbn.core.STOLEN_PHOTOS
import tbn.core.reportTypes

/** Grouped like the Settings lists: one card of reasons with a check on the chosen one, then the details. */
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
        text = "Serious cases only. False reports can get you banned.",
    ) {
        Column(Modifier.heightIn(max = 440.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(Space.md)) {
            Group {
                reportTypes.forEachIndexed { i, (v, l) ->
                    if (i > 0) Divider()
                    ListRow(l, { type = v }, trailing = { if (type == v) Icon(Icons.Rounded.Check, "Selected", Modifier.size(IconSize.md), tint = p.accent) })
                }
            }
            if (type == STOLEN_PHOTOS) Segmented(listOf(true to "Mine", false to "Someone else's"), mine, { mine = it })
            CompactField(message, { message = it }, "Details", Modifier.fillMaxWidth(), singleLine = false, maxLines = 5)
        }
    }
}
