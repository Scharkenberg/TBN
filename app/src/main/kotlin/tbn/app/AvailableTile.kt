package tbn.app

import android.service.quicksettings.Tile
import android.service.quicksettings.TileService
import java.io.IOException
import kotlinx.coroutines.cancel
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.SupervisorJob
import tbn.design.attempt

class AvailableTile : TileService() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private val site get() = (application as App).site

    /** Opening the shade must not count as activity on the site. */
    private suspend fun ready() = site.session.uid.value.isNotEmpty() || (site.cachedUid() && site.resume(active = false))

    private fun show(state: Int) {
        qsTile.state = state
        qsTile.updateTile()
    }

    override fun onStartListening() {
        scope.launch {
            attempt({ show(Tile.STATE_UNAVAILABLE) }) {
                show(if (!ready()) Tile.STATE_UNAVAILABLE else if (site.availableNow()) Tile.STATE_ACTIVE else Tile.STATE_INACTIVE)
            }
        }
    }

    override fun onDestroy() {
        scope.cancel()
        super.onDestroy()
    }

    override fun onClick() {
        if (qsTile.state == Tile.STATE_UNAVAILABLE) return
        val on = qsTile.state != Tile.STATE_ACTIVE
        show(if (on) Tile.STATE_ACTIVE else Tile.STATE_INACTIVE)
        scope.launch {
            attempt({ show(if (on) Tile.STATE_INACTIVE else Tile.STATE_ACTIVE) }) {
                if (!ready()) show(Tile.STATE_UNAVAILABLE) else site.setAvailableNow(on)
            }
        }
    }
}