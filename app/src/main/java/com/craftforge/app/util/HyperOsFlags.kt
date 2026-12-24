package com.craftforge.app.util

import android.content.SharedPreferences
import androidx.annotation.StringRes
import androidx.core.content.edit
import com.craftforge.app.R
import com.craftforge.app.data.RomMatch

sealed interface FlagKey {
    val name: String

    data class GlobalSetting(override val name: String) : FlagKey
    data class Property(override val name: String) : FlagKey
}

/** Прапорець HyperOS: усі його ключі мають отримати свої значення разом. */
enum class HyperOsFlag(
    @param:StringRes val title: Int,
    @param:StringRes val description: Int,
    /** Перша версія HyperOS, для якої прапорець описано в джерелах. */
    val minMajor: Int,
    val values: Map<FlagKey, String>
) {
    GESTURE_LINE(
        R.string.hidden_flag_gesture_line, R.string.hidden_flag_gesture_line_desc, 1,
        mapOf(FlagKey.GlobalSetting("hide_gesture_line") to "1")
    ),
    STACKED_RECENTS(
        R.string.hidden_flag_stacked_recents, R.string.hidden_flag_stacked_recents_desc, 3,
        mapOf(FlagKey.GlobalSetting("task_stack_view_layout_style") to "2")
    ),
    ADVANCED_TEXTURES(
        R.string.hidden_flag_textures, R.string.hidden_flag_textures_desc, 3,
        mapOf(
            FlagKey.Property("persist.sys.background_blur_supported") to "true",
            FlagKey.Property("persist.sys.background_blur_status_default") to "true",
            FlagKey.Property("persist.sys.background_blur_version") to "2",
            FlagKey.Property("persist.sys.advanced_visual_release") to "4",
            FlagKey.Property("persist.sys.bionic_material_supported") to "true"
        )
    ),
    FLAGSHIP_LEVEL(
        R.string.hidden_flag_flagship, R.string.hidden_flag_flagship_desc, 2,
        mapOf(
            FlagKey.Property("persist.sys.computility.cpulevel") to "6",
            FlagKey.Property("persist.sys.computility.gpulevel") to "6"
        )
    );

    companion object {
        fun availableOn(rom: RomMatch?): List<HyperOsFlag> {
            if (rom?.name != "HyperOS") return emptyList()
            val major = rom.version.substringBefore('.').toIntOrNull() ?: 1
            return entries.filter { major >= it.minMajor }
        }
    }
}

enum class FlagState {
    OFF,
    ON,

    /** Увімкнено не нами: початкового значення немає, тож безпечно вимкнути не можна. */
    NATIVE
}

/** Перемикає прапорці від root. Викликати поза головним потоком. */
class HyperOsFlagController(private val prefs: SharedPreferences) {

    fun state(flag: HyperOsFlag): FlagState = when {
        flag.values.any { prefs.contains(originalKey(it.key)) } -> FlagState.ON
        flag.values.all { (key, value) -> read(key) == value } -> FlagState.NATIVE
        else -> FlagState.OFF
    }

    /** Або застосовує всі значення, або повертає попередні. */
    fun enable(flag: HyperOsFlag): RootManager.CmdResult {
        val originals = flag.values.keys.associateWith { key ->
            read(key) ?: return RootManager.CmdResult(-1, "", "read_failed", used = key.name)
        }
        // Спершу зберігаємо: якщо процес вб'ють посеред запису, початкові значення не загубляться.
        prefs.edit(commit = true) { originals.forEach { (key, value) -> putString(originalKey(key), value) } }
        for ((key, value) in flag.values) {
            val result = write(key, value)
            if (!result.ok) {
                disable(flag)
                return result
            }
        }
        return RootManager.CmdResult(0, "", "")
    }

    /** Повертає значення, що були до [enable]. Те, що повернути не вдалося, лишається збереженим для повтору. */
    fun disable(flag: HyperOsFlag): RootManager.CmdResult {
        var failure: RootManager.CmdResult? = null
        for (key in flag.values.keys) {
            val original = prefs.getString(originalKey(key), null) ?: continue
            val result = if (read(key) == original) RootManager.CmdResult(0, "", "") else write(key, original)
            if (result.ok) prefs.edit(commit = true) { remove(originalKey(key)) } else failure = failure ?: result
        }
        return failure ?: RootManager.CmdResult(0, "", "")
    }

    /** Порожній рядок — ключ не задано, null — прочитати не вдалося. */
    private fun read(key: FlagKey): String? {
        val command = when (key) {
            is FlagKey.GlobalSetting -> "settings get global ${key.name}"
            is FlagKey.Property -> "getprop ${key.name}"
        }
        val result = RootManager.execRoot(command)
        return if (result.ok) result.out.trim().takeUnless { it == "null" }.orEmpty() else null
    }

    private fun write(key: FlagKey, value: String): RootManager.CmdResult {
        val quoted = RootManager.shellQuote(value)
        val result = RootManager.execRoot(
            when (key) {
                is FlagKey.GlobalSetting ->
                    if (value.isEmpty()) "settings delete global ${key.name}" else "settings put global ${key.name} $quoted"
                is FlagKey.Property -> propertyCommand(key.name, value, quoted)
            }
        )
        val actual = read(key)
        return if (actual == value) {
            RootManager.CmdResult(0, value, "")
        } else {
            RootManager.CmdResult(-1, actual.orEmpty(), result.err.ifBlank { "readback_mismatch" }, used = key.name)
        }
    }

    /** SELinux часто забороняє setprop для цих ключів, тоді допомагає resetprop з Magisk, KernelSU чи APatch. */
    private fun propertyCommand(name: String, value: String, quoted: String): String {
        val reset = if (value.isEmpty()) "-p --delete $name" else "-p $name $quoted"
        return "setprop $name $quoted 2>/dev/null; " +
            "if [ \"\$(getprop $name)\" != $quoted ]; then " +
            "for r in resetprop /data/adb/ksu/bin/resetprop /data/adb/ap/bin/resetprop; do " +
            "command -v \$r >/dev/null 2>&1 && \$r $reset && break; done; fi"
    }

    private fun originalKey(key: FlagKey) = "hidden_original_${key.name}"
}
