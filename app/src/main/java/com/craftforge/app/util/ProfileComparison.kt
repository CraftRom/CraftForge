package com.craftforge.app.util

import android.content.SharedPreferences
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

/**
 * Вмикає по черзі два профілі, вимірює кожен двічі й повертає вибір користувача. Профілі діють як автоматичні,
 * тож власні твіки збережено окремо й вони повернуться, навіть якщо процес зникне. ZRAM не перебудовується.
 */
class ProfileComparison(
    private val prefs: SharedPreferences,
    private val auto: AutoProfiles,
    private val profiles: TweakProfiles,
    private val measure: suspend (onProgress: (Float) -> Unit) -> Measurement?,
    private val settleMs: Long = 3_000L
) {
    /** @param failed скільки твіків ядро не прийняло: тоді виміряно не зовсім ті профілі. */
    data class Result(val first: Measurement, val second: Measurement, val failed: Int)

    /** @return null, якщо профіль зараз не перемкнути або його змінили посеред вимірювання. */
    suspend fun run(first: String, second: String, onProgress: (Float) -> Unit = {}): Result? {
        if (!RootManager.hasRoot() || !auto.isComparing.compareAndSet(expect = false, update = true)) return null
        try {
            val tweaks = listOf(first, second).associateWith { ref ->
                (if (ref == TweakProfiles.CUSTOM) auto.base(prefs) else profiles.resolve(ref, create = true)) ?: return null
            }
            // Дзеркальний порядок: телефон поволі гріється, і другий профіль інакше завжди програвав би.
            val order = listOf(first, second, second, first)
            val measured = mutableMapOf<String, Measurement>()
            var failed = 0
            order.forEachIndexed { index, ref ->
                val choice = AutoChoice(AutoTrigger.COMPARISON, ref)
                if (auto.active.value?.choice != choice) {
                    // Посеред вимірювання користувач міг вибрати профіль сам: його рішення не перекриваємо.
                    if (index > 0 && auto.active.value?.choice?.trigger != AutoTrigger.COMPARISON) return null
                    val summary = withContext(NonCancellable) { TweakApplier.switchAuto(prefs, auto, choice, tweaks.getValue(ref)) } ?: return null
                    failed = maxOf(failed, summary.failed)
                }
                delay(settleMs)
                val result = measure { onProgress((index + it) / order.size) } ?: return null
                measured[ref] = measured[ref]?.with(result) ?: result
            }
            return Result(measured.getValue(first), measured.getValue(second), failed)
        } finally {
            withContext(NonCancellable) {
                try {
                    restore()
                } finally {
                    auto.isComparing.value = false
                }
            }
        }
    }

    private suspend fun restore() {
        while (auto.active.value?.choice?.trigger == AutoTrigger.COMPARISON) {
            if (TweakApplier.switchAuto(prefs, auto, choice = null, tweaks = emptyMap()) != null) return
            // Користувач саме вирішує, чи залишити ризиковану зміну.
            delay(RETRY_MS)
        }
    }

    private companion object {
        const val RETRY_MS = 300L
    }
}
