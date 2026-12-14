package tbn.feature.account

import tbn.design.ReadableWidth
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.wrapContentWidth
import tbn.design.Space
import tbn.design.Radius
import tbn.design.TbnDialog
import tbn.design.TbnTextButton
import tbn.design.Pushed
import tbn.design.IconAction
import tbn.core.Storage
import tbn.core.StorageItem
import androidx.compose.material.icons.rounded.Storage
import androidx.compose.material.icons.rounded.DeleteSweep
import androidx.compose.ui.platform.LocalContext
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.DeleteForever
import tbn.design.CompactField
import androidx.compose.ui.draw.clip
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.material.icons.automirrored.rounded.Logout
import androidx.compose.material3.MaterialTheme
import tbn.core.friendly
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ListAlt
import androidx.compose.material.icons.rounded.AccountCircle
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.Block
import androidx.compose.material.icons.rounded.Bolt
import androidx.compose.material.icons.rounded.BlurOn
import androidx.compose.material.icons.rounded.Cake
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.Favorite
import androidx.compose.material.icons.rounded.LocationOn
import androidx.compose.material.icons.rounded.NotificationsActive
import androidx.compose.material.icons.rounded.Palette
import androidx.compose.material.icons.rounded.PhotoLibrary
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material.icons.rounded.VisibilityOff
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch
import tbn.core.Account
import tbn.core.Albums
import tbn.core.ListKind
import tbn.design.HideNav
import tbn.design.Level
import tbn.design.ListRow
import tbn.design.LocalBottomInset
import tbn.design.LocalPalette
import tbn.design.LocalThemeState
import tbn.design.SectionHeader
import tbn.design.ThemeChoice
import tbn.design.TopBar
import tbn.design.layer

private enum class Page { Edit, Albums, Settings, Location, Theme, Delete, Storage }

@Composable
private fun Group(content: @Composable () -> Unit) {
    Column(Modifier.fillMaxWidth().layer(Level.Card)) { content() }
}

@Composable
private fun Divider() = HorizontalDivider(Modifier.padding(start = 46.dp), thickness = 0.5.dp, color = LocalPalette.current.border)

@Composable
private fun Toggle(on: Boolean?, onChange: (Boolean) -> Unit) = tbn.design.Toggle(on, onChange)

@Composable
fun AccountScreen(
    account: Account,
    albums: Albums,
    storage: Storage,
    version: String,
    onMyProfile: () -> Unit,
    onLive: (Boolean) -> Unit,
    onLogout: () -> Unit,
    onList: (ListKind) -> Unit,
) {
    var page by rememberSaveable { mutableStateOf<Page?>(null) }
    val theme = LocalThemeState.current
    val p = LocalPalette.current
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    var available by remember { mutableStateOf<Boolean?>(null) }
    var invisible by remember { mutableStateOf<Boolean?>(null) }
    var discreet by remember { mutableStateOf<Boolean?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    var message by remember { mutableStateOf<String?>(null) }
    fun run(onFail: () -> Unit = {}, block: suspend () -> Unit) = scope.launch {
        try {
            block()
            error = null
        } catch (e: Exception) {
            onFail()
            error = e.friendly()
        }
    }
    fun setAvailable(v: Boolean) {
        available = v
        run({ available = !v }) { account.setAvailableNow(v) }
    }
    fun setInvisible(v: Boolean) {
        invisible = v
        run({ invisible = !v }) { account.setInvisible(v) }
    }
    fun setDiscreet(v: Boolean) {
        discreet = v
        run({ discreet = !v }) { account.setDiscreet(v) }
    }
    var confirmLogout by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) {
        run {
            available = account.availableNow()
            invisible = account.invisible()
            discreet = account.discreet()
        }
    }
    Column(Modifier.fillMaxSize()) {
        TopBar("Settings")
        Column(Modifier.fillMaxWidth().wrapContentWidth().widthIn(max = ReadableWidth).verticalScroll(rememberScrollState()).padding(start = Space.lg, end = Space.lg, bottom = Space.lg + LocalBottomInset.current)) {
            error?.let { Text(it, Modifier.padding(Space.md), color = p.error) }
            message?.let { Text(it, Modifier.padding(Space.md), color = p.online) }
            SectionHeader("Status")
            Group {
                ListRow("Available now", Icons.Rounded.Bolt, { available?.let { setAvailable(!it) } }, trailing = { Toggle(available, ::setAvailable) })
                Divider()
                ListRow("Invisible", Icons.Rounded.VisibilityOff, { invisible?.let { setInvisible(!it) } }, trailing = { Toggle(invisible, ::setInvisible) })
                Divider()
                ListRow("Discreet mode", Icons.Rounded.BlurOn, { discreet?.let { setDiscreet(!it) } }, trailing = { Toggle(discreet, ::setDiscreet) })
            }
            SectionHeader("Profile")
            Group {
                ListRow("My profile", Icons.Rounded.AccountCircle, onMyProfile)
                Divider()
                ListRow("Edit profile", Icons.Rounded.Edit, { page = Page.Edit })
                Divider()
                ListRow("Photos and videos", Icons.Rounded.PhotoLibrary, { page = Page.Albums })
                Divider()
                ListRow("Location", Icons.Rounded.LocationOn, { page = Page.Location })
                Divider()
                ListRow("Show or hide my age", Icons.Rounded.Cake, { run { message = account.toggleHideAge() } }, value = "Premium")
            }
            SectionHeader("People")
            Group {
                ListRow("Visits", Icons.AutoMirrored.Rounded.ListAlt, { onList(ListKind.Visits) })
                Divider()
                ListRow("Favourites", Icons.Rounded.Favorite, { onList(ListKind.Favorites) })
                Divider()
                ListRow("Blocklist", Icons.Rounded.Block, { onList(ListKind.Blocked) })
            }
            SectionHeader("App")
            Group {
                ListRow("Theme", Icons.Rounded.Palette, { page = Page.Theme }, value = theme.choice.label)
                Divider()
                ListRow("Live messages", Icons.Rounded.NotificationsActive, { theme.toggleLive(!theme.live); onLive(theme.live) }, trailing = {
                    Toggle(theme.live) { theme.toggleLive(it); onLive(it) }
                })
                Divider()
                ListRow("UI effects", Icons.Rounded.AutoAwesome, { theme.toggleEffects(!theme.effects) }, trailing = { Toggle(theme.effects) { theme.toggleEffects(it) } })
                Divider()
                ListRow("Site settings", Icons.Rounded.Settings, { page = Page.Settings })
                Divider()
                ListRow("Storage", Icons.Rounded.Storage, { page = Page.Storage })
            }
            Spacer(Modifier.height(16.dp))
            Group {
                ListRow("Export my data", Icons.Rounded.Download, { context.startActivity(android.content.Intent(android.content.Intent.ACTION_VIEW, android.net.Uri.parse("https://www.theblowers.com/en/export-datas"))) })
                Divider()
                ListRow("Log out", Icons.AutoMirrored.Rounded.Logout, { confirmLogout = true }, tint = p.error)
                Divider()
                ListRow("Delete account", Icons.Rounded.DeleteForever, { page = Page.Delete }, tint = p.error)
            }
            Text("TB $version", Modifier.fillMaxWidth().padding(top = Space.lg), style = MaterialTheme.typography.labelSmall, color = p.textSecondary, textAlign = androidx.compose.ui.text.style.TextAlign.Center)
            // LGPL notice for the bundled encoder; its licence text ships in the APK (assets/licenses/LAME-COPYING.txt).
            Text(
                "Voice messages are encoded with LAME 3.100 (LGPL 2) · source at lame.sourceforge.io",
                Modifier.fillMaxWidth().clickable { context.startActivity(android.content.Intent(android.content.Intent.ACTION_VIEW, android.net.Uri.parse("https://lame.sourceforge.io"))) }.padding(Space.xs),
                style = MaterialTheme.typography.labelSmall, color = p.textSecondary, textAlign = androidx.compose.ui.text.style.TextAlign.Center,
            )
        }
    }
    if (confirmLogout) TbnDialog(
        onDismissRequest = { confirmLogout = false },
        title = { Text("Log out?", style = MaterialTheme.typography.titleMedium) },
        text = { Text("Cached chats on this device are removed.", style = MaterialTheme.typography.bodyMedium) },
        confirmButton = { TbnTextButton({ confirmLogout = false; onLogout() }) { Text("Log out", color = p.error) } },
        dismissButton = { TbnTextButton({ confirmLogout = false }) { Text("Cancel") } },
    )
    Pushed(page, { page = null }) { pg ->
        when (pg) {
            Page.Edit -> FormScreen("Edit profile", account::profileForm, account::saveProfile) { page = null }
            Page.Settings -> FormScreen("Site settings", account::settingsForm, account::saveSettings, { v -> v["daltonien"]?.let { theme.useColorblind(it == "1") } }) { page = null }
            Page.Albums -> AlbumsScreen(albums) { page = null }
            Page.Location -> LocationScreen(account) { page = null }
            Page.Theme -> ThemeScreen { page = null }
            Page.Delete -> DeleteAccountScreen(account, { page = null }, onLogout)
            Page.Storage -> StorageScreen(storage) { page = null }
        }
    }
}


@Composable
private fun ThemeScreen(onBack: () -> Unit) {
    HideNav()
    val theme = LocalThemeState.current
    val p = LocalPalette.current
    Column(Modifier.fillMaxSize().background(p.background)) {
        TopBar("Theme", onBack)
        Column(Modifier.padding(Space.lg)) {
            Group {
                ThemeChoice.entries.forEachIndexed { i, c ->
                    if (i > 0) HorizontalDivider(Modifier.padding(start = 14.dp), thickness = 0.5.dp, color = p.border)
                    ListRow(c.label, null, { theme.set(c) }, trailing = { if (theme.choice == c) Icon(Icons.Rounded.Check, "selected", tint = p.accent) })
                }
            }
        }
    }
}

@Composable
private fun DeleteAccountScreen(account: Account, onBack: () -> Unit, onDeleted: () -> Unit) {
    var username by remember { mutableStateOf("") }
    LaunchedEffect(Unit) { username = runCatching { account.profileForm().first { it.name == "pseudo" }.value }.getOrDefault("") }
    HideNav()
    val p = LocalPalette.current
    val scope = rememberCoroutineScope()
    var reason by remember { mutableStateOf("") }
    var confirm by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    Column(Modifier.fillMaxSize().background(p.background)) {
        TopBar("Delete account", onBack)
        Column(Modifier.padding(Space.lg), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text(
                "Your profile, photos, messages and all your content disappear from the site immediately. Your e-mail cannot be used to sign up again for 30 days.",
                style = MaterialTheme.typography.bodyMedium,
            )
            CompactField(reason, { reason = it }, "Why are you leaving? (optional)", Modifier.fillMaxWidth(), singleLine = false, maxLines = 5)
            error?.let { Text(it, color = p.error, style = MaterialTheme.typography.bodySmall) }
            Text(
                "Delete permanently", Modifier.fillMaxWidth().clip(RoundedCornerShape(Radius.md)).background(p.error).clickable { confirm = true }.padding(Space.lg),
                color = p.onAccent, style = MaterialTheme.typography.labelLarge, textAlign = androidx.compose.ui.text.style.TextAlign.Center,
            )
        }
    }
    var typed by remember { mutableStateOf("") }
    if (confirm) TbnDialog(
        onDismissRequest = { confirm = false; typed = "" },
        title = { Text("This cannot be undone", style = MaterialTheme.typography.titleMedium) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(Space.md)) {
                Text("Type your username to delete the account and everything in it.", style = MaterialTheme.typography.bodyMedium)
                CompactField(typed, { typed = it }, username, Modifier.fillMaxWidth())
            }
        },
        confirmButton = {
            TbnTextButton(enabled = username.isNotEmpty() && typed.trim() == username, onClick = {
                confirm = false
                scope.launch {
                    try {
                        account.deleteAccount(reason.trim())
                        onDeleted()
                    } catch (e: Exception) {
                        error = e.friendly()
                    }
                }
            }) { Text("Delete", color = p.error) }
        },
        dismissButton = { TbnTextButton({ confirm = false }) { Text("Cancel") } },
    )
}

@Composable
private fun StorageScreen(storage: Storage, onBack: () -> Unit) {
    HideNav()
    val p = LocalPalette.current
    val scope = rememberCoroutineScope()
    var items by remember { mutableStateOf<List<StorageItem>?>(null) }
    LaunchedEffect(Unit) { items = storage.usage() }
    Column(Modifier.fillMaxSize().background(p.background)) {
        TopBar("Storage", onBack)
        Column(Modifier.padding(horizontal = Space.lg)) {
            SectionHeader("On this device")
            Group {
                items?.forEachIndexed { i, s ->
                    if (i > 0) Divider()
                    ListRow(s.name, null, {}, value = android.text.format.Formatter.formatShortFileSize(LocalContext.current, s.bytes), trailing = {
                        if (s.clearable) IconAction(Icons.Rounded.DeleteSweep, "Clear ${s.name}", {
                            scope.launch {
                                storage.clear(s.name)
                                items = storage.usage()
                            }
                        }, tint = p.textSecondary)
                    })
                }
            }
        }
    }
}
