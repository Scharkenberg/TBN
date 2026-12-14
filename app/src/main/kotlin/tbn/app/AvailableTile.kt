package tbn.app

import android.service.quicksettings.Tile
import android.service.quicksettings.TileService
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch

class AvailableTile : TileService() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private val site get() = (application as App).site

    private fun show(on: Boolean) {
        qsTile.state = if (on) Tile.STATE_ACTIVE else Tile.STATE_INACTIVE
        qsTile.label = "Available now"
        qsTile.updateTile()
    }

    override fun onStartListening() {
        scope.launch {
            if (site.session.myUid.isEmpty() && !site.resume()) return@launch
            show(site.availableNow())
        }
    }

    override fun onDestroy() {
        scope.cancel()
        super.onDestroy()
    }

    override fun onClick() {
        val on = qsTile.state != Tile.STATE_ACTIVE
        show(on)
        scope.launch {
            if (site.session.myUid.isEmpty()) site.resume()
            site.setAvailableNow(on)
        }
    }
}
