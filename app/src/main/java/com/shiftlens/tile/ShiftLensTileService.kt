package com.shiftlens.tile

import android.app.PendingIntent
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.os.Build
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService
import com.shiftlens.MainActivity
import com.shiftlens.data.SettingsRepository
import com.shiftlens.service.AccessibilityStatus
import java.time.LocalDate

/** Quick Settings tile: tap to pause or resume ShiftLens; shows today's shift as subtitle. */
class ShiftLensTileService : TileService() {

    override fun onStartListening() {
        super.onStartListening()
        refresh()
    }

    override fun onClick() {
        super.onClick()
        if (!AccessibilityStatus.isEnabled(this)) {
            openApp()
            return
        }
        val repo = SettingsRepository.get(this)
        repo.setEnabled(!repo.current.enabled)
        refresh()
    }

    private fun openApp() {
        val intent = Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        if (Build.VERSION.SDK_INT >= 34) {
            val pi = PendingIntent.getActivity(this, 0, intent, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
            startActivityAndCollapse(pi)
        } else {
            @Suppress("DEPRECATION", "StartActivityAndCollapseDeprecated")
            startActivityAndCollapse(intent)
        }
    }

    private fun refresh() {
        val tile = qsTile ?: return
        val s = SettingsRepository.get(this).current
        val serviceOn = AccessibilityStatus.isEnabled(this)
        val today = s.schedule.shiftOn(LocalDate.now())
        tile.label = "ShiftLens"
        tile.state = when {
            !serviceOn -> Tile.STATE_INACTIVE
            s.enabled -> Tile.STATE_ACTIVE
            else -> Tile.STATE_INACTIVE
        }
        if (Build.VERSION.SDK_INT >= 29) {
            tile.subtitle = when {
                !serviceOn -> "Tap to set up"
                else -> "Today: ${today.description}"
            }
        }
        tile.updateTile()
    }

    companion object {
        fun requestUpdate(context: Context) {
            runCatching {
                requestListeningState(context, ComponentName(context, ShiftLensTileService::class.java))
            }
        }
    }
}
