package com.craftforge.app.ui.theme

import android.app.UiModeManager
import android.content.Context
import android.content.SharedPreferences
import androidx.compose.runtime.Immutable
import androidx.core.content.edit
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

enum class ThemeMode(val nightMode: Int) {
    SYSTEM(UiModeManager.MODE_NIGHT_AUTO), LIGHT(UiModeManager.MODE_NIGHT_NO), DARK(UiModeManager.MODE_NIGHT_YES)
}

/**
 * @param wallpaperColors кольори Material You замість власних.
 * @param blackBackground справді чорний фон у темній темі: на OLED такі пікселі вимкнені.
 */
@Immutable
data class Appearance(
    val mode: ThemeMode = ThemeMode.SYSTEM,
    val wallpaperColors: Boolean = false,
    val blackBackground: Boolean = false
)

class AppearanceStore internal constructor(private val prefs: SharedPreferences, private val applyMode: (ThemeMode) -> Unit) {

    private val _state = MutableStateFlow(
        Appearance(
            mode = ThemeMode.entries.firstOrNull { it.name == prefs.getString(KEY_MODE, null) } ?: ThemeMode.SYSTEM,
            wallpaperColors = prefs.getBoolean(KEY_WALLPAPER, false),
            blackBackground = prefs.getBoolean(KEY_BLACK, false)
        )
    )
    val state: StateFlow<Appearance> = _state.asStateFlow()

    init {
        // Система пам'ятає режим сама, але після відновлення з резервної копії знають його лише налаштування.
        if (_state.value.mode != ThemeMode.SYSTEM) applyMode(_state.value.mode)
    }

    fun set(new: Appearance) {
        val old = _state.value
        _state.value = new
        prefs.edit {
            putString(KEY_MODE, new.mode.name)
            putBoolean(KEY_WALLPAPER, new.wallpaperColors)
            putBoolean(KEY_BLACK, new.blackBackground)
        }
        if (new.mode != old.mode) applyMode(new.mode)
    }

    companion object {
        private const val KEY_MODE = "mode"
        private const val KEY_WALLPAPER = "wallpaper_colors"
        private const val KEY_BLACK = "black_background"

        @Volatile
        private var instance: AppearanceStore? = null

        fun get(context: Context): AppearanceStore = instance ?: synchronized(this) {
            instance ?: context.applicationContext.let { app ->
                AppearanceStore(app.getSharedPreferences("Appearance", Context.MODE_PRIVATE)) { mode ->
                    // Режим задаємо системі: тоді його мають і заставка, і системні панелі.
                    app.getSystemService(UiModeManager::class.java).setApplicationNightMode(mode.nightMode)
                }
            }.also { instance = it }
        }
    }
}
