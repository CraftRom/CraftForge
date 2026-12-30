package com.craftforge.app.service

import android.content.Context
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService
import androidx.core.content.edit
import com.craftforge.app.R
import com.craftforge.app.ui.screens.profileTitle
import com.craftforge.app.util.AutoProfiles
import com.craftforge.app.util.TweakPrefs
import com.craftforge.app.util.TweakProfile
import com.craftforge.app.util.TweakProfiles

/** Плитка швидких налаштувань: кожне натискання вмикає наступний профіль. */
class ProfileTileService : TileService() {

    override fun onStartListening() = show()

    override fun onClick() {
        if (isLocked) unlockAndRun(::switchToNext) else switchToNext()
    }

    private fun switchToNext() {
        val app = applicationContext
        ProfileSwitch.start(app, isQuiet = true, onFinished = ::show) { current ->
            val profiles = TweakProfiles.open(app)
            if (profiles.economy() == null) profiles.createEconomy()
            // Незбережений набір плитка не чіпає: він би просто зник.
            TweakProfiles.next(ProfileSwitch.choices(app), current)?.let(ProfileSwitch.Choice::Apply)
                ?: ProfileSwitch.Choice.Refuse(R.string.profile_unsaved)
        }
        show()
    }

    private fun show() {
        val tile = qsTile ?: return
        val auto = AutoProfiles.get(this)
        val saved = TweakPrefs.chosen(TweakPrefs.open(this))
        tile.label = getString(R.string.app_name)
        tile.subtitle = getString(R.string.profile_applying).takeIf { ProfileSwitch.isActive }
            ?: auto.active.value?.let { profileTitle(it.choice.profile) }
            ?: ProfileSwitch.choices(this).firstOrNull { it.tweaks == saved }?.name
            ?: getString(R.string.profile_custom)
        tile.state = if (saved.isEmpty()) Tile.STATE_INACTIVE else Tile.STATE_ACTIVE
        tile.updateTile()
    }
}

/** Плитка одного вибраного профілю: перше натискання вмикає його, друге повертає попередній. */
class ChosenProfileTileService : TileService() {

    override fun onStartListening() = show()

    override fun onClick() {
        if (isLocked) unlockAndRun(::toggle) else toggle()
    }

    private fun toggle() {
        val app = applicationContext
        ProfileSwitch.start(app, isQuiet = true, onFinished = ::show) { current -> next(app, current) }
        show()
    }

    private fun show() {
        val tile = qsTile ?: return
        val ref = chosen(this)
        val tweaks = ref?.let(TweakProfiles.open(this)::resolve)
        tile.label = if (ref != null && tweaks != null) profileTitle(ref) else getString(R.string.tile_chosen_label)
        tile.subtitle = when {
            ProfileSwitch.isActive -> getString(R.string.profile_applying)
            tweaks == null -> getString(R.string.tile_not_chosen)
            else -> null
        }
        val isOn = tweaks != null && AutoProfiles.get(this).base(TweakPrefs.open(this)) == tweaks && isReady(this, ref)
        tile.state = if (isOn) Tile.STATE_ACTIVE else Tile.STATE_INACTIVE
        tile.updateTile()
    }

    companion object {
        private const val KEY_PROFILE = "profile"
        private const val KEY_PREVIOUS = "previous"

        private fun prefs(context: Context) = context.getSharedPreferences("ProfileTile", Context.MODE_PRIVATE)

        /** Посилання на профіль плитки; null, доки користувач його не вибрав. */
        fun chosen(context: Context): String? = prefs(context).getString(KEY_PROFILE, null)

        fun choose(context: Context, ref: String?) = prefs(context).edit {
            remove(KEY_PREVIOUS)
            putString(KEY_PROFILE, ref)
        }

        /** Доки економний набір не складено, він порожній і його не відрізнити від заводського. */
        private fun isReady(context: Context, ref: String?) = ref != TweakProfiles.ECONOMY || TweakProfiles.open(context).economy() != null

        internal suspend fun next(context: Context, current: Map<String, String>): ProfileSwitch.Choice {
            val ref = chosen(context) ?: return ProfileSwitch.Choice.Refuse(R.string.tile_choose_first)
            val choice = ProfileSwitch.choose(context, ref, current)
            if (choice !is ProfileSwitch.Choice.Apply) return choice
            if (choice.profile.tweaks != current) {
                prefs(context).edit { putString(KEY_PREVIOUS, refOf(context, current)) }
                return choice
            }
            // Попередній профіль могли тим часом видалити чи змінити на такий самий.
            val previous = prefs(context).getString(KEY_PREVIOUS, null)?.let { ProfileSwitch.choose(context, it, current) }
            return (previous as? ProfileSwitch.Choice.Apply)?.takeIf { it.profile.tweaks != current }
                ?: ProfileSwitch.Choice.Apply(TweakProfile(context.getString(R.string.profile_stock), emptyMap()))
        }

        private fun refOf(context: Context, tweaks: Map<String, String>): String {
            val profiles = TweakProfiles.open(context)
            return when {
                tweaks.isEmpty() -> TweakProfiles.STOCK
                profiles.economy() == tweaks -> TweakProfiles.ECONOMY
                else -> profiles.list().firstOrNull { it.tweaks == tweaks }?.let { TweakProfiles.refOf(it.name) } ?: TweakProfiles.STOCK
            }
        }
    }
}
