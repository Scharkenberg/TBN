package tbn.feature.account

import tbn.design.Space
import tbn.core.friendly
import tbn.design.LocalBottomInset
import android.Manifest
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.EditLocationAlt
import androidx.compose.material.icons.rounded.GpsFixed
import androidx.compose.material.icons.rounded.MyLocation
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.VisibilityOff
import androidx.compose.material.icons.rounded.BlurOn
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
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch
import tbn.core.Account
import tbn.design.HideNav
import tbn.design.IconAction
import tbn.design.Level
import tbn.design.LocalPalette
import tbn.design.Pill
import tbn.design.SectionHeader
import tbn.design.TopBar
import tbn.design.layer

private val displays = listOf("real" to "Precise", "approximative" to "Approximate", "ghost" to "Hidden")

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
    var status by remember { mutableStateOf<String?>(null) }
    fun run(block: suspend () -> Unit) = scope.launch {
        try {
            block()
            status = null
        } catch (e: Exception) {
            status = e.friendly()
        }
    }
    val ask = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        if (hasLocationPermission(context)) run {
            syncDeviceLocation(context, account, force = true)
            city = prefs.city
        } else status = "Location permission denied"
    }
    LaunchedEffect(Unit) { run { display = account.locationDisplay().also { prefs.display = it } } }
    Column(Modifier.fillMaxSize().background(p.background)) {
        TopBar("Location", onBack)
        Column(Modifier.verticalScroll(rememberScrollState()).padding(start = Space.lg, end = Space.lg, bottom = Space.lg + LocalBottomInset.current)) {
            SectionHeader("Source")
            Column(Modifier.fillMaxWidth().layer(Level.Card).padding(Space.lg), verticalArrangement = Arrangement.spacedBy(Space.md)) {
                Row(horizontalArrangement = Arrangement.spacedBy(Space.sm)) {
                    Pill(system, "Device location", {
                        system = true
                        prefs.system = true
                        ask.launch(arrayOf(Manifest.permission.ACCESS_COARSE_LOCATION, Manifest.permission.ACCESS_FINE_LOCATION))
                    }, icon = Icons.Rounded.MyLocation)
                    Pill(!system, "Fixed position", {
                        system = false
                        prefs.system = false
                        run { account.disableGeoloc() }
                    }, icon = Icons.Rounded.EditLocationAlt)
                }
                Row(Modifier.height(32.dp), verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                    Text(
                        if (system) "Updated when you open the app${if (city.isNotEmpty()) " · $city" else ""}" else "Long-press the map to place yourself${if (city.isNotEmpty()) " · $city" else ""}",
                        Modifier.weight(1f), style = MaterialTheme.typography.bodySmall, color = p.textSecondary,
                    )
                    if (system) IconAction(Icons.Rounded.Refresh, "Update now", { ask.launch(arrayOf(Manifest.permission.ACCESS_COARSE_LOCATION, Manifest.permission.ACCESS_FINE_LOCATION)) }, tint = p.textSecondary)
                }
            }
            SectionHeader("Shown to others on the map")
            Column(Modifier.fillMaxWidth().layer(Level.Card).padding(Space.lg), verticalArrangement = Arrangement.spacedBy(Space.md)) {
                Row(horizontalArrangement = Arrangement.spacedBy(Space.sm)) {
                    displays.forEach { (mode, label) ->
                        Pill(display == mode, label, { display = mode; prefs.display = mode; run { account.setLocationDisplay(mode) } },
                            icon = when (mode) { "real" -> Icons.Rounded.GpsFixed; "approximative" -> Icons.Rounded.BlurOn; else -> Icons.Rounded.VisibilityOff })
                    }
                }
                Text(
                    when (display) {
                        "real" -> "Members see your exact position."
                        "approximative" -> "Your position is deliberately blurred."
                        "ghost" -> "You do not appear on the map."
                        else -> "Loading…"
                    },
                    style = MaterialTheme.typography.bodySmall, color = p.textSecondary,
                )
            }
            status?.let { Text(it, Modifier.padding(Space.lg), color = p.error, style = MaterialTheme.typography.bodySmall) }
        }
    }
}
