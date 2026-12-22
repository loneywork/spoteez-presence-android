package cc.spoteez.presence

import android.service.quicksettings.Tile
import android.service.quicksettings.TileService

/** "Send" switch in the quick settings: on while sending, off while paused. */
class PauseTile : TileService() {
    override fun onStartListening() = show()

    override fun onClick() {
        if (app.store.settings.value.token == null) return
        app.setPaused(!app.store.settings.value.paused)
        show()
    }

    private fun show() {
        val tile = qsTile ?: return
        val s = app.store.settings.value
        tile.state = when {
            s.token == null -> Tile.STATE_UNAVAILABLE
            s.paused -> Tile.STATE_INACTIVE
            else -> Tile.STATE_ACTIVE
        }
        tile.updateTile()
    }
}
