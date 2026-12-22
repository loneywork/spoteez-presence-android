package cc.spoteez.presence

import android.os.Build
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
        val (state, text) = when {
            s.token == null || !MediaListener.hasAccess(this) -> Tile.STATE_UNAVAILABLE to R.string.tile_setup
            s.paused -> Tile.STATE_INACTIVE to R.string.paused
            else -> Tile.STATE_ACTIVE to R.string.tile_on
        }
        tile.state = state
        if (Build.VERSION.SDK_INT >= 29) tile.subtitle = getString(text)
        tile.updateTile()
    }
}
