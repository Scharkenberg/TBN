package tbn.feature.account

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import tbn.design.Level
import tbn.design.LocalThemeState
import tbn.design.ThemeChoice
import tbn.design.layer

@Composable
fun AccountScreen(onMyProfile: () -> Unit) {
    val theme = LocalThemeState.current
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(12.dp)) {
        Text(
            "My profile",
            Modifier.fillMaxWidth().layer(Level.Card).clickable(onClick = onMyProfile).heightIn(min = 48.dp).padding(14.dp),
            style = MaterialTheme.typography.titleSmall,
        )
        Text("Theme", style = MaterialTheme.typography.titleMedium, modifier = Modifier.padding(4.dp, 8.dp))
        Column(Modifier.fillMaxWidth().layer(Level.Card).selectableGroup()) {
            ThemeChoice.entries.forEach { c ->
                Row(
                    Modifier
                        .fillMaxWidth()
                        .heightIn(min = 48.dp)
                        .selectable(theme.choice == c, role = Role.RadioButton) { theme.set(c) }
                        .padding(horizontal = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    RadioButton(theme.choice == c, null)
                    Text(c.label, Modifier.padding(start = 12.dp))
                }
            }
        }
    }
}
