package tbn.feature.account

import android.Manifest
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import tbn.core.Account
import tbn.core.friendly
import tbn.core.locationModes
import tbn.design.Group
import tbn.design.HideNav
import tbn.design.ListRow
import tbn.design.LocalBottomInset
import tbn.design.LocalPalette
import tbn.design.Notice
import tbn.design.SectionHeader
import tbn.design.Segmented
import tbn.design.Space
import tbn.design.TopBar

private val labels = mapOf("real" to "Precise", "approximative" to "Approximate", "ghost" to "Hidden")

@Composable
fun LocationScreen(account: Account, onBack: () -> Unit) {
    HideNav()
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
            block()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            onFail()
            error = e.friendly()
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
        if (!syncDeviceLocation(context, account, force = true)) error = "No location yet"
        city = prefs.city
    }
    val ask = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) useDevice() else error = "Location access needed"
    }
    fun pickDevice() {
        if (hasLocationPermission(context)) useDevice() else ask.launch(Manifest.permission.ACCESS_COARSE_LOCATION)
    }
    LaunchedEffect(Unit) { run { display = account.locationDisplay().also { prefs.display = it } } }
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
