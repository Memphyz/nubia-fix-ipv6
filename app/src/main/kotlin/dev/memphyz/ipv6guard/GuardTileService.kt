package dev.memphyz.ipv6guard

import android.service.quicksettings.Tile
import android.service.quicksettings.TileService

/** Quick Settings tile that shows the status and opens the screen, as there is no home icon. */
class GuardTileService : TileService() {
    override fun onStartListening() {
        val tile = qsTile ?: return
        val status = GuardState.status
        tile.state = if (status.blocking) Tile.STATE_ACTIVE else Tile.STATE_INACTIVE
        tile.subtitle = getString(if (status.blocking) R.string.tile_blocking else R.string.tile_idle)
        tile.updateTile()
    }

    override fun onClick() {
        unlockAndRun { startActivityAndCollapse(GuardService.screenIntent(this)) }
    }
}
