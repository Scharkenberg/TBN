package tbn.app

import android.service.quicksettings.Tile
import android.service.quicksettings.TileService
import java.io.IOException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch

class AvailableTile : TileService() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private val site get() = (application as App).site

    /** Opening the shade must not count as activity on the site. */
    private suspend fun ready() = site.session.myUid.isNotEmpty() || (site.cachedUid() && site.resume(active = false))

    private fun show(state: Int) {
        qsTile.state = state
        qsTile.updateTile()
    }

    override fun onStartListening() {
        scope.launch {
            try {
                show(if (!ready()) Tile.STATE_UNAVAILABLE else if (site.availableNow()) Tile.STATE_ACTIVE else Tile.STATE_INACTIVE)
            } catch (e: IOException) {
                show(Tile.STATE_UNAVAILABLE)
            } catch (e: IllegalStateException) {
                show(Tile.STATE_UNAVAILABLE)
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
            try {
                if (!ready()) return@launch show(Tile.STATE_UNAVAILABLE)
                site.setAvailableNow(on)
            } catch (e: IOException) {
                show(if (on) Tile.STATE_INACTIVE else Tile.STATE_ACTIVE)
            } catch (e: IllegalStateException) {
                show(if (on) Tile.STATE_INACTIVE else Tile.STATE_ACTIVE)
            }
        }
    }
}