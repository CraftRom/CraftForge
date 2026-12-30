package com.craftforge.app.util

import android.content.Context
import android.content.SharedPreferences
import android.hardware.display.DisplayManager
import android.view.Display
import androidx.core.content.edit
import com.craftforge.app.data.HiddenSettingsResolver
import kotlin.math.roundToInt
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import org.json.JSONObject

data class RateRules(val enabled: Boolean = false, val apps: Map<String, Int> = emptyMap()) {
    val isActive: Boolean get() = enabled && apps.isNotEmpty()

    fun toJson(): JSONObject = JSONObject().put("enabled", enabled).put("apps", JSONObject(apps))

    companion object {
        fun fromJson(json: JSONObject): RateRules {
            val apps = json.getJSONObject("apps")
            return RateRules(json.getBoolean("enabled"), apps.keys().asSequence().associateWith(apps::getInt))
        }
    }
}

/**
 * Частота екрана для окремих застосунків через системні налаштування: вистачає прав shell. Android читає
 * `peak_refresh_rate` і `min_refresh_rate`, а MIUI та HyperOS — власні ключі, у різних версіях різні.
 * Прошивка може їх і не слухатися, тож користувачеві даємо [probe].
 */
class RefreshRates internal constructor(
    private val prefs: SharedPreferences,
    isXiaomi: () -> Boolean,
    private val exec: (String) -> RootManager.CmdResult
) {
    private data class Key(val table: String, val name: String) {
        override fun toString() = "$table $name"
    }

    private val candidates by lazy {
        if (isXiaomi()) listOf("secure", "system").flatMap { table -> listOf(Key(table, "miui_refresh_rate"), Key(table, "user_refresh_rate")) }
        else listOf(Key("system", "peak_refresh_rate"), Key("system", "min_refresh_rate"))
    }

    private val _rules = MutableStateFlow(load())
    val rules: StateFlow<RateRules> = _rules.asStateFlow()

    fun setRules(rules: RateRules) {
        _rules.value = rules
        prefs.edit(commit = true) { putString(KEY_RULES, rules.toJson().toString()) }
    }

    private fun load(): RateRules = runCatching {
        RateRules.fromJson(JSONObject(prefs.getString(KEY_RULES, null) ?: return RateRules()))
    }.getOrDefault(RateRules())

    /** Чи вистачає дозволу з [SettingsShell]: таблиця `system` потребує shell щоразу. Викликати поза головним потоком. */
    fun worksWithoutShell(): Boolean {
        val keys = if (isChanged) saved(KEY_BEFORE) else (read() ?: return false).filterValues { it != null }
        return keys.keys.ifEmpty { setOf(candidates.first()) }.none { it.table == "system" }
    }

    /** Частоту змінено, і початкову ще не повернуто. */
    val isChanged: Boolean get() = prefs.contains(KEY_BEFORE)

    /** @return false, якщо прав немає або система значення не зберегла. */
    @Synchronized
    fun set(rate: Int): Boolean {
        val now = read() ?: return false
        val before = if (isChanged) saved(KEY_BEFORE) else {
            val existing = now.filterValues { it != null }.ifEmpty { now.filterKeys { it.table == candidates.first().table } }
            // commit: ці налаштування переживають перезавантаження, тож початкові мають бути на диску раніше.
            prefs.edit(commit = true) { putString(KEY_BEFORE, toJson(existing)) }
            existing
        }
        // Попередню частоту теж пам'ятаємо, доки не діє нова: система може її відхилити, а процес — зникнути перед записом.
        prefs.edit(commit = true) { putString(KEY_APPLIED, (applied() + rate).joinToString(",")) }
        exec(before.keys.joinToString("; ") { "settings put $it $rate" })
        val after = read() ?: return false
        val isSet = before.keys.all { after[it]?.toFloatOrNull()?.roundToInt() == rate }
        if (isSet) prefs.edit { putString(KEY_APPLIED, rate.toString()) }
        return isSet
    }

    /** Повертає початкове. Те, що відтоді змінив користувач чи система, не чіпає. */
    @Synchronized
    fun restore(): Boolean {
        if (!isChanged) return true
        val now = read() ?: return false
        val applied = applied()
        val ours = saved(KEY_BEFORE).filterKeys { now[it]?.toFloatOrNull()?.roundToInt() in applied }
        if (ours.isNotEmpty()) {
            val result = exec(ours.entries.joinToString("; ") { (key, old) ->
                if (old == null) "settings delete $key" else "settings put $key ${RootManager.shellQuote(old)}"
            })
            if (!result.ok) return false
        }
        prefs.edit(commit = true) { remove(KEY_BEFORE).remove(KEY_APPLIED) }
        return true
    }

    /**
     * Ставить найнижчу й найвищу частоту та дивиться, чи послухався екран.
     *
     * @param current справжня частота екрана цієї миті.
     */
    suspend fun probe(rates: List<Int>, current: () -> Int, waitMs: Long = 4_000): Boolean {
        val targets = listOfNotNull(rates.minOrNull(), rates.maxOrNull()).distinct()
        if (targets.size < 2) return false
        return try {
            targets.all { rate ->
                if (!set(rate)) return@all false
                var left = waitMs
                while (current() != rate && left > 0) {
                    delay(PROBE_STEP_MS)
                    left -= PROBE_STEP_MS
                }
                current() == rate
            }
        } finally {
            withContext(NonCancellable) { restore() }
        }
    }

    /** Частоти, які могли записати ми. */
    private fun applied(): Set<Int> = prefs.getString(KEY_APPLIED, null).orEmpty().split(',').mapNotNull { it.toIntOrNull() }.toSet()

    /** null — команда не виконалася; відсутній ключ теж має значення null. */
    private fun read(): Map<Key, String?>? {
        val result = exec(candidates.joinToString("; ") { "settings get $it" })
        val lines = result.out.lines().map { it.trim() }.filter { it.isNotEmpty() }
        if (!result.ok || lines.size != candidates.size) return null
        return candidates.zip(lines.map { line -> line.takeIf { it != "null" } }).toMap()
    }

    private fun toJson(values: Map<Key, String?>) =
        JSONObject().apply { values.forEach { (key, value) -> put(key.toString(), value ?: JSONObject.NULL) } }.toString()

    private fun saved(name: String): Map<Key, String?> {
        val json = runCatching { JSONObject(prefs.getString(name, null).orEmpty()) }.getOrDefault(JSONObject())
        return candidates.filter { json.has(it.toString()) }.associateWith { if (json.isNull(it.toString())) null else json.getString(it.toString()) }
    }

    companion object {
        private const val KEY_RULES = "rules"
        private const val KEY_BEFORE = "before"
        private const val KEY_APPLIED = "applied"
        private const val PROBE_STEP_MS = 200L

        @Volatile
        private var instance: RefreshRates? = null

        fun get(context: Context): RefreshRates = instance ?: synchronized(this) {
            instance ?: context.applicationContext.let { app ->
                RefreshRates(app.getSharedPreferences("RefreshRates", Context.MODE_PRIVATE), { HiddenSettingsResolver(app).isXiaomi }, SettingsShell.open(app))
            }.also { instance = it }
        }

        private fun display(context: Context): Display? = context.getSystemService(DisplayManager::class.java).getDisplay(Display.DEFAULT_DISPLAY)

        /** Частоти, які вміє екран за теперішньої роздільності. */
        fun supported(context: Context): List<Int> {
            val display = display(context) ?: return emptyList()
            val mode = display.mode
            return display.supportedModes.filter { it.physicalWidth == mode.physicalWidth && it.physicalHeight == mode.physicalHeight }
                .map { it.refreshRate.roundToInt() }.distinct().sorted()
        }

        fun current(context: Context): Int = display(context)?.mode?.refreshRate?.roundToInt() ?: 0
    }
}
