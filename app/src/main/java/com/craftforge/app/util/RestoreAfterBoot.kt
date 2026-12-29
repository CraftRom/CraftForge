package com.craftforge.app.util

import kotlinx.coroutines.delay

/**
 * Після завантаження root-менеджер може піднятися пізніше за застосунок, і про це ніхто не повідомляє. З однією
 * спробою заборона інтернету мовчки не діяла б до наступного запуску застосунку.
 *
 * @param steps назва й дія, що повертає true, коли робити вже нічого. Помилка однієї не зупиняє інших.
 */
internal suspend fun restoreAfterBoot(steps: Map<String, () -> Boolean>, attempts: Int, retryMs: Long = 10_000L) {
    var left = steps
    repeat(attempts) { attempt ->
        if (attempt > 0) delay(retryMs)
        left = left.filterNot { (name, step) -> runCatching(step).onFailure { CrashLog.record(name, it) }.getOrDefault(false) }
        if (left.isEmpty()) return
    }
}
