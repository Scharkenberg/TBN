package tbn.feature.account

import android.Manifest
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import kotlinx.coroutines.launch
import tbn.core.Account
import tbn.core.locationModes
import tbn.design.*

private val labels = mapOf("real" to "Precise", "approximative" to "Approximate", "ghost" to "Hidden")

@Composable
fun LocationScreen(account: Account, onBack: () -> Unit) {
    val p = LocalPalette.current
    val context = LocalContext.current
    val prefs = remember { LocationPrefs(context) }
    val scope = rememberCoroutineScope()
    var system by remember { mutableStateOf(prefs.system) }
    var display by remember { mutableStateOf<String?>(null) }
    var city by remember { mutableStateOf(prefs.city) }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    fun run(onFail: () -> Unit = {}, block: suspend () -> Unit) = scope.launch {
        busy = true
        error = null
        try {
            attempt({
                onFail()
                error = it
            }) { block() }
        } finally {
            busy = false
        }
    }
    fun useDevice() = run({
        system = false
        prefs.system = false
    }) {
        system = true
        prefs.system = true
        when {
            !context.locationOn() -> error = "Location is off on the phone"
            prefs.display == "ghost" -> error = "Hidden on the map: not sent"
            !syncDeviceLocation(context, account, force = true) -> error = "No fix yet: try again outdoors or in a moment"
        }
        city = prefs.city
    }
    val coarse = rememberPermission(Manifest.permission.ACCESS_COARSE_LOCATION) { error = "Location access needed" }
    fun pickDevice() = coarse { useDevice() }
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
        Column(Modifier.verticalScroll(rememberScrollState()).padding(start = Space.lg, end = Space.lg, bottom = Space.lg + LocalBottomInset.current)) {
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
                listOfNotNull(if (system) "Sent when you open the app" else "Long press the map to set it", city.ifEmpty { null }).joinToString(" · "),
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
