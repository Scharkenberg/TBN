package tbn.feature.account

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.text.format.Formatter
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.wrapContentWidth
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextAlign
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import tbn.core.Account
import tbn.core.Albums
import tbn.core.ListKind
import tbn.core.Storage
import tbn.core.StorageItem
import tbn.core.friendly
import tbn.design.CompactField
import tbn.design.Divider
import tbn.design.Group
import tbn.design.HideNav
import tbn.design.ListRow
import tbn.design.LocalBottomInset
import tbn.design.LocalPalette
import tbn.design.LocalUiPrefs
import tbn.design.Notice
import tbn.design.Pushed
import tbn.design.ReadableWidth
import tbn.design.RowEnd
import tbn.design.SectionHeader
import tbn.design.Space
import tbn.design.TbnDialog
import tbn.design.TbnTextButton
import tbn.design.ThemeChoice
import tbn.design.ToggleRow
import tbn.design.TopBar

private enum class Page { Edit, Albums, SiteSettings, Location, Theme, Delete, Storage }

private fun Context.open(url: String) {
    try {
        startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
    } catch (e: ActivityNotFoundException) {
    }
}

/** A scrolling page body with one left edge for headers and groups. */
@Composable
private fun Body(content: @Composable ColumnScope.() -> Unit) = Column(
    Modifier.fillMaxWidth().wrapContentWidth().widthIn(max = ReadableWidth).verticalScroll(rememberScrollState())
        .padding(start = Space.lg, end = Space.lg, bottom = Space.lg + LocalBottomInset.current),
    content = content,
)

@Composable
fun SettingsScreen(
    account: Account,
    albums: Albums,
    storage: Storage,
    version: String,
    live: Boolean,
    onLive: (Boolean) -> Unit,
    onProfile: () -> Unit,
    onSignOut: () -> Unit,
    onList: (ListKind) -> Unit,
    onFavorites: () -> Unit,
) {
    var page by rememberSaveable { mutableStateOf<Page?>(null) }
    val prefs = LocalUiPrefs.current
    val p = LocalPalette.current
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    var available by remember { mutableStateOf<Boolean?>(null) }
    var invisible by remember { mutableStateOf<Boolean?>(null) }
    var discreet by remember { mutableStateOf<Boolean?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    var notice by remember { mutableStateOf<String?>(null) }
    var signOut by remember { mutableStateOf(false) }
    fun run(onFail: () -> Unit = {}, block: suspend () -> Unit) = scope.launch {
        error = null
        try {
            block()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            onFail()
            error = e.friendly()
        }
    }
    /** Shows the change at once and rolls it back on failure. */
    fun set(v: Boolean, show: (Boolean?) -> Unit, save: suspend (Boolean) -> Unit) {
        show(v)
        run({ show(!v) }) { save(v) }
    }
    LaunchedEffect(Unit) {
        run {
            available = account.availableNow()
            invisible = account.invisible()
            discreet = account.discreet()
        }
    }
    Column(Modifier.fillMaxSize()) {
        TopBar("Settings")
        Notice(error, error = true)
        Notice(notice) { notice = null }
        Body {
            SectionHeader("Status")
            Group {
                ToggleRow("Available now", available) { v -> set(v, { available = it }, account::setAvailableNow) }
                Divider()
                ToggleRow("Invisible", invisible) { v -> set(v, { invisible = it }, account::setInvisible) }
                Divider()
                ToggleRow("Discreet mode", discreet) { v -> set(v, { discreet = it }, account::setDiscreet) }
            }
            SectionHeader("Profile")
            Group {
                ListRow("My profile", onProfile, end = RowEnd.Push)
                Divider()
                ListRow("Edit profile", { page = Page.Edit }, end = RowEnd.Push)
                Divider()
                ListRow("Media", { page = Page.Albums }, end = RowEnd.Push)
                Divider()
                ListRow("Location", { page = Page.Location }, end = RowEnd.Push)
                Divider()
                ListRow("Show or hide my age", { run { notice = account.toggleHideAge() } }, value = "Premium")
            }
            SectionHeader("People")
            Group {
                ListRow("Visits", { onList(ListKind.Visits) }, end = RowEnd.Push)
                Divider()
                ListRow("Favorites", onFavorites, end = RowEnd.Push)
                Divider()
                ListRow("Blocklist", { onList(ListKind.Blocked) }, end = RowEnd.Push)
            }
            SectionHeader("App")
            Group {
                ListRow("Theme", { page = Page.Theme }, value = prefs.choice.label, end = RowEnd.Push)
                Divider()
                ToggleRow("Live messages", live, onLive)
                Divider()
                ToggleRow("Effects", prefs.effects, prefs::setEffects)
                Divider()
                ListRow("Site settings", { page = Page.SiteSettings }, end = RowEnd.Push)
                Divider()
                ListRow("Storage", { page = Page.Storage }, end = RowEnd.Push)
            }
            SectionHeader("Account")
            Group {
                ListRow("Export my data", { context.open("https://www.theblowers.com/en/export-datas") }, end = RowEnd.External)
                Divider()
                ListRow("Sign out", { signOut = true }, color = p.error)
                Divider()
                ListRow("Delete account", { page = Page.Delete }, color = p.error, end = RowEnd.Push)
            }
            Text("TB $version", Modifier.fillMaxWidth().padding(top = Space.lg), style = MaterialTheme.typography.labelSmall, color = p.textSecondary, textAlign = TextAlign.Center)
            // LGPL notice for the bundled encoder; its licence ships in the APK (assets/licenses/LAME-COPYING.txt).
            TbnTextButton({ context.open("https://lame.sourceforge.io") }, Modifier.fillMaxWidth(), color = p.textSecondary) {
                Text("Voice messages: LAME 3.100, LGPL 2", style = MaterialTheme.typography.labelSmall)
            }
        }
    }
    if (signOut) TbnDialog("Sign out?", { signOut = false }, confirm = "Sign out", destructive = true, onConfirm = {
        signOut = false
        onSignOut()
    })
    Pushed(page, { page = null }) { pg ->
        when (pg) {
            Page.Edit -> FormScreen("Edit profile", account::profileForm, account::saveProfile) { page = null }
            Page.SiteSettings -> FormScreen("Site settings", account::settingsForm, account::saveSettings, { v -> v["daltonien"]?.let { prefs.setColorblind(it == "1") } }) { page = null }
            Page.Albums -> AlbumsScreen(albums) { page = null }
            Page.Location -> LocationScreen(account) { page = null }
            Page.Theme -> ThemeScreen { page = null }
            Page.Delete -> DeleteAccountScreen(account, { page = null }, onSignOut)
            Page.Storage -> StorageScreen(storage) { page = null }
        }
    }
}

@Composable
private fun ThemeScreen(onBack: () -> Unit) {
    HideNav()
    val prefs = LocalUiPrefs.current
    val p = LocalPalette.current
    Column(Modifier.fillMaxSize().background(p.background)) {
        TopBar("Theme", onBack)
        Body {
            SectionHeader("Theme")
            Group {
                ThemeChoice.entries.forEachIndexed { i, c ->
                    if (i > 0) Divider()
                    ListRow(c.label, { prefs.choose(c) }, trailing = { if (prefs.choice == c) Icon(Icons.Rounded.Check, "Selected", tint = p.accent) })
                }
            }
        }
    }
}

@Composable
private fun DeleteAccountScreen(account: Account, onBack: () -> Unit, onDeleted: () -> Unit) {
    HideNav()
    val p = LocalPalette.current
    val scope = rememberCoroutineScope()
    var reason by rememberSaveable { mutableStateOf("") }
    var typed by rememberSaveable { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    Column(Modifier.fillMaxSize().background(p.background)) {
        TopBar("Delete account", onBack, loading = busy)
        Notice(error, error = true)
        Body {
            Column(Modifier.padding(top = Space.lg), verticalArrangement = Arrangement.spacedBy(Space.md)) {
                Text("Your profile, media and messages are removed from the site. Your email cannot sign up again for 30 days.", style = MaterialTheme.typography.bodyMedium)
                CompactField(reason, { reason = it }, "Reason (optional)", Modifier.fillMaxWidth(), singleLine = false, maxLines = 5)
                CompactField(typed, { typed = it }, "Type DELETE", Modifier.fillMaxWidth())
                TbnTextButton({
                    busy = true
                    error = null
                    scope.launch {
                        try {
                            account.deleteAccount(reason.trim())
                            onDeleted()
                        } catch (e: CancellationException) {
                            throw e
                        } catch (e: Exception) {
                            error = e.friendly()
                        } finally {
                            busy = false
                        }
                    }
                }, Modifier.fillMaxWidth(), enabled = typed.trim() == "DELETE" && !busy, color = p.error) { Text("Delete account") }
            }
        }
    }
}

@Composable
private fun StorageScreen(storage: Storage, onBack: () -> Unit) {
    HideNav()
    val p = LocalPalette.current
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var items by remember { mutableStateOf<List<StorageItem>?>(null) }
    LaunchedEffect(Unit) { items = storage.usage() }
    Column(Modifier.fillMaxSize().background(p.background)) {
        TopBar("Storage", onBack, loading = items == null)
        Body {
            SectionHeader("On this device")
            Group {
                items?.forEachIndexed { i, s ->
                    if (i > 0) Divider()
                    val clear = s.clear
                    ListRow(s.name, null, value = Formatter.formatShortFileSize(context, s.bytes), trailing = {
                        if (clear != null) TbnTextButton({
                            scope.launch {
                                clear()
                                items = storage.usage()
                            }
                        }, Modifier.padding(start = Space.sm), color = p.accent) { Text("Clear") }
                    })
                }
            }
        }
    }
}
