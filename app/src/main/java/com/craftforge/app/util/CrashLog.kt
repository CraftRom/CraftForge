package com.craftforge.app.util

import android.app.ActivityManager
import android.app.ApplicationExitInfo
import android.content.Context
import androidx.core.content.edit
import com.craftforge.app.BuildConfig
import java.io.File
import java.time.Instant

/** Збої застосунку. Лишаються на телефоні, доки користувач сам не поділиться звітом. */
class CrashLog internal constructor(private val folder: File, private val systemCrashes: () -> List<Crash>, private val now: () -> Long = System::currentTimeMillis) {

    data class Crash(val timeMs: Long, val text: String)

    fun install() {
        val next = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, error ->
            // Запис журналу не повинен завадити системі показати збій.
            runCatching { add("CraftForge ${BuildConfig.VERSION_NAME}, thread ${thread.name}\n${error.stackTraceToString()}") }
            next?.uncaughtException(thread, error)
        }
    }

    internal fun add(text: String) {
        folder.mkdirs()
        File(folder, "${now()}$SUFFIX").writeText(text.take(MAX_CHARS))
        files().drop(MAX_CRASHES).forEach { it.delete() }
    }

    /** Найновіші спершу. Читає диск. */
    fun list(): List<Crash> {
        val own = files().mapNotNull { file ->
            val time = file.name.removeSuffix(SUFFIX).toLongOrNull() ?: return@mapNotNull null
            runCatching { Crash(time, file.readText()) }.getOrNull()
        }
        return (own + systemCrashes()).sortedByDescending { it.timeMs }.take(MAX_CRASHES)
    }

    fun clear() = files().forEach { it.delete() }

    private fun files(): List<File> = folder.listFiles().orEmpty().filter { it.name.endsWith(SUFFIX) }.sortedByDescending { it.name }

    companion object {
        private const val SUFFIX = ".txt"
        private const val MAX_CRASHES = 5
        private const val MAX_CHARS = 8_000
        private const val KEY_CLEARED_AT = "cleared_at"

        fun open(context: Context): CrashLog {
            val app = context.applicationContext
            val since = prefs(app).getLong(KEY_CLEARED_AT, 0L)
            return CrashLog(File(app.filesDir, "crashes"), { exits(app, since) })
        }

        fun clear(context: Context) {
            open(context).clear()
            ServiceLog.open(context).clear()
            prefs(context).edit { putLong(KEY_CLEARED_AT, System.currentTimeMillis()) }
        }

        private fun prefs(context: Context) = context.getSharedPreferences("CrashLog", Context.MODE_PRIVATE)

        /** Чому система завершувала процес: без цього не видно, звідки перерви в роботі служб. Опис може містити чужі назви, тож його немає. */
        fun processExits(context: Context): List<String> = runCatching {
            context.getSystemService(ActivityManager::class.java).getHistoricalProcessExitReasons(null, 0, MAX_EXITS).map {
                val reason = EXIT_REASONS[it.reason] ?: "reason ${it.reason}"
                "${Instant.ofEpochMilli(it.timestamp)} $reason, status ${it.status}, importance ${it.importance}, pss ${it.pss / 1024} MB"
            }
        }.getOrDefault(emptyList())

        private const val MAX_EXITS = 15
        private val EXIT_REASONS = mapOf(
            ApplicationExitInfo.REASON_EXIT_SELF to "exited itself",
            ApplicationExitInfo.REASON_SIGNALED to "killed by a signal",
            ApplicationExitInfo.REASON_LOW_MEMORY to "low memory",
            ApplicationExitInfo.REASON_CRASH to "crash",
            ApplicationExitInfo.REASON_CRASH_NATIVE to "native crash",
            ApplicationExitInfo.REASON_ANR to "ANR",
            ApplicationExitInfo.REASON_INITIALIZATION_FAILURE to "failed to start",
            ApplicationExitInfo.REASON_PERMISSION_CHANGE to "permission changed",
            ApplicationExitInfo.REASON_EXCESSIVE_RESOURCE_USAGE to "excessive resource usage",
            ApplicationExitInfo.REASON_USER_REQUESTED to "stopped by the user",
            ApplicationExitInfo.REASON_USER_STOPPED to "user profile stopped",
            ApplicationExitInfo.REASON_DEPENDENCY_DIED to "dependency died",
            ApplicationExitInfo.REASON_OTHER to "stopped by the system"
        )

        /** Зависання та збої в нативному коді помічає лише система; винятки Java записуємо самі. */
        private fun exits(context: Context, since: Long): List<Crash> = runCatching {
            context.getSystemService(ActivityManager::class.java)
                .getHistoricalProcessExitReasons(null, 0, 0)
                .filter { it.timestamp > since }
                .mapNotNull { exit ->
                    val kind = when (exit.reason) {
                        ApplicationExitInfo.REASON_ANR -> "ANR"
                        ApplicationExitInfo.REASON_CRASH_NATIVE -> "native crash"
                        else -> return@mapNotNull null
                    }
                    val main = if (exit.reason == ApplicationExitInfo.REASON_ANR) mainThread(exit) else ""
                    Crash(exit.timestamp, "$kind: ${exit.description.orEmpty()}\n$main".trim())
                }
        }.getOrDefault(emptyList())

        /** Із великого дампу всіх потоків потрібен лише головний: саме він і завис. */
        private fun mainThread(exit: ApplicationExitInfo): String = runCatching {
            exit.traceInputStream?.bufferedReader()?.useLines { lines ->
                lines.dropWhile { !it.startsWith("\"main\"") }.takeWhile { it.isNotBlank() }.take(60).joinToString("\n")
            }
        }.getOrNull().orEmpty()
    }
}
