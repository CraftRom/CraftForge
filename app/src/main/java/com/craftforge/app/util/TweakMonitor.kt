package com.craftforge.app.util

import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext

/** Вузол, у якому має лишатися збережене значення. */
data class NodeTarget(
    val group: TweakGroup,
    val path: String,
    val value: String,
    /** Скільки перших стовпчиків вузла справді діють; null — порівнюємо значення повністю. */
    val columns: Int? = null
) {
    fun isMetBy(actual: String): Boolean =
        when {
            columns != null -> NodeValues.leadingColumnsMatch(value, actual, columns)
            path.endsWith("/tcp_fastopen") -> actual.toIntOrNull()?.and(3)?.toString() == value
            else -> NodeValues.matches(value, actual)
        }
}

/** Твіки, які застосовуються разом: порядок записів усередині групи має значення. */
enum class TweakGroup { CPU, GPU, NODES }

/**
 * Стежить, чи не змінила система збережені твіки, і повертає змінені. Якщо вузол змінюють знову й знову,
 * після [MAX_ATTEMPTS] спроб поступаємося: це тепловий захист або служба виробника, і нескінченна
 * боротьба лише витрачала б батарею.
 */
class TweakMonitor(
    private val targets: suspend () -> List<NodeTarget>,
    private val readNodes: suspend (List<String>) -> Map<String, String>,
    private val reapply: suspend (Set<TweakGroup>) -> Unit,
    private val confirmDelayMs: Long = 3_000L
) {
    data class Report(val watched: Int, val restored: Int, val abandoned: Int)

    private class History(var attempts: Int = 0, var stableChecks: Int = 0)

    private val history = mutableMapOf<NodeTarget, History>()
    private var restored = 0

    suspend fun check(): Report {
        var current = targets()
        val candidates = changed(current).toSet()
        if (candidates.isNotEmpty()) {
            // Короткі підсилення під час запуску застосунків — звична робота системи, їх не чіпаємо.
            delay(confirmDelayMs)
            TweakQueue.run {
                current = targets()
                // Підтверджуємо лише ті самі значення, які відрізнялися до паузи.
                restore(current.filter { it in candidates })
            }
        }
        history.keys.retainAll(current.toSet())
        return Report(current.size, restored, current.count(::isAbandoned))
    }

    private suspend fun restore(candidates: List<NodeTarget>) {
        if (candidates.isEmpty()) return
        val values = readNodes(candidates.map { it.path }.distinct())
        val drifted = candidates.filter { target -> values[target.path]?.let(target::isMetBy) == false }
        if (drifted.isEmpty()) return
        // Вимкнення екрана скасовує очікування й читання, але розпочатий запис завершуємо.
        currentCoroutineContext().ensureActive()
        withContext(NonCancellable) {
            drifted.forEach { history.getOrPut(it) { History() }.attempts++ }
            reapply(drifted.map { it.group }.toSet())
            val now = readNodes(drifted.map { it.path })
            restored += drifted.count { target -> now[target.path]?.let(target::isMetBy) == true }
        }
    }

    private fun isAbandoned(target: NodeTarget) = (history[target]?.attempts ?: 0) >= MAX_ATTEMPTS

    /** Вузли, яких зараз немає (наприклад, вимкнено весь кластер), зміненими не вважаємо. */
    private suspend fun changed(all: List<NodeTarget>): List<NodeTarget> {
        if (all.isEmpty()) return emptyList()
        val values = readNodes(all.map { it.path }.distinct())
        return all.filter { target ->
            val actual = values[target.path] ?: return@filter false
            val met = target.isMetBy(actual)
            history[target]?.let { past ->
                past.stableChecks = if (met) past.stableChecks + 1 else 0
                if (past.stableChecks >= STABLE_CHECKS) history.remove(target)
            }
            !met && !isAbandoned(target)
        }
    }

    companion object {
        const val MAX_ATTEMPTS = 3

        /** Після стількох перевірок поспіль без змін вважаємо, що втручання припинилося. */
        const val STABLE_CHECKS = 10
    }
}
