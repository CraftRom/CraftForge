package com.craftforge.app.util

import android.content.res.Resources
import androidx.annotation.StringRes
import com.craftforge.app.R

/** Пояснює звичайними словами те, що видно в журналах збоїв. Чого журнал не доводить, про те мовчить. */
internal class LogNotes(private val resources: Resources, private val ownPackage: String) {

    enum class CrashReason(@param:StringRes val text: Int, vararg val exceptions: String) {
        NO_HANDLER(R.string.note_no_handler, "ActivityNotFoundException"),
        MEMORY(R.string.note_memory, "OutOfMemoryError"),
        PERMISSION(R.string.note_permission, "SecurityException"),
        LIBRARY(R.string.note_library, "UnsatisfiedLinkError"),
        STORAGE(R.string.note_storage, "SQLiteFullException"),
        SERVICE(R.string.note_service, "ForegroundServiceDidNotStartInTimeException", "ForegroundServiceStartNotAllowedException"),
        SYSTEM_GONE(R.string.note_system_gone, "DeadSystemException", "DeadSystemRuntimeException"),
        NATIVE(R.string.note_native)
    }

    data class Crash(val process: String, val reason: CrashReason?)

    /** Для запису зі списку збоїв. */
    fun event(tag: String, log: String): List<String> = when {
        tag.equals("SYSTEM_LAST_KMSG", ignoreCase = true) ->
            restart(log, BOOT_REASON.find(log)?.groupValues?.get(1)?.let(BootLog::causeOf) ?: BootCause.UNKNOWN)
        tag.equals("system_app_crash", ignoreCase = true) -> {
            val crash = crashes(log).firstOrNull()
            if (crash == null) emptyList() else listOfNotNull(
                if (isOwn(crash)) null else resources.getString(R.string.note_other_app, crash.process),
                crash.reason?.let { resources.getString(it.text) }
            )
        }
        else -> emptyList()
    }

    /** Журнал ядра перед перезапуском, причину якого назвала система. */
    fun restart(log: String, cause: BootCause): List<String> {
        val lines = log.lines().filterNot(BOOT_REASON::containsMatchIn)
        val title = when (cause) {
            BootCause.UPDATE -> R.string.note_restart_update
            BootCause.USER -> R.string.note_restart_user
            else -> return emptyList()
        }
        // Сама назва причини ще не доказ: телефон міг зависнути вже під час вимкнення.
        if (lines.any(KernelLogText::isCrash) || lines.none(KernelLogText::isRestart)) return emptyList()
        return listOfNotNull(
            resources.getString(title),
            if (lines.any(STOPPED_CORE::containsMatchIn)) resources.getString(R.string.note_stopped_cores) else null
        )
    }

    /** Останні падіння з logcat: спершу найновіші. */
    fun appCrashes(log: String): List<String> {
        val all = crashes(log)
        if (all.isEmpty()) return emptyList()
        val summary = resources.getString(if (all.any(::isOwn)) R.string.note_own_among else R.string.note_own_absent)
        return listOf(summary) + all.reversed().distinct().take(MAX_CRASHES).map {
            it.process + it.reason?.let { reason -> ": " + resources.getString(reason.text) }.orEmpty()
        }
    }

    private fun isOwn(crash: Crash) = crash.process.substringBefore(':') == ownPackage

    companion object {
        private const val MAX_CRASHES = 5
        private val BOOT_REASON = Regex("^Last boot reason: *(\\S+)", RegexOption.MULTILINE)
        private val STOPPED_CORE = Regex("CPU\\d+: stopping")

        private val LOGCAT_PREFIX = Regex("^\\d\\d-\\d\\d \\S+ +\\w/[^(]*\\( *\\d+\\): ?")
        private val PROCESS = Regex("^Process: ([^\\s,]+)")
        private val NATIVE_PROCESS = Regex(">>> (\\S+) <<<")
        private val EXCEPTION = Regex("\\b(?:[\\w$]+\\.)+(?:[\\w$]+\\$)?(\\w+(?:Exception|Error))\\b")

        /** Падіння в тому порядку, у якому вони записані. */
        internal fun crashes(log: String): List<Crash> {
            val found = mutableListOf<Crash>()
            var isOpen = false
            for (raw in log.lineSequence()) {
                val line = raw.replace(LOGCAT_PREFIX, "").trim()
                val native = NATIVE_PROCESS.find(line)
                val process = PROCESS.find(line)
                when {
                    // Падіння самої системи процесу не називає, тож його винятки не належать попередньому застосунку.
                    "FATAL EXCEPTION" in line -> isOpen = false
                    native != null -> {
                        found += Crash(native.groupValues[1], CrashReason.NATIVE)
                        isOpen = false
                    }
                    process != null -> {
                        found += Crash(process.groupValues[1], null)
                        isOpen = true
                    }
                    isOpen && !line.startsWith("at ") -> {
                        // Першопричина стоїть останньою, після всіх «Caused by».
                        val name = EXCEPTION.find(line.removePrefix("Caused by: "))?.takeIf { it.range.first == 0 }?.groupValues?.get(1)
                        if (name != null) found[found.lastIndex] = found.last().copy(reason = CrashReason.entries.firstOrNull { name in it.exceptions })
                    }
                }
            }
            return found
        }
    }
}
