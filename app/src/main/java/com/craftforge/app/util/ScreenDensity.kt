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
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/**
 * @param physical щільність самої панелі.
 * @param override null — діє [physical].
 * @param stock заводська для роздільності, яку зараз вибрано.
 */
data class Density(val physical: Int, val override: Int?, val stock: Int = physical) {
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
        val out = exec("wm size; wm density").out
        val density = PHYSICAL.find(out)?.let {
            val physical = it.groupValues[1].toInt()
            Density(physical, OVERRIDE.find(out)?.groupValues?.get(1)?.toInt(), scaled(physical, out))
        }
        // Екран після зміни створюється наново й читає щільність одночасно зі зміною: строк підтвердження губити не можна.
        _state.update { it.copy(density = density) }
        return density
    }

    /** @param value null — заводська. @return false, якщо система зміну не прийняла. */
    @Synchronized
    fun change(value: Int?, scope: CoroutineScope): Boolean {
        val before = read() ?: return false
        // Телефон із панеллю QHD, який показує FHD+, має щільність, зменшену разом із роздільністю. `reset` повернув би
        // щільність панелі, і все стало б величезним.
        val target = value ?: before.stock.takeIf { it != before.physical }
        if (before.current == (target ?: before.physical)) return true
        // Щільність переживає і збій, і перезавантаження, тож попередня має бути на диску раніше за зміну.
        if (!prefs.contains(KEY_BEFORE)) prefs.edit(commit = true) { putInt(KEY_BEFORE, before.override ?: NONE) }
        if (!write(target)) {
            revert()
            return false
        }
        val until = SystemClock.elapsedRealtime() + trialMs
        _state.update { it.copy(until = until) }
        scope.launch(Dispatchers.IO) {
            delay(trialMs)
            synchronized(this@ScreenDensity) { if (_state.value.until == until) revert() }
        }
        return true
    }

    @Synchronized
    fun keep() {
        prefs.edit(commit = true) { remove(KEY_BEFORE) }
        _state.update { it.copy(until = null) }
    }

    /** @return false, якщо прав уже немає: тоді спробуємо, щойно вони з'являться. */
    @Synchronized
    fun revert(): Boolean {
        _state.update { it.copy(until = null) }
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

    private fun scaled(physical: Int, out: String): Int {
        val panel = PHYSICAL_SIZE.find(out)?.groupValues?.get(1)?.toIntOrNull()
        val shown = OVERRIDE_SIZE.find(out)?.groupValues?.get(1)?.toIntOrNull()
        return if (panel == null || panel == 0 || shown == null) physical else physical * shown / panel
    }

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
        private val PHYSICAL_SIZE = Regex("Physical size: (\\d+)x\\d+")
        private val OVERRIDE_SIZE = Regex("Override size: (\\d+)x\\d+")

        /**
         * Крайніх значень не пропонуємо: на вужчому екрані застосунки не вміщуються, а на ширшому телефон показує
         * вигляд для планшета.
         *
         * @param stock заводська щільність.
         * @param widthPx менша сторона екрана.
         */
        fun options(stock: Int, widthPx: Int): List<Int> {
            val isTablet = widthPx * 160 / stock >= TABLET_WIDTH_DP
            return PERCENTS.map { stock * it / 100 }.filter { density ->
                val width = widthPx * 160 / density
                width >= MIN_WIDTH_DP && (isTablet || width < TABLET_WIDTH_DP)
            }
        }

        @Volatile
        private var instance: ScreenDensity? = null

        fun get(context: Context): ScreenDensity = instance ?: synchronized(this) {
            instance ?: ScreenDensity(context.applicationContext.getSharedPreferences("ScreenDensity", Context.MODE_PRIVATE)) { Privileged.exec(it) }.also { instance = it }
        }

        /** @return false, якщо щільність ще не повернуто й варто спробувати знову. */
        fun recoverIfNeeded(context: Context): Boolean {
            val density = get(context)
            if (!density.isInterrupted) return true
            if (Privileged.level() == PrivilegeLevel.NONE) return false
            density.recover()
            return !density.isInterrupted || density.state.value.until != null
        }
    }
}
