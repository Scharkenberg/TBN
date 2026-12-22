package tbn.feature.account

import tbn.feature.shared.preciseLocation
import tbn.feature.shared.locationOn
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
import tbn.design.*

private val labels = mapOf("real" to "Precise", "approximative" to "Approximate", "ghost" to "Hidden")

@Composable
fun LocationScreen(account: Account, onBack: () -> Unit) {
    val p = LocalPalette.current
    val context = LocalContext.current
    val prefs = remember { LocationPrefs(context) }
    var system by remember { mutableStateOf(prefs.system) }
    var display by remember { mutableStateOf<String?>(null) }
    var city by remember { mutableStateOf(prefs.city) }
    var sent by remember { mutableStateOf(prefs.updated) }
    var fix by remember { mutableStateOf(prefs.fix) }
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
            when {
                !context.locationOn() -> error = "Location is off on the phone"
                prefs.display == "ghost" -> error = "Hidden on the map: not sent"
                syncDeviceLocation(context, account, force = true) == null -> error = "No fix yet: try again outdoors or in a moment"
            }
            city = prefs.city
            sent = prefs.updated
            fix = prefs.fix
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
            Segmented(listOf(true to "Device", false to "Fixed"), system, { device ->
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
            Text(
                listOfNotNull(
                    if (system) "Sent when you open the app or refresh" else "Long press the map to set it", city.ifEmpty { null },
                    // Approximate access: Android refreshes the position itself, at most every 10 min.
                    if (system && !context.preciseLocation()) "approximate, renewed every 10 min" else null,
                    if (system && sent > 0) listOfNotNull(hhmm(sent), fix.ifEmpty { null }).joinToString(" · ") else null,
                ).joinToString(" · "),
                Modifier.padding(horizontal = Space.row, vertical = Space.sm), style = MaterialTheme.typography.bodySmall, color = p.textSecondary,
            )
            if (system) Group { ListRow("Update now", { pickDevice() }) }
            SectionHeader("Shown on the map")
            Segmented(locationModes.map { it to labels.getValue(it) }, display, { mode ->
                val was = display
                display = mode
                prefs.display = mode
                run({
                    display = was
                    prefs.display = was.orEmpty()
                }) { account.setLocationDisplay(mode) }
            })
        }
    }
}
