package tbn.feature.account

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
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.media3.exoplayer.source.MediaSource
import kotlinx.coroutines.launch
import tbn.core.Account
import tbn.core.Albums
import tbn.core.ListKind
import tbn.core.Storage
import tbn.core.StorageItem
import tbn.design.*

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
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    var available by remember { mutableStateOf<Boolean?>(null) }
    var invisible by remember { mutableStateOf<Boolean?>(null) }
    var discreet by remember { mutableStateOf<Boolean?>(null) }
    var premium by remember { mutableStateOf(false) }
    var ageShown by remember { mutableStateOf<Boolean?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    var signOut by remember { mutableStateOf(false) }
    fun run(onFail: () -> Unit = {}, block: suspend () -> Unit) = scope.launch {
        error = null
        attempt({
            onFail()
            error = it
        }) { block() }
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
                ToggleRow("Available now", available, { v -> set(v, { available = it }, account::setAvailableNow) })
                Divider()
                ToggleRow("Invisible", invisible, { v -> set(v, { invisible = it }, account::setInvisible) })
                Divider()
                ToggleRow("Discreet mode", discreet, { v ->
                    set(v, {
                        discreet = it
                        if (it != null) prefs.discreet.set(it)
                    }, account::setDiscreet)
                })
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
                // Hiding the age is a premium option: without premium the switch shows the state and stays put.
                ToggleRow("Show my age", ageShown, { v -> set(v, { ageShown = it }, account::setAgeShown) }, enabled = premium, premium = true)
            }
            SectionHeader("People")
            Group {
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
                ToggleRow("Effects", prefs.effects.on, prefs.effects::set)
                Divider()
                ToggleRow("Favorites first on the map", prefs.mapFavoritesFirst.on, prefs.mapFavoritesFirst::set)
                Divider()
                ListRow("Site settings", { page = Page.SiteSettings }, end = RowEnd.Push)
                Divider()
                ListRow("Storage", { page = Page.Storage }, end = RowEnd.Push)
                Divider()
                ListRow("App lock", { page = Page.Lock }, value = lock.method.label, end = RowEnd.Push)
                // On demand, one tap away while the lock is set.
                if (lock.method != AppLock.Method.Off) {
                    Divider()
                    ListRow("Lock now", lock::lock)
                }
            }
            SectionHeader("About")
            Group {
                ListRow("Help and contact", { context.open("https://www.theblowers.com/en/help-contact") }, end = RowEnd.External)
                Divider()
                ListRow("Terms of use", { context.open("https://www.theblowers.com/en/infos-cgu") }, end = RowEnd.External)
            }
            SectionHeader("Account")
            Group {
                ListRow("Export data", { context.open("https://www.theblowers.com/en/export-datas") }, end = RowEnd.External)
                Divider()
                ListRow("Sign out", { signOut = true })
            }
            Spacer(Modifier.height(Space.xl))
            Group { ListRow("Delete account", { page = Page.Delete }, color = p.error, end = RowEnd.Push) }
            // The version opens the credits beneath it.
            var credits by rememberSaveable { mutableStateOf(false) }
            Text(
                "TwoBalloons $version", Modifier.fillMaxWidth().padding(top = Space.lg).clip(CardShape).clickable(onClickLabel = if (credits) "Hide credits" else "Credits") { credits = !credits }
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
            Page.SiteSettings -> FormScreen("Site settings", account::settingsForm, account::saveSettings, { v -> v["daltonien"]?.let { prefs.colorblind.set(it == "1") } }) { page = null }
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
    val scope = rememberCoroutineScope()
    var reason by rememberSaveable { mutableStateOf("") }
    var typed by rememberSaveable { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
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
                        busy = true
                        error = null
                        scope.launch {
                            try {
                                attempt({ error = it }) {
                                    account.deleteAccount(reason.trim())
                                    onDeleted()
                                }
                            } finally {
                                busy = false
                            }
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

/** The app lock's settings: method, when it locks, biometrics with the PIN, and locking now. */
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
                    ListRow("Lock now", lock::lock)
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
