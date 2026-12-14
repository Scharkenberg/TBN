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
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch
import tbn.core.Account
import tbn.core.Albums
import tbn.core.ListKind
import tbn.design.Level
import tbn.design.LocalPalette
import tbn.design.LocalThemeState
import tbn.design.ThemeChoice
import tbn.design.layer

private enum class Page { Edit, Albums, Settings }

@Composable
fun AccountScreen(account: Account, albums: Albums, onMyProfile: () -> Unit, onList: (ListKind) -> Unit) {
    var page by rememberSaveable { mutableStateOf<Page?>(null) }
    when (page) {
        Page.Edit -> return FormScreen("Edit profile", account::profileForm, account::saveProfile) { page = null }
        Page.Settings -> return FormScreen("Settings", account::settingsForm, account::saveSettings) { page = null }
        Page.Albums -> return AlbumsScreen(albums) { page = null }
        null -> {}
    }
    val theme = LocalThemeState.current
    val p = LocalPalette.current
    val scope = rememberCoroutineScope()
    var available by remember { mutableStateOf<Boolean?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(Unit) {
        available = try {
            account.availableNow()
        } catch (e: Exception) {
            error = e.toString()
            null
        }
    }
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(12.dp)) {
        Column(Modifier.fillMaxWidth().layer(Level.Card)) {
            Row(
                Modifier.fillMaxWidth().heightIn(min = 56.dp).toggleable(available == true, enabled = available != null, role = Role.Switch) { on ->
                    available = on
                    scope.launch {
                        try {
                            account.setAvailableNow(on)
                        } catch (e: Exception) {
                            available = !on
                            error = e.toString()
                        }
                    }
                }.padding(horizontal = 14.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text("Available now", Modifier.weight(1f), style = MaterialTheme.typography.titleSmall)
                Switch(available == true, null, enabled = available != null)
            }
            error?.let { Text(it, Modifier.padding(horizontal = 14.dp), color = p.error, style = MaterialTheme.typography.bodySmall) }
        }
        Column(Modifier.padding(top = 10.dp).fillMaxWidth().layer(Level.Card)) {
            listOf<Pair<String, () -> Unit>>(
                "My profile" to onMyProfile,
                "Edit profile" to { page = Page.Edit },
                "Photos and videos" to { page = Page.Albums },
                "Visits" to { onList(ListKind.Visits) },
                "Favourites" to { onList(ListKind.Favorites) },
                "Blocklist" to { onList(ListKind.Blocked) },
                "Settings" to { page = Page.Settings },
            ).forEach { (label, action) ->
                Text(label, Modifier.fillMaxWidth().clickable(onClick = action).heightIn(min = 48.dp).padding(14.dp), style = MaterialTheme.typography.titleSmall)
            }
        }
        Text("Theme", style = MaterialTheme.typography.titleMedium, modifier = Modifier.padding(4.dp, 12.dp, 4.dp, 8.dp))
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
