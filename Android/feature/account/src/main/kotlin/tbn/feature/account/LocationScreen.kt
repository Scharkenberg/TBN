package tbn.feature.account

import tbn.feature.shared.preciseLocation
import tbn.feature.shared.Located
import tbn.feature.shared.rememberLocationPermission
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import tbn.core.Account
import tbn.core.locationModes
import tbn.core.Moment
import tbn.design.*

private val labels = mapOf("real" to "Precise", "approximative" to "Approximate", "ghost" to "Hidden")

@Composable
fun LocationScreen(account: Account, locate: suspend () -> Located, onBack: () -> Unit) {
    val p = LocalPalette.current
    val context = LocalContext.current
    val prefs = remember { LocationPrefs(context) }
    var system by remember { mutableStateOf(prefs.system) }
    // As last read; then as the site has it.
    var display by remember { mutableStateOf(prefs.display.ifEmpty { null }) }
    var city by remember { mutableStateOf(prefs.city) }
    var sent by remember { mutableStateOf(prefs.updated) }
    var fix by remember { mutableStateOf(prefs.fix) }
    var attempts by remember { mutableStateOf(prefs.attempts) }
    LaunchedEffect(prefs) {
        prefs.changes.collect {
            city = prefs.city
            sent = prefs.updated
            fix = prefs.fix
            attempts = prefs.attempts
        }
    }
    val task = rememberTask()
    val busy by task::busy
    var error by task::error
    fun run(onFail: () -> Unit = {}, block: suspend () -> Unit) = task.run(onFail, block)
    // A failed first switch-on falls back to Fixed; a failed update leaves Device on.
    fun useDevice() {
        val was = system
        run({
            system = was
            prefs.system = was
        }) {
            system = true
            prefs.system = true
            val r = locate()
            error = if (r == Located.Hidden) "Hidden: not sent" else r.note
        }
    }
    val access = rememberLocationPermission { error = "Location access needed" }
    fun pickDevice() = access { useDevice() }
    LaunchedEffect(Unit) {
        run {
            display = account.locationDisplay().also {
                prefs.display = it
                prefs.displayRead = System.currentTimeMillis()
            }
        }
    }
    Column(Modifier.fillMaxSize().background(p.background)) {
        TopBar("Location", onBack, loading = busy)
        Notice(error, error = true)
        Column(Modifier.verticalScroll(rememberScrollState()).readable().padding(start = Space.lg, end = Space.lg, bottom = Space.lg + LocalBottomInset.current)) {
            SectionHeader("Source")
            ChoiceList(listOf(true to "Device", false to "Fixed"), system, { device ->
                if (device) pickDevice()
                else {
                    val was = system
                    system = false
                    prefs.system = false
                    run({
                        system = was
                        prefs.system = was
                    }) { account.disableGeoloc() }
                }
            })
            Column(Modifier.padding(start = Space.row, end = Space.row, top = Space.sm)) {
                // Approximate access: Android refreshes the position itself, at most every 10 min.
                Note(if (!system) "Long press the map to set it" else if (context.preciseLocation()) "Sent on open and refresh" else "Approximate, every 10 min")
                if (!system && city.isNotEmpty()) Note(city)
            }
            if (system) {
                Spacer(Modifier.height(Space.lg))
                val last = listOfNotNull(city, if (sent > 0) Moment(sent, sent).label(short = true) else null, if (sent > 0) fix else null).filter { it.isNotEmpty() }.joinToString(" · ")
                Group { ListRow("Update now", { pickDevice() }, value = last.ifEmpty { null }, stacked = true) }
            }
            SectionHeader("Shown on the map")
            ChoiceList(locationModes.map { it to labels.getValue(it) }, display, { mode ->
                val was = display
                display = mode
                prefs.display = mode
                run({
                    display = was
                    prefs.display = was.orEmpty()
                }) { account.setLocationDisplay(mode) }
            })
            if (system && attempts.isNotEmpty()) {
                SectionHeader("Last updates")
                Group {
                    Column(Modifier.padding(horizontal = Space.row, vertical = Space.lg), verticalArrangement = Arrangement.spacedBy(Space.sm)) {
                        attempts.forEach { (at, line) -> Note("${Moment(at, at).label(short = true)} $line") }
                    }
                }
            }
        }
    }
}

@Composable
private fun Note(text: String) = Text(text, style = MaterialTheme.typography.bodySmall, color = LocalPalette.current.textSecondary)
