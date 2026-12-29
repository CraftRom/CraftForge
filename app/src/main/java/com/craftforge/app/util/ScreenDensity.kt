package com.craftforge.app.util

import android.content.Context
import android.content.SharedPreferences
import android.os.SystemClock
import androidx.core.content.edit
import com.craftforge.app.shell.PrivilegeLevel
import com.craftforge.app.shell.Privileged
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

/** @param override null — діє заводська щільність. */
data class Density(val physical: Int, val override: Int?) {
    val current: Int get() = override ?: physical
}

/**
 * Щільність екрана: що менша, то більше вміщується. Зміну треба підтвердити: з невдалою можна не дістатися до
 * налаштувань, щоб повернути попередню. Усе, крім [state], викликати поза головним потоком.
 */
class ScreenDensity internal constructor(
    private val prefs: SharedPreferences,
    private val trialMs: Long = 15_000,
    private val exec: (String) -> RootManager.CmdResult
) {
    /** @param until до якої миті [SystemClock.elapsedRealtime] чекаємо на підтвердження; null — чекати нічого. */
    data class State(val density: Density? = null, val until: Long? = null)

    private val _state = MutableStateFlow(State())
    val state: StateFlow<State> = _state.asStateFlow()

    fun read(): Density? {
        val out = exec("wm density").out
        val density = PHYSICAL.find(out)?.let { Density(it.groupValues[1].toInt(), OVERRIDE.find(out)?.groupValues?.get(1)?.toInt()) }
        _state.value = _state.value.copy(density = density)
        return density
    }

    /** @param value null — заводська. @return false, якщо система зміну не прийняла. */
    @Synchronized
    fun change(value: Int?, scope: CoroutineScope): Boolean {
        val before = read() ?: return false
        if (before.override == value) return true
        // Щільність переживає і збій, і перезавантаження, тож попередня має бути на диску раніше за зміну.
        if (!prefs.contains(KEY_BEFORE)) prefs.edit(commit = true) { putInt(KEY_BEFORE, before.override ?: NONE) }
        if (!write(value)) {
            revert()
            return false
        }
        val until = SystemClock.elapsedRealtime() + trialMs
        _state.value = _state.value.copy(until = until)
        scope.launch(Dispatchers.IO) {
            delay(trialMs)
            synchronized(this@ScreenDensity) { if (_state.value.until == until) revert() }
        }
        return true
    }

    @Synchronized
    fun keep() {
        prefs.edit(commit = true) { remove(KEY_BEFORE) }
        _state.value = _state.value.copy(until = null)
    }

    /** @return false, якщо прав уже немає: тоді спробуємо, щойно вони з'являться. */
    @Synchronized
    fun revert(): Boolean {
        _state.value = _state.value.copy(until = null)
        if (!prefs.contains(KEY_BEFORE)) return true
        if (!write(prefs.getInt(KEY_BEFORE, NONE).takeIf { it != NONE })) return false
        prefs.edit(commit = true) { remove(KEY_BEFORE) }
        return true
    }

    /** Застосунок зупинили, перш ніж зміну підтвердили. */
    @Synchronized
    fun recover() {
        if (prefs.contains(KEY_BEFORE) && _state.value.until == null) revert()
    }

    val isInterrupted: Boolean get() = prefs.contains(KEY_BEFORE)

    private fun write(value: Int?): Boolean {
        exec(if (value == null) "wm density reset" else "wm density $value")
        // Заводську щільність система окремо не запам'ятовує.
        return read()?.let { it.override == value || (value != null && it.current == value) } == true
    }

    companion object {
        private const val KEY_BEFORE = "before"
        private const val NONE = 0
        private const val MIN_WIDTH_DP = 320
        private const val TABLET_WIDTH_DP = 600
        private val PERCENTS = listOf(75, 80, 85, 90, 95, 105, 110, 115, 120, 130)
        private val PHYSICAL = Regex("Physical density: (\\d+)")
        private val OVERRIDE = Regex("Override density: (\\d+)")

        /**
         * Крайніх значень не пропонуємо: на вужчому екрані застосунки не вміщуються, а на ширшому телефон показує
         * вигляд для планшета.
         *
         * @param widthPx менша сторона екрана.
         */
        fun options(physical: Int, widthPx: Int): List<Int> {
            val isTablet = widthPx * 160 / physical >= TABLET_WIDTH_DP
            return PERCENTS.map { physical * it / 100 }.filter { density ->
                val width = widthPx * 160 / density
                width >= MIN_WIDTH_DP && (isTablet || width < TABLET_WIDTH_DP)
            }
        }

        @Volatile
        private var instance: ScreenDensity? = null

        fun get(context: Context): ScreenDensity = instance ?: synchronized(this) {
            instance ?: ScreenDensity(context.applicationContext.getSharedPreferences("ScreenDensity", Context.MODE_PRIVATE)) { Privileged.exec(it) }.also { instance = it }
        }

        fun recoverIfNeeded(context: Context) {
            val density = get(context)
            if (density.isInterrupted && Privileged.level() != PrivilegeLevel.NONE) density.recover()
        }
    }
}
