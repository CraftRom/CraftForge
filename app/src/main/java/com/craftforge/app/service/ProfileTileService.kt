package com.craftforge.app.service

import android.service.quicksettings.Tile
import android.service.quicksettings.TileService
import android.widget.Toast
import com.craftforge.app.R
import com.craftforge.app.ui.screens.tweakScope
import com.craftforge.app.ui.screens.profileTitle
import com.craftforge.app.util.AutoProfiles
import com.craftforge.app.util.RootManager
import com.craftforge.app.util.TweakApplier
import com.craftforge.app.util.TweakPrefs
import com.craftforge.app.util.TweakProfile
import com.craftforge.app.util.TweakProfiles
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Плитка швидких налаштувань: кожне натискання вмикає наступний профіль. */
class ProfileTileService : TileService() {

    override fun onStartListening() = show()

    override fun onClick() {
        if (isLocked) unlockAndRun(::switchToNext) else switchToNext()
    }

    private fun choices(): List<TweakProfile> {
        val profiles = TweakProfiles.open(this)
        return listOfNotNull(
            TweakProfile(getString(R.string.profile_stock), emptyMap()),
            profiles.economy()?.let { TweakProfile(getString(R.string.profile_economy), it) }
        ) + profiles.list()
    }

    private fun switchToNext() {
        if (switching?.isActive == true) return
        val app = applicationContext
        val prefs = TweakPrefs.open(app)
        // Область застосунку: панель можуть закрити раніше, ніж завершиться запис.
        switching = tweakScope.launch {
            try {
                show(getString(R.string.profile_applying))
                val message = withContext(Dispatchers.IO) {
                    if (!RootManager.hasRoot()) return@withContext app.getString(R.string.profile_no_root)
                    val profiles = TweakProfiles.open(app)
                    if (profiles.economy() == null) profiles.createEconomy()
                    val all = choices()
                    val auto = AutoProfiles.get(app)
                    val saved = auto.base(prefs)
                    val active = all.indexOfFirst { it.tweaks == saved }
                    // Незбережений набір плитка не чіпає: він би просто зник.
                    if (active < 0) return@withContext app.getString(R.string.profile_unsaved)
                    val next = all[(active + 1) % all.size]
                    val summary = TweakApplier.switchTo(prefs, next.tweaks, auto)
                    when {
                        summary.rebootNeeded -> app.getString(R.string.tweaks_reset_done)
                        summary.failed > 0 -> app.getString(R.string.profile_applied_partly, next.name, summary.failed)
                        else -> null
                    }
                }
                message?.let { Toast.makeText(app, it, Toast.LENGTH_LONG).show() }
            } finally {
                switching = null
                show()
            }
        }
        TweaksService.holdForTile(app)
    }

    private fun show(status: String? = null) {
        val tile = qsTile ?: return
        val auto = AutoProfiles.get(this)
        val saved = TweakPrefs.saved(TweakPrefs.open(this))
        tile.label = getString(R.string.app_name)
        tile.subtitle = status
            ?: getString(R.string.profile_applying).takeIf { switching?.isActive == true }
            ?: auto.active.value?.let { profileTitle(it.choice.profile) }
            ?: choices().firstOrNull { it.tweaks == saved }?.name
            ?: getString(R.string.profile_custom)
        tile.state = if (saved.isEmpty()) Tile.STATE_INACTIVE else Tile.STATE_ACTIVE
        tile.updateTile()
    }

    companion object {
        /** Спільне для екземплярів: система створює службу заново щоразу, як відкривають панель. */
        @Volatile
        private var switching: Job? = null

        internal suspend fun awaitSwitch() {
            switching?.join()
        }
    }
}
