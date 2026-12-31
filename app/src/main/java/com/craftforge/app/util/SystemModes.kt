package com.craftforge.app.util

import android.content.Context
import android.content.SharedPreferences
import androidx.core.content.edit
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONObject

/** @param values що записати, поки діє умова: ключ `settings` або [NIGHT]. */
enum class SystemMode(internal val values: Map<String, String>) {
    /** Під час заряджання Android вимикає його сам. */
    POWER_SAVE(mapOf("global low_power" to "1")),
    NO_ANIMATIONS(listOf("window_animation_scale", "transition_animation_scale", "animator_duration_scale").associate { "global $it" to "0" }),
    DARK_THEME(mapOf(NIGHT to "yes"));

    val triggers: List<AutoTrigger>
        get() = if (this == POWER_SAVE) listOf(AutoTrigger.LOW_BATTERY, AutoTrigger.SCREEN_OFF)
        else listOf(AutoTrigger.LOW_BATTERY, AutoTrigger.SCREEN_OFF, AutoTrigger.CHARGING)
}

/** Темну тему через `settings` система помічає не одразу, тож для неї є окрема команда. */
private const val NIGHT = "night"

/** Умови незалежні: кожен режим має одну свою. */
data class ModeRules(val enabled: Boolean = false, val modes: Map<SystemMode, AutoTrigger> = emptyMap(), val lowLevel: Int = 20) {
    val isActive: Boolean get() = enabled && modes.isNotEmpty()

    /** Режим економії залежить від кабелю за будь-якої умови. */
    val needsBattery: Boolean
        get() = enabled && modes.any { (mode, trigger) -> mode == SystemMode.POWER_SAVE || trigger != AutoTrigger.SCREEN_OFF }

    fun wanted(state: DeviceState): Set<SystemMode> = if (!enabled) emptySet() else modes.filter { (mode, trigger) ->
        if (mode == SystemMode.POWER_SAVE && state.isCharging) return@filter false
        when (trigger) {
            AutoTrigger.SCREEN_OFF -> !state.isScreenOn
            AutoTrigger.CHARGING -> state.isCharging
            AutoTrigger.LOW_BATTERY -> !state.isCharging && state.batteryPercent != null && state.batteryPercent <= lowLevel
            AutoTrigger.APP, AutoTrigger.HOT, AutoTrigger.TIME, AutoTrigger.COMPARISON -> false
        }
    }.keys

    fun toJson(): JSONObject = JSONObject().put("enabled", enabled).put("lowLevel", lowLevel)
        .put("modes", JSONObject(modes.entries.associate { it.key.name to it.value.name }))

    companion object {
        fun fromJson(json: JSONObject): ModeRules {
            val saved = json.getJSONObject("modes")
            val modes = SystemMode.entries.mapNotNull { mode ->
                mode.triggers.firstOrNull { it.name == saved.optString(mode.name) }?.let { mode to it }
            }.toMap()
            return ModeRules(json.getBoolean("enabled"), modes, json.optInt("lowLevel", 20).coerceIn(5, 50))
        }
    }
}

/** Вмикає режими самої системи й повертає те, що було. Викликати поза головним потоком. */
class SystemModes internal constructor(private val prefs: SharedPreferences, private val exec: (String) -> RootManager.CmdResult) {
    private val _rules = MutableStateFlow(load())
    val rules: StateFlow<ModeRules> = _rules.asStateFlow()

    fun setRules(rules: ModeRules) {
        _rules.value = rules
        prefs.edit(commit = true) { putString(KEY_RULES, rules.toJson().toString()) }
    }

    private fun load(): ModeRules = runCatching {
        ModeRules.fromJson(JSONObject(prefs.getString(KEY_RULES, null) ?: return ModeRules()))
    }.getOrDefault(ModeRules())

    /** Увімкнено нами, і початкове ще не повернуто. */
    fun isChanged(mode: SystemMode): Boolean = prefs.contains(mode.name)
    val isAnyChanged: Boolean get() = SystemMode.entries.any(::isChanged)

    /** @return false, якщо прав немає або система значення не зберегла. */
    @Synchronized
    fun turnOn(mode: SystemMode): Boolean {
        val now = read(mode) ?: return false
        // Користувач уже ввімкнув його сам, тож і вимикати потім буде нічого.
        if (isOn(mode, now)) return true
        // commit: налаштування переживають перезавантаження, тож початкові мають бути на диску раніше.
        if (!isChanged(mode)) prefs.edit(commit = true) {
            putString(mode.name, JSONObject().apply { now.forEach { (key, value) -> put(key, value ?: JSONObject.NULL) } }.toString())
        }
        exec(mode.values.entries.joinToString("; ") { (key, value) -> write(key, value) })
        return read(mode)?.let { isOn(mode, it) } == true
    }

    /** Те, що відтоді змінив користувач чи система, не чіпає. */
    @Synchronized
    fun restore(mode: SystemMode): Boolean {
        val before = runCatching { JSONObject(prefs.getString(mode.name, null) ?: return true) }.getOrDefault(JSONObject())
        val now = read(mode) ?: return false
        val ours = mode.values.filter { (key, value) -> before.has(key) && isSame(now[key], value) }.keys
        if (ours.isNotEmpty()) {
            val result = exec(ours.joinToString("; ") { key -> write(key, if (before.isNull(key)) null else before.getString(key)) })
            if (!result.ok) return false
        }
        prefs.edit(commit = true) { remove(mode.name) }
        return true
    }

    fun restoreAll(): Boolean = SystemMode.entries.map(::restore).all { it }

    private fun isOn(mode: SystemMode, now: Map<String, String?>) = mode.values.all { (key, value) -> isSame(now[key], value) }

    /** Масштаб анімацій система записує то як `0`, то як `0.0`. */
    private fun isSame(now: String?, value: String) = now == value || (now?.toFloatOrNull() != null && now.toFloatOrNull() == value.toFloatOrNull())

    /** null — команда не виконалася; відсутній ключ теж має значення null. */
    private fun read(mode: SystemMode): Map<String, String?>? {
        if (NIGHT in mode.values) {
            val value = NIGHT_STATE.find(exec("cmd uimode night").out)?.groupValues?.get(1) ?: return null
            return mapOf(NIGHT to value)
        }
        return mode.values.keys.zip(readSettings(mode.values.keys.toList(), exec) ?: return null).toMap()
    }

    private fun write(key: String, value: String?) = when {
        key == NIGHT -> "cmd uimode night $value"
        value == null -> "settings delete $key"
        else -> "settings put $key ${RootManager.shellQuote(value)}"
    }

    companion object {
        private const val KEY_RULES = "rules"
        /** Android 12 називає розклад просто `custom`. */
        private val NIGHT_STATE = Regex("Night mode: (yes|no|auto|custom_schedule|custom_bedtime|custom)\\b")

        @Volatile
        private var instance: SystemModes? = null

        fun get(context: Context): SystemModes = instance ?: synchronized(this) {
            instance ?: context.applicationContext.let { app ->
                SystemModes(app.getSharedPreferences("SystemModes", Context.MODE_PRIVATE), SettingsShell.open(app))
            }.also { instance = it }
        }
    }
}
