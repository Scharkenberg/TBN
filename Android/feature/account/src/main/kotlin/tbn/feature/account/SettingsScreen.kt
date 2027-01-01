package tbn.feature.account

import tbn.feature.shared.Located
import androidx.compose.material.icons.rounded.Bolt
import androidx.compose.material.icons.rounded.CloudDownload
import androidx.compose.material.icons.rounded.Visibility
import androidx.compose.material.icons.rounded.VisibilityOff
import androidx.compose.material.icons.rounded.BlurOn
import androidx.compose.material.icons.rounded.Person
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.PhotoLibrary
import androidx.compose.material.icons.rounded.Place
import androidx.compose.material.icons.rounded.Cake
import androidx.compose.material.icons.rounded.Block
import androidx.compose.material.icons.rounded.Palette
import androidx.compose.material.icons.rounded.NotificationAdd
import androidx.compose.material.icons.rounded.NotificationsActive
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.Map
import androidx.compose.material.icons.rounded.RocketLaunch
import androidx.compose.material.icons.rounded.Shield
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
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.text.format.Formatter
import androidx.compose.animation.AnimatedVisibility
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
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.media3.exoplayer.source.MediaSource
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext
import tbn.core.Account
import tbn.core.Albums
import tbn.core.ListKind
import tbn.core.Moment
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
    Modifier.verticalScroll(scroll).readable()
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
    /** The site's own pushes, null where the phone cannot get them; the last one that came, and what was new then. */
    push: StateFlow<Boolean>?,
    lastPush: StateFlow<Pair<Long, String>>,
    onPush: suspend (Boolean) -> Unit,
    onNotifyOpen: (Boolean) -> Unit,
    onProfile: () -> Unit,
    onSignOut: () -> Unit,
    onList: (ListKind) -> Unit,
    lock: AppLock,
    locate: suspend () -> Located,
) {
    var page by rememberSaveable { mutableStateOf<Page?>(null) }
    val prefs = LocalUiPrefs.current
    val p = LocalPalette.current
    val context = LocalContext.current
    // As last known from the first frame, then as the site has them.
    val known = remember { account.lastSwitches() }
    val available = remember { mutableStateOf(known.available) }
    val invisible = remember { mutableStateOf(known.invisible) }
    val discreet = remember { mutableStateOf<Boolean?>(prefs.discreet.on) }
    var premium by remember { mutableStateOf(known.premium) }
    val ageShown = remember { mutableStateOf(known.ageShown) }
    val task = rememberTask()
    var error by task::error
    var signOut by remember { mutableStateOf(false) }
    fun run(onFail: () -> Unit = {}, block: suspend () -> Unit) = task.run(onFail, block)
    /** Shows the change at once and rolls it back on failure; leaving the page does not stop the saving. */
    fun set(v: Boolean, show: (Boolean?) -> Unit, save: suspend (Boolean) -> Unit) {
        show(v)
        run({ show(!v) }) { withContext(NonCancellable) { save(v) } }
    }
    /** The site's answer takes the switch's place, unless the user moved it meanwhile. */
    suspend fun MutableState<Boolean?>.read(ask: suspend () -> Boolean, mirror: (Boolean) -> Unit = {}) {
        val was = value
        val now = ask()
        if (value != was) return
        value = now
        mirror(now)
    }
    // Asked again when the connection returns, or on a tap on the error: a switch never stays dead.
    var tries by remember { mutableIntStateOf(0) }
    val online = LocalOnline.current
    OnChange(online) { if (online) tries++ }
    OnShownAgain { tries++ }
    LaunchedEffect(tries) {
        // The status call and the settings page (one page, read once, answers the three below) side by side.
        run { available.read(account::availableNow) }
        run {
            invisible.read(account::invisible)
            // Mirrored locally: the app blurs pictures and quiets notifications with it.
            discreet.read(account::discreet, prefs::setDiscreet)
            premium = account.premium()
            // A page of its own, for a switch only premium has.
            if (premium) ageShown.read(account::ageShown)
        }
    }
    val scroll = rememberScrollState()
    OnTabReselect {
        page = null
        scroll.animateScrollTo(0)
    }
    val me: @Composable () -> Unit = {
        SectionHeader("Status")
        Group {
            ToggleRow("Available now", available.value, { v -> set(v, { available.value = it }, account::setAvailableNow) }, icon = Icons.Rounded.Bolt)
            Divider()
            ToggleRow("Invisible", invisible.value, { v -> set(v, { invisible.value = it }, account::setInvisible) }, icon = Icons.Rounded.VisibilityOff)
            Divider()
            ToggleRow("Show my visits", prefs.showVisits.on, prefs.showVisits::set, icon = Icons.Rounded.Visibility)
            Divider()
            ToggleRow("Discreet mode", discreet.value, { v ->
                // Blurred at once, plain only when the site has it.
                set(v, {
                    discreet.value = it
                    if (v) prefs.setDiscreet(it == true)
                }) {
                    account.setDiscreet(it)
                    prefs.setDiscreet(it)
                }
            }, icon = Icons.Rounded.BlurOn)
        }
        SectionHeader("Me")
        Group {
            ListRow("My profile", onProfile, end = RowEnd.Push, icon = Icons.Rounded.Person)
            Divider()
            ListRow("Edit profile", { page = Page.Edit }, end = RowEnd.Push, icon = Icons.Rounded.Edit)
            Divider()
            ListRow("Media", { page = Page.Albums }, end = RowEnd.Push, icon = Icons.Rounded.PhotoLibrary)
            Divider()
            ListRow("Location", { page = Page.Location }, end = RowEnd.Push, icon = Icons.Rounded.Place)
            Divider()
            // Hiding the age is a premium option: without premium the switch stays put.
            ToggleRow("Show my age", ageShown.value, { v -> set(v, { ageShown.value = it }, account::setAgeShown) }, enabled = premium, premium = true, icon = Icons.Rounded.Cake)
            Divider()
            ListRow("Blocklist", { onList(ListKind.Blocked) }, end = RowEnd.Push, icon = Icons.Rounded.Block)
        }
    }
    val app: @Composable () -> Unit = {
        SectionHeader("App")
        Group {
            ListRow("Theme", { page = Page.Theme }, value = prefs.choice.label, end = RowEnd.Push, icon = Icons.Rounded.Palette)
            Divider()
            ToggleRow("Live messages", live, onLive, icon = Icons.Rounded.NotificationsActive)
            Divider()
            if (push != null) {
                val on by push.collectAsStateWithLifecycle()
                val (at, what) = lastPush.collectAsStateWithLifecycle().value
                var moving by remember { mutableStateOf<Boolean?>(null) }
                ToggleRow("Push from the site", moving ?: on, { v ->
                    if (moving == null) {
                        moving = v
                        run { try { withContext(NonCancellable) { onPush(v) } } finally { moving = null } }
                    }
                }, icon = Icons.Rounded.CloudDownload, note = if (!on) "" else if (at == 0L) "None yet" else "Last: ${Moment(at, at).label(short = true)} · $what")
                Divider()
            }
            ToggleRow("Notify while open", prefs.notifyOpen.on, onNotifyOpen, icon = Icons.Rounded.NotificationAdd)
            Divider()
            ToggleRow("Effects", prefs.effects.on, prefs.effects::set, icon = Icons.Rounded.AutoAwesome)
            Divider()
            ToggleRow("Favorites first on the map", prefs.mapFavoritesFirst.on, prefs.mapFavoritesFirst::set, icon = Icons.Rounded.Map)
            Divider()
            ListRow("Site settings", { page = Page.SiteSettings }, end = RowEnd.Push, icon = Icons.Rounded.Tune)
            Divider()
            ListRow("Storage", { page = Page.Storage }, end = RowEnd.Push, icon = Icons.Rounded.Storage)
            Divider()
            ListRow("App lock", { page = Page.Lock }, value = lock.method.label, end = RowEnd.Push, icon = Icons.Rounded.Security)
            // On demand, one tap away while the lock is set.
            if (lock.method != AppLock.Method.Off) {
                Divider()
                ListRow("Lock now", lock::lock, icon = Icons.Rounded.Lock)
            }
        }
        SectionHeader("About")
        Group {
            ListRow("Help and contact", { context.open("$SITE/en/help-contact") }, end = RowEnd.External, icon = Icons.Rounded.SupportAgent)
            Divider()
            ListRow("Terms of use", { context.open("$SITE/en/infos-cgu") }, end = RowEnd.External, icon = Icons.Rounded.Description)
        }
        SectionHeader("Account")
        Group {
            ListRow("Export data", { context.open("$SITE/en/export-datas") }, end = RowEnd.External, icon = Icons.Rounded.Download)
            Divider()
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
        AnimatedVisibility(credits, enter = RevealIn, exit = RevealOut) {
            // LGPL notice for the bundled encoder; its licence ships in the APK (assets/licenses/LAME-COPYING.txt).
            TbnTextButton({ context.open("https://lame.sourceforge.io") }, Modifier.fillMaxWidth(), color = p.textSecondary) {
                Text("Voice messages: LAME 3.100, LGPL 2", style = MaterialTheme.typography.labelSmall)
            }
        }
    }
    // On a wide screen the sections take both columns, and a page opens over the second.
    val wide = isWide()
    val more = rememberScrollState()
    if (signOut) TbnDialog("Sign out?", { signOut = false }, confirm = "Sign out", onConfirm = {
        signOut = false
        onSignOut()
    })
    ListDetail(page, { page = null }, {
        Column {
            TopBar("")
            Body(more) { app() }
        }
    }, {
        Column(Modifier.fillMaxSize()) {
            TopBar("Settings")
            Notice(error, error = true) {
                error = null
                tries++
            }
            Body(scroll) {
                me()
                if (!wide) app()
            }
        }
    }) { pg ->
        when (pg) {
            Page.Edit -> FormScreen("Edit profile", account::profileForm, account::saveProfile) { page = null }
            Page.SiteSettings -> FormScreen("Site settings", account::settingsForm, account::saveSettings, { v ->
                // The two site settings that also act in the app.
                v["daltonien"]?.let { prefs.colorblind.set(it == "1") }
                v["chat_sound"]?.let { prefs.chatSound.set(it == "1") }
            }, {
                SectionHeader("Chat list")
                Group {
                    ToggleRow("Moderators on top", prefs.moderatorsFirst.on, prefs.moderatorsFirst::set, icon = Icons.Rounded.Shield)
                    Divider()
                    ToggleRow("Boosted chats on top", prefs.boostedFirst.on, prefs.boostedFirst::set, icon = Icons.Rounded.RocketLaunch)
                }
            }) { page = null }
            Page.Albums -> AlbumsScreen(albums, mediaSources) { page = null }
            Page.Location -> LocationScreen(account, locate) { page = null }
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
            Spacer(Modifier.height(Space.lg))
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
            Text(
                "Your profile, media and messages are removed from the site. Your email cannot sign up again for 30 days.",
                Modifier.padding(start = Space.row, end = Space.row, top = Space.xl, bottom = Space.lg), style = MaterialTheme.typography.bodyMedium, color = p.textSecondary,
            )
            Group {
                CompactField(reason, { reason = it }, "Optional", Modifier.fillMaxWidth(), label = "Reason", singleLine = false, maxLines = 5, boxed = false)
                Divider()
                CompactField(typed, { typed = it }, "", Modifier.fillMaxWidth(), label = "Type DELETE to confirm", boxed = false)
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
            items?.let { list -> Group {
                list.forEachIndexed { i, s ->
                    if (i > 0) Divider()
                    val clear = s.clear
                    ListRow(s.name, null, value = Formatter.formatShortFileSize(context, s.bytes), stacked = true, trailing = {
                        // Its label, not its padding, ends where the separators do.
                        if (clear != null) TbnTextButton({
                            task.run {
                                clear()
                                items = storage.usage()
                            }
                        }, Modifier.offset(x = Space.lg), enabled = s.bytes > 0, color = p.accentInk) { Text("Clear") }
                    })
                }
            } }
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
                if (lock.method == AppLock.Method.Pin) {
                    Spacer(Modifier.height(Space.lg))
                    Group {
                        if (context.hasBiometrics()) {
                            ToggleRow("Biometrics too", lock.biometric, lock::useBiometric)
                            Divider()
                        }
                        ListRow("Change PIN", { setting = true })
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
    TbnDialog("Set a PIN", onDone, modal = true, confirm = "Set", confirmEnabled = valid, onConfirm = {
        lock.setPin(first)
        onDone()
    }) {
        CompactField(first, { first = it.filter(Char::isDigit).take(8) }, "4 to 8 digits", Modifier.fillMaxWidth(), secret = true, keyboardOptions = digits.copy(imeAction = ImeAction.Next))
        Spacer(Modifier.height(Space.sm))
        CompactField(second, { second = it.filter(Char::isDigit).take(8) }, "Again", Modifier.fillMaxWidth(), secret = true, keyboardOptions = digits)
        if (second.length >= 4 && first != second) Text("PINs differ", Modifier.padding(top = Space.xs), color = LocalPalette.current.error, style = MaterialTheme.typography.bodySmall)
    }
}
