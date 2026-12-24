package com.craftforge.app.util

import android.content.SharedPreferences
import androidx.core.content.edit

/**
 * Захист від bootloop. Перед автозастосуванням при старті ставиться позначка, яка знімається, коли
 * система пропрацювала [STABILITY_WINDOW_MS] після застосування. Якщо позначка пережила
 * [MAX_UNSTABLE_BOOTS] завантажень поспіль, збережені твіки, імовірно, валять систему, і
 * автозастосування вимикається (самі налаштування лишаються).
 */
class BootGuard(private val prefs: SharedPreferences) {

    /**
     * @param boot номер завантаження, 0 — невідомий. Деякі прошивки повідомляють про одне завантаження
     * кількома подіями, і без номера одне перезавантаження рахувалося б за два.
     * @return true, якщо твіки можна застосовувати на цьому завантаженні.
     */
    fun onBoot(boot: Int = 0): Boolean {
        if (boot > 0 && prefs.getInt(KEY_LAST_BOOT, 0) == boot) return true
        val unstable = prefs.getInt(KEY_UNSTABLE_BOOTS, 0)
        if (unstable >= MAX_UNSTABLE_BOOTS) {
            prefs.edit(commit = true) {
                putBoolean(KEY_RUN_ON_BOOT, false)
                putInt(KEY_UNSTABLE_BOOTS, 0)
            }
            return false
        }
        // commit, а не apply: після падіння ядра асинхронний запис може не потрапити на диск.
        prefs.edit(commit = true) {
            putInt(KEY_UNSTABLE_BOOTS, unstable + 1)
            putInt(KEY_LAST_BOOT, boot)
        }
        return true
    }

    /** Твіки застосовуються вперше після завантаження. */
    val isPending: Boolean get() = prefs.getInt(KEY_UNSTABLE_BOOTS, 0) > 0

    /** Твіки застосувати не вдалося, тож це завантаження не рахуємо; [arm] повертає позначку. */
    fun disarm() = add(-1)

    fun arm() = add(1)

    private fun add(change: Int) = prefs.edit(commit = true) {
        putInt(KEY_UNSTABLE_BOOTS, (prefs.getInt(KEY_UNSTABLE_BOOTS, 0) + change).coerceAtLeast(0))
    }

    fun markStable() = prefs.edit(commit = true) { putInt(KEY_UNSTABLE_BOOTS, 0) }

    companion object {
        const val KEY_RUN_ON_BOOT = "run_on_boot"
        const val KEY_UNSTABLE_BOOTS = "unstable_boot_count"
        private const val KEY_LAST_BOOT = "last_counted_boot"
        const val MAX_UNSTABLE_BOOTS = 2
        const val STABILITY_WINDOW_MS = 90_000L
    }
}
