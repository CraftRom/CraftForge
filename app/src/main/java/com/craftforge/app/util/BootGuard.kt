package com.craftforge.app.util

import android.content.SharedPreferences
import android.os.SystemClock
import androidx.core.content.edit
import kotlinx.coroutines.delay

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
            remove(KEY_DISARMED)
        }
        return true
    }

    /**
     * Вмикає чи вимикає автозастосування. Поточне завантаження вважаємо вже обробленим: інакше [isMissed]
     * запустив би службу, щойно користувач знову відкриє застосунок.
     */
    fun setRunOnBoot(on: Boolean, boot: Int) = prefs.edit {
        putBoolean(KEY_RUN_ON_BOOT, on)
        if (on && boot > 0) putInt(KEY_LAST_BOOT, boot)
    }

    /** Подія про це завантаження не дійшла: деякі прошивки не дають застосункам запускатися самим. */
    fun isMissed(boot: Int): Boolean =
        boot > 0 && prefs.getBoolean(KEY_RUN_ON_BOOT, false) && prefs.getInt(KEY_LAST_BOOT, 0) != boot

    /** Твіки застосовуються вперше після завантаження. */
    val isPending: Boolean get() = isDisarmed || prefs.getInt(KEY_UNSTABLE_BOOTS, 0) > 0

    /** Зберігається: службу можуть перезапустити, поки вона чекає на root, і захист не повинен зникнути. */
    private val isDisarmed: Boolean get() = prefs.getBoolean(KEY_DISARMED, false)

    /** Твіки застосувати не вдалося, тож це завантаження не рахуємо; [arm] повертає позначку. */
    fun disarm() { if (!isDisarmed) add(-1, disarmed = true) }

    fun arm() { if (isDisarmed) add(1, disarmed = false) }

    private fun add(change: Int, disarmed: Boolean) = prefs.edit(commit = true) {
        putInt(KEY_UNSTABLE_BOOTS, (prefs.getInt(KEY_UNSTABLE_BOOTS, 0) + change).coerceAtLeast(0))
        putBoolean(KEY_DISARMED, disarmed)
    }

    fun markStable() = prefs.edit(commit = true) {
        putInt(KEY_UNSTABLE_BOOTS, 0)
        remove(KEY_DISARMED)
    }

    companion object {
        const val KEY_RUN_ON_BOOT = "run_on_boot"
        const val KEY_UNSTABLE_BOOTS = "unstable_boot_count"
        private const val KEY_LAST_BOOT = "last_counted_boot"
        private const val KEY_DISARMED = "boot_guard_disarmed"
        const val MAX_UNSTABLE_BOOTS = 2
        const val STABILITY_WINDOW_MS = 90_000L
        private const val CHECKS = 3

        /**
         * Вікно стабільності, протягом якого твіки кілька разів звіряємо. Якщо звірка щось змінила, відлік
         * починається знову: небезпечною може бути саме ця, пізніша зміна.
         *
         * @param check повертає true, якщо щось змінила.
         */
        internal suspend fun awaitStable(now: () -> Long = SystemClock::elapsedRealtime, check: suspend (isLast: Boolean) -> Boolean) {
            var changedAt = now()
            repeat(CHECKS) { index ->
                delay(STABILITY_WINDOW_MS / CHECKS)
                if (check(index == CHECKS - 1)) changedAt = now()
            }
            delay((changedAt + STABILITY_WINDOW_MS - now()).coerceAtLeast(0))
        }
    }
}
