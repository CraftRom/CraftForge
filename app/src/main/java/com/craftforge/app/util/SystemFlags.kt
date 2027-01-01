package com.craftforge.app.util

import android.content.SharedPreferences
import android.os.Build
import androidx.annotation.StringRes
import androidx.core.content.edit
import com.craftforge.app.R
import com.craftforge.app.data.RomMatch

sealed interface FlagKey {
    val name: String

    data class GlobalSetting(override val name: String) : FlagKey
    data class Property(override val name: String) : FlagKey
}

/** Системний прапорець: усі його ключі мають отримати свої значення разом. */
enum class SystemFlag(
    @param:StringRes val title: Int,
    @param:StringRes val description: Int,
    /** Перша версія HyperOS, для якої прапорець описано в джерелах; 0 — прапорець самого Android. */
    val minMajor: Int,
    val values: Map<FlagKey, String>,
    val minSdk: Int = 0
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
    ),
    MOBILE_DATA_ON_DEMAND(
        R.string.flag_mobile_data, R.string.flag_mobile_data_desc, 0,
        mapOf(FlagKey.GlobalSetting("mobile_data_always_on") to "0")
    ),
    ACCOUNT_ADS(
        R.string.flag_account_ads, R.string.flag_account_ads_desc, 4,
        mapOf(FlagKey.GlobalSetting("passport_ad_status") to "OFF")
    ),

    /** Android 12 цього ключа ще не читає, лише 12L. */
    KEEP_CHILD_PROCESSES(
        R.string.flag_child_processes, R.string.flag_child_processes_desc, 0,
        mapOf(FlagKey.GlobalSetting("settings_enable_monitor_phantom_procs") to "false"), minSdk = Build.VERSION_CODES.S_V2
    );

    /** Є й у параметрах розробника. Без ключа діє типове значення, тож вимкнути можна завжди. */
    val isAndroid: Boolean get() = minMajor == 0

    /** Кожна HyperOS має свій набір ефектів: рівень від третьої на четвертій був би кроком назад. */
    fun valuesOn(major: Int): Map<FlagKey, String> =
        if (this == ADVANCED_TEXTURES && major >= 4) values + (FlagKey.Property("persist.sys.advanced_visual_release") to "6") else values

    /** Звичайні налаштування змінює й shell, а системні властивості — лише root. */
    val worksWithShell: Boolean get() = values.keys.all { it is FlagKey.GlobalSetting }

    companion object {
        /** 0 — не HyperOS. */
        fun majorOf(rom: RomMatch?): Int = if (rom?.name == "HyperOS") rom.version.substringBefore('.').toIntOrNull() ?: 1 else 0

        fun availableOn(rom: RomMatch?, sdk: Int = Build.VERSION.SDK_INT): List<SystemFlag> {
            val major = majorOf(rom)
            return entries.filter { major >= it.minMajor && sdk >= it.minSdk }
        }
    }
}

enum class FlagState {
    OFF,
    ON,

    /** Увімкнено не нами: початкового значення немає, тож безпечно вимкнути не можна. */
    NATIVE
}

/** Перемикає прапорці від root або, якщо вистачає, від shell. Викликати поза головним потоком. */
class SystemFlagController(
    private val prefs: SharedPreferences,
    private val rescue: BootRescue = BootRescue(),
    private val major: Int = 0,
    private val exec: (String) -> RootManager.CmdResult = { RootManager.execRoot(it) }
) {

    fun state(flag: SystemFlag): FlagState = when {
        flag.values.any { prefs.contains(originalKey(it.key)) } -> if (isUndone(flag)) FlagState.OFF else FlagState.ON
        flag.valuesOn(major).all { (key, value) -> read(key) == value } -> if (flag.isAndroid) FlagState.ON else FlagState.NATIVE
        else -> FlagState.OFF
    }

    /** Значення вже повернув [BootRescue] чи оновлення прошивки. */
    private fun isUndone(flag: SystemFlag): Boolean {
        val saved = flag.values.keys.filter { prefs.contains(originalKey(it)) }
        if (saved.any { read(it) != prefs.getString(originalKey(it), null) }) return false
        prefs.edit(commit = true) { saved.forEach { remove(originalKey(it)) } }
        return true
    }

    /** Команди, що повернуть початкові значення всіх змінених прапорців. */
    private fun updateRescue(): RootManager.CmdResult {
        val commands = SystemFlag.entries.flatMap { it.values.keys }.mapNotNull { key ->
            prefs.getString(originalKey(key), null)?.let { writeCommand(key, it) }
        }
        return if (commands.isEmpty()) rescue.remove() else rescue.install(commands)
    }

    /** Або застосовує всі значення, або повертає попередні. */
    fun enable(flag: SystemFlag): RootManager.CmdResult {
        val originals = flag.values.keys.associateWith { key ->
            read(key) ?: return RootManager.CmdResult(-1, "", "read_failed", used = key.name)
        }
        // Спершу зберігаємо: якщо процес вб'ють посеред запису, початкові значення не загубляться.
        // Збережене раніше не замінюємо: після невдалого вимкнення в системі лишилося вже наше значення.
        val fresh = originals.filterKeys { !prefs.contains(originalKey(it)) }
        prefs.edit(commit = true) { fresh.forEach { (key, value) -> putString(originalKey(key), value) } }
        val guard = updateRescue()
        // Властивості діють ще до запуску застосунку, тож без захисту від бутлупу їх не змінюємо.
        if (!guard.ok && !flag.worksWithShell) {
            prefs.edit(commit = true) { fresh.keys.forEach { remove(originalKey(it)) } }
            return guard.copy(err = guard.err.ifBlank { "rescue_not_installed" })
        }
        for ((key, value) in flag.valuesOn(major)) {
            val result = write(key, value)
            if (!result.ok) {
                disable(flag)
                return result
            }
        }
        return RootManager.CmdResult(0, "", "")
    }

    /** Повертає значення, що були до [enable]. Те, що повернути не вдалося, лишається збереженим для повтору. */
    fun disable(flag: SystemFlag): RootManager.CmdResult {
        var failure: RootManager.CmdResult? = null
        for (key in flag.values.keys) {
            val original = prefs.getString(originalKey(key), null) ?: if (flag.isAndroid) "" else continue
            val result = if (read(key) == original) RootManager.CmdResult(0, "", "") else write(key, original)
            if (result.ok) prefs.edit(commit = true) { remove(originalKey(key)) } else failure = failure ?: result
        }
        updateRescue()
        return failure ?: RootManager.CmdResult(0, "", "")
    }

    /** Порожній рядок — ключ не задано, null — прочитати не вдалося. */
    private fun read(key: FlagKey): String? {
        val command = when (key) {
            is FlagKey.GlobalSetting -> "settings get global ${key.name}"
            is FlagKey.Property -> "getprop ${key.name}"
        }
        val result = exec(command)
        return if (result.ok) result.out.trim().takeUnless { it == "null" }.orEmpty() else null
    }

    private fun write(key: FlagKey, value: String): RootManager.CmdResult {
        val result = exec(writeCommand(key, value))
        val actual = read(key)
        return if (actual == value) {
            RootManager.CmdResult(0, value, "")
        } else {
            RootManager.CmdResult(-1, actual.orEmpty(), result.err.ifBlank { "readback_mismatch" }, used = key.name)
        }
    }

    private fun writeCommand(key: FlagKey, value: String): String {
        val quoted = RootManager.shellQuote(value)
        return when (key) {
            is FlagKey.GlobalSetting ->
                if (value.isEmpty()) "settings delete global ${key.name}" else "settings put global ${key.name} $quoted"
            is FlagKey.Property -> propertyCommand(key.name, value, quoted)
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
