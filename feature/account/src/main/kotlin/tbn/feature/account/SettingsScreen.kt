package tbn.feature.account

import androidx.compose.material.icons.rounded.Bolt
import androidx.compose.material.icons.rounded.VisibilityOff
import androidx.compose.material.icons.rounded.BlurOn
import androidx.compose.material.icons.rounded.Person
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.PhotoLibrary
import androidx.compose.material.icons.rounded.Place
import androidx.compose.material.icons.rounded.Cake
import androidx.compose.material.icons.rounded.Favorite
import androidx.compose.material.icons.rounded.Block
import androidx.compose.material.icons.rounded.Palette
import androidx.compose.material.icons.rounded.NotificationsActive
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.Map
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material.icons.rounded.Storage
import androidx.compose.material.icons.rounded.Security
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.SupportAgent
import androidx.compose.material.icons.rounded.Description
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.DeleteForever
import androidx.compose.material.icons.automirrored.rounded.Logout
import androidx.compose.material.icons.Icons
import tbn.design.IconRowInset
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.text.format.Formatter
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.draw.clip
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.media3.exoplayer.source.MediaSource
import tbn.core.Account
import tbn.core.Albums
import tbn.core.ListKind
import tbn.core.SITE
import tbn.core.Storage
import tbn.core.StorageItem
import tbn.design.*
import tbn.design.R

private enum class Page { Edit, Albums, SiteSettings, Location, Theme, Delete, Storage, Lock }

private fun Context.open(url: String) {
    try {
        startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
    } catch (e: ActivityNotFoundException) {
    }
}

/** A scrolling page body with one left edge for headers and groups. */
@Composable
private fun Body(scroll: ScrollState = rememberScrollState(), content: @Composable ColumnScope.() -> Unit) = Column(
    Modifier.fillMaxWidth().wrapContentWidth().widthIn(max = ReadableWidth).verticalScroll(scroll)
        .padding(start = Space.lg, end = Space.lg, bottom = Space.lg + LocalBottomInset.current),
    content = content,
)

@Composable
fun SettingsScreen(
    account: Account,
    albums: Albums,
    mediaSources: (Boolean) -> MediaSource.Factory,
    storage: Storage,
    version: String,
    live: Boolean,
    onLive: (Boolean) -> Unit,
    onProfile: () -> Unit,
    onSignOut: () -> Unit,
    onList: (ListKind) -> Unit,
    lock: AppLock,
    onFavorites: () -> Unit,
) {
    var page by rememberSaveable { mutableStateOf<Page?>(null) }
    val prefs = LocalUiPrefs.current
    val p = LocalPalette.current
    val context = LocalContext.current
    var available by remember { mutableStateOf<Boolean?>(null) }
    var invisible by remember { mutableStateOf<Boolean?>(null) }
    var discreet by remember { mutableStateOf<Boolean?>(null) }
    var premium by remember { mutableStateOf(false) }
    var ageShown by remember { mutableStateOf<Boolean?>(null) }
    val task = rememberTask()
    var error by task::error
    var signOut by remember { mutableStateOf(false) }
    fun run(onFail: () -> Unit = {}, block: suspend () -> Unit) = task.run(onFail, block)
    /** Shows the change at once and rolls it back on failure. */
    fun set(v: Boolean, show: (Boolean?) -> Unit, save: suspend (Boolean) -> Unit) {
        show(v)
        run({ show(!v) }) { save(v) }
    }
    LaunchedEffect(Unit) {
        // The status call and the settings page (one page, read once, answers the three below) side by side.
        run { available = account.availableNow() }
        run {
            invisible = account.invisible()
            // Mirrored locally: the app blurs pictures and quiets notifications with it.
            discreet = account.discreet().also(prefs.discreet::set)
            premium = account.premium()
        }
        run { ageShown = account.ageShown() }
    }
    val scroll = rememberScrollState()
    OnTabReselect {
        page = null
        scroll.animateScrollTo(0)
    }
    Column(Modifier.fillMaxSize()) {
        TopBar("Settings")
        Notice(error, error = true)
        Body(scroll) {
            SectionHeader("Status")
            Group {
                ToggleRow("Available now", available, { v -> set(v, { available = it }, account::setAvailableNow) }, icon = Icons.Rounded.Bolt)
                Divider(IconRowInset)
                ToggleRow("Invisible", invisible, { v -> set(v, { invisible = it }, account::setInvisible) }, icon = Icons.Rounded.VisibilityOff)
                Divider(IconRowInset)
                ToggleRow("Discreet mode", discreet, { v ->
                    set(v, {
                        discreet = it
                        if (it != null) prefs.discreet.set(it)
                    }, account::setDiscreet)
                }, icon = Icons.Rounded.BlurOn)
            }
            SectionHeader("Profile")
            Group {
                ListRow("My profile", onProfile, end = RowEnd.Push, icon = Icons.Rounded.Person)
                Divider(IconRowInset)
                ListRow("Edit profile", { page = Page.Edit }, end = RowEnd.Push, icon = Icons.Rounded.Edit)
                Divider(IconRowInset)
                ListRow("Media", { page = Page.Albums }, end = RowEnd.Push, icon = Icons.Rounded.PhotoLibrary)
                Divider(IconRowInset)
                ListRow("Location", { page = Page.Location }, end = RowEnd.Push, icon = Icons.Rounded.Place)
                Divider(IconRowInset)
                // Hiding the age is a premium option: without premium the switch shows the state and stays put.
                ToggleRow("Show my age", ageShown, { v -> set(v, { ageShown = it }, account::setAgeShown) }, enabled = premium, premium = true, icon = Icons.Rounded.Cake)
            }
            SectionHeader("People")
            Group {
                ListRow("Favorites", onFavorites, end = RowEnd.Push, icon = Icons.Rounded.Favorite)
                Divider(IconRowInset)
                ListRow("Blocklist", { onList(ListKind.Blocked) }, end = RowEnd.Push, icon = Icons.Rounded.Block)
            }
            SectionHeader("App")
            Group {
                ListRow("Theme", { page = Page.Theme }, value = prefs.choice.label, end = RowEnd.Push, icon = Icons.Rounded.Palette)
                Divider(IconRowInset)
                ToggleRow("Live messages", live, onLive, icon = Icons.Rounded.NotificationsActive)
                Divider(IconRowInset)
                ToggleRow("Effects", prefs.effects.on, prefs.effects::set, icon = Icons.Rounded.AutoAwesome)
                Divider(IconRowInset)
                ToggleRow("Favorites first on the map", prefs.mapFavoritesFirst.on, prefs.mapFavoritesFirst::set, icon = Icons.Rounded.Map)
                Divider(IconRowInset)
                ListRow("Site settings", { page = Page.SiteSettings }, end = RowEnd.Push, icon = Icons.Rounded.Tune)
                Divider(IconRowInset)
                ListRow("Storage", { page = Page.Storage }, end = RowEnd.Push, icon = Icons.Rounded.Storage)
                Divider(IconRowInset)
                ListRow("App lock", { page = Page.Lock }, value = lock.method.label, end = RowEnd.Push, icon = Icons.Rounded.Security)
                // On demand, one tap away while the lock is set.
                if (lock.method != AppLock.Method.Off) {
                    Divider(IconRowInset)
                    ListRow("Lock now", lock::lock, icon = Icons.Rounded.Lock)
                }
            }
            SectionHeader("About")
            Group {
                ListRow("Help and contact", { context.open("$SITE/en/help-contact") }, end = RowEnd.External, icon = Icons.Rounded.SupportAgent)
                Divider(IconRowInset)
                ListRow("Terms of use", { context.open("$SITE/en/infos-cgu") }, end = RowEnd.External, icon = Icons.Rounded.Description)
            }
            SectionHeader("Account")
            Group {
                ListRow("Export data", { context.open("$SITE/en/export-datas") }, end = RowEnd.External, icon = Icons.Rounded.Download)
                Divider(IconRowInset)
                ListRow("Sign out", { signOut = true }, icon = Icons.AutoMirrored.Rounded.Logout)
            }
            Spacer(Modifier.height(Space.xl))
            Group { ListRow("Delete account", { page = Page.Delete }, color = p.error, end = RowEnd.Push, icon = Icons.Rounded.DeleteForever) }
            // The version opens the credits beneath it.
            var credits by rememberSaveable { mutableStateOf(false) }
            Text(
                stringResource(R.string.app_name) + " $version", Modifier.fillMaxWidth().padding(top = Space.lg).clip(CardShape).clickable(onClickLabel = if (credits) "Hide credits" else "Credits") { credits = !credits }
                    .padding(vertical = Space.xs),
                style = MaterialTheme.typography.labelSmall, color = p.textSecondary, textAlign = TextAlign.Center,
            )
            AnimatedVisibility(credits, enter = expandVertically(motion()) + fadeIn(motion()), exit = shrinkVertically(motion()) + fadeOut(motion())) {
                // LGPL notice for the bundled encoder; its licence ships in the APK (assets/licenses/LAME-COPYING.txt).
                TbnTextButton({ context.open("https://lame.sourceforge.io") }, Modifier.fillMaxWidth(), color = p.textSecondary) {
                    Text("Voice messages: LAME 3.100, LGPL 2", style = MaterialTheme.typography.labelSmall)
                }
            }
        }
    }
    if (signOut) TbnDialog("Sign out?", { signOut = false }, confirm = "Sign out", onConfirm = {
        signOut = false
        onSignOut()
    })
    Pushed(page, { page = null }) { pg ->
        when (pg) {
            Page.Edit -> FormScreen("Edit profile", account::profileForm, account::saveProfile) { page = null }
            Page.SiteSettings -> FormScreen("Site settings", account::settingsForm, account::saveSettings, { v ->
                // The two site settings that also act in the app.
                v["daltonien"]?.let { prefs.colorblind.set(it == "1") }
                v["chat_sound"]?.let { prefs.chatSound.set(it == "1") }
            }) { page = null }
            Page.Albums -> AlbumsScreen(albums, mediaSources) { page = null }
            Page.Location -> LocationScreen(account) { page = null }
            Page.Theme -> ThemeScreen { page = null }
            Page.Delete -> DeleteAccountScreen(account, { page = null }, onSignOut)
            Page.Storage -> StorageScreen(storage) { page = null }
            Page.Lock -> AppLockScreen(lock) { page = null }
        }
    }
}

@Composable
private fun ThemeScreen(onBack: () -> Unit) {
    val prefs = LocalUiPrefs.current
    val p = LocalPalette.current
    Column(Modifier.fillMaxSize().background(p.background)) {
        TopBar("Theme", onBack)
        Body {
            SectionHeader("Theme")
            ChoiceList(ThemeChoice.entries.map { it to it.label }, prefs.choice, prefs::choose)
        }
    }
}

@Composable
private fun DeleteAccountScreen(account: Account, onBack: () -> Unit, onDeleted: () -> Unit) {
    val p = LocalPalette.current
    var reason by rememberSaveable { mutableStateOf("") }
    var typed by rememberSaveable { mutableStateOf("") }
    val task = rememberTask(single = true)
    val busy by task::busy
    val error by task::error
    Column(Modifier.fillMaxSize().background(p.background)) {
        TopBar("Delete account", onBack, loading = busy)
        Notice(error, error = true)
        Body {
            SectionHeader("Your profile, media and messages are removed from the site. Your email cannot sign up again for 30 days.")
            Group {
                CompactField(reason, { reason = it }, "Optional", Modifier.fillMaxWidth(), label = "Reason", singleLine = false, maxLines = 5, boxed = false)
                Divider()
                CompactField(typed, { typed = it }, "DELETE", Modifier.fillMaxWidth(), label = "Type DELETE to confirm", boxed = false)
            }
            Spacer(Modifier.height(Space.xl))
            val ready = typed.trim() == "DELETE" && !busy
            Group {
                ListRow("Delete account", if (!ready) null else {
                    {
                        task.run {
                            account.deleteAccount(reason.trim())
                            onDeleted()
                        }
                    }
                }, color = if (ready) p.error else p.textSecondary)
            }
        }
    }
}

@Composable
private fun StorageScreen(storage: Storage, onBack: () -> Unit) {
    val p = LocalPalette.current
    val context = LocalContext.current
    val task = rememberTask()
    var items by remember { mutableStateOf<List<StorageItem>?>(null) }
    LaunchedEffect(Unit) { items = storage.usage() }
    Column(Modifier.fillMaxSize().background(p.background)) {
        TopBar("Storage", onBack, loading = items == null)
        Notice(task.error, error = true) { task.error = null }
        Body {
            SectionHeader("On this device")
            Group {
                items?.forEachIndexed { i, s ->
                    if (i > 0) Divider()
                    val clear = s.clear
                    ListRow(s.name, null, value = Formatter.formatShortFileSize(context, s.bytes), trailing = {
                        if (clear != null) TbnTextButton({
                            task.run {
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

/** The app lock's settings: method, when it locks, biometrics with the PIN. */
@Composable
private fun AppLockScreen(lock: AppLock, onBack: () -> Unit) {
    val p = LocalPalette.current
    val context = LocalContext.current
    var setting by remember { mutableStateOf(false) }
    var notice by remember { mutableStateOf<String?>(null) }
    // The phone's lock is checked once before it guards the app.
    val confirmPhone = rememberSystemAuth(lock) { ok -> if (ok) lock.usePhoneLock() else notice = "Not confirmed" }
    Column(Modifier.fillMaxSize().background(p.background)) {
        TopBar("App lock", onBack)
        Notice(notice, error = true)
        Body {
            SectionHeader("Unlock with")
            ChoiceList(AppLock.Method.entries.map { it to it.label }, lock.method, { m ->
                notice = null
                when (m) {
                    AppLock.Method.Off -> lock.off()
                    AppLock.Method.Pin -> setting = true
                    AppLock.Method.Phone -> if (context.hasPhoneLock()) confirmPhone(false) else notice = "Set a screen lock on the phone first"
                }
            })
            if (lock.method != AppLock.Method.Off) {
                SectionHeader("Lock")
                ChoiceList(AppLock.When.entries.map { it to it.label }, lock.whenLocked, lock::setWhen)
                Group {
                    if (lock.method == AppLock.Method.Pin && context.hasBiometrics()) {
                        ToggleRow("Biometrics too", lock.biometric, lock::useBiometric)
                        Divider()
                    }
                    if (lock.method == AppLock.Method.Pin) {
                        ListRow("Change PIN", { setting = true })
                        Divider()
                    }
                }
            }
        }
    }
    if (setting) PinSetup(lock) { setting = false }
}

/** A new PIN, 4 to 8 digits, typed twice. */
@Composable
private fun PinSetup(lock: AppLock, onDone: () -> Unit) {
    var first by remember { mutableStateOf("") }
    var second by remember { mutableStateOf("") }
    val digits = KeyboardOptions(keyboardType = KeyboardType.NumberPassword)
    val valid = first.length in 4..8 && first == second
    TbnDialog("Set a PIN", onDone, confirm = "Set", confirmEnabled = valid, onConfirm = {
        lock.setPin(first)
        onDone()
    }) {
        CompactField(first, { first = it.filter(Char::isDigit).take(8) }, "4 to 8 digits", Modifier.fillMaxWidth(), secret = true, keyboardOptions = digits)
        Spacer(Modifier.height(Space.sm))
        CompactField(second, { second = it.filter(Char::isDigit).take(8) }, "Again", Modifier.fillMaxWidth(), secret = true, keyboardOptions = digits)
        if (second.length >= 4 && first != second) Text("The two differ", Modifier.padding(top = Space.xs), color = LocalPalette.current.error, style = MaterialTheme.typography.bodySmall)
    }
}
