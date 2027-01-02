package com.craftforge.app.util

import java.io.File

/**
 * Про які вузли питали минулого разу: наступний запуск прочитає їх усі одним запитом.
 *
 * Файл містить лише шляхи й вид питання, а не самі команди: виконувати з правами root прочитане з файлу не можна.
 * Значень тут немає теж, їх завжди дає ядро.
 */
internal class QuestionMemory(private val file: File) {

    /** @return null, якщо ще нічого не запам'ятали. */
    fun load(): List<String>? = runCatching { file.readLines() }.getOrNull()?.mapNotNull { line ->
        val kind = line.take(1).toIntOrNull() ?: return@mapNotNull null
        val path = line.drop(2)
        if (isSafe(path)) RootManager.nodeCommands(path).getOrNull(kind) else null
    }?.takeIf { it.isNotEmpty() }

    fun save(asked: Collection<String>) {
        val lines = asked.mapNotNull { command ->
            val path = QUOTED.find(command)?.groupValues?.get(1)?.takeIf(::isSafe) ?: return@mapNotNull null
            RootManager.nodeCommands(path).indexOf(command).takeIf { it >= 0 }?.let { "$it $path" }
        }.sorted().take(MAX_LINES)
        // Без потреби пам'ять телефона не зношуємо.
        runCatching { if (lines.isNotEmpty() && lines != file.readLinesOrEmpty()) file.writeText(lines.joinToString("\n")) }
    }

    private fun File.readLinesOrEmpty() = if (exists()) readLines() else emptyList()

    companion object {
        private val QUOTED = Regex("'(/[^']+)'")
        private val PATH = Regex("/(sys|proc|dev)/[A-Za-z0-9_./:@,+-]+")
        private const val MAX_LINES = 2_000

        /**
         * Після зміни ядра пороги міграції могли б закрити сусідні вже самим читанням, тож їх наперед не читаємо:
         * див. [CpuTweak.usableNodes].
         */
        private fun isSafe(path: String) = PATH.matches(path) && ".." !in path &&
            CpuTweak.entries.none { tweak -> tweak.isThreshold && path in tweak.nodes }
    }
}
