package com.craftforge.app.util

import android.annotation.SuppressLint
import android.app.ActivityManager
import android.app.ApplicationExitInfo
import android.content.Context
import android.util.Log
import androidx.core.content.edit
import com.craftforge.app.BuildConfig
import java.io.File
import java.time.Instant
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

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

        /** Журнал процесу; задає застосунок під час запуску. */
        @Volatile
        internal var default: CrashLog? = null

        private val recorded = ConcurrentHashMap.newKeySet<String>()

        /**
         * Помилка, після якої застосунок працює далі. Ту саму пишемо раз за запуск: екран повторює
         * завантаження щомиті, і повтори витіснили б із журналу решту збоїв.
         */
        internal fun record(source: String, error: Throwable) {
            Log.e("CrashLog", "$source failed", error)
            val log = default ?: return
            if (recorded.add("$source ${error.javaClass.name} ${error.stackTrace.firstOrNull()}")) {
                runCatching { log.add("$source\n${error.stackTraceToString()}") }
            }
        }

        /** Дані для екрана: null замість винятку, бо виняток під час завантаження закрив би застосунок. */
        internal suspend fun <T : Any> loadOrNull(source: String, load: suspend () -> T?): T? = try {
            withContext(Dispatchers.IO) { load() }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            record(source, e)
            null
        }

        /** Без обробника помилка однієї фонової дії закрила б увесь застосунок разом зі службами. */
        internal fun handler(source: String, onError: () -> Unit = {}) = CoroutineExceptionHandler { _, error ->
            record(source, error)
            onError()
        }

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

        private val OBJECT_ID = Regex("@[0-9a-f]+")

        /** Той самий збій, що повторився, показуємо раз: інакше він витісняє зі звіту все інше. */
        internal fun describe(crashes: List<Crash>): List<String> = crashes.groupBy { it.text.replace(OBJECT_ID, "@") }.values.map { same ->
            val earlier = same.drop(1).joinToString { Instant.ofEpochMilli(it.timeMs).toString() }
            "${Instant.ofEpochMilli(same.first().timeMs)} ${same.first().text.trimEnd()}\n" + if (earlier.isEmpty()) "" else "the same earlier: $earlier\n"
        }

        private fun prefs(context: Context) = context.getSharedPreferences("CrashLog", Context.MODE_PRIVATE)

        /** Чому система завершувала процес: без цього не видно, звідки перерви в роботі служб. Опис може містити чужі назви, тож беремо лише назву уточненої причини. */
        fun processExits(context: Context): List<String> = runCatching {
            context.getSystemService(ActivityManager::class.java).getHistoricalProcessExitReasons(null, 0, MAX_EXITS).map {
                val reason = if (isMemoryLimit(it.reason, it.description)) "app memory limit" else EXIT_REASONS[it.reason] ?: "reason ${it.reason}"
                "${Instant.ofEpochMilli(it.timestamp)} $reason${detail(it.toString())}, status ${it.status}, importance ${it.importance}${memory(it.pss, it.rss)}"
            }
        }.getOrDefault(emptyList())

        /** З Android 17 система завершує застосунок, що зайняв забагато пам'яті. До 17 QPR2 це видно лише з опису. */
        internal fun isMemoryLimit(reason: Int, description: String?): Boolean =
            reason == REASON_MEMORY_LIMITER || (reason == ApplicationExitInfo.REASON_OTHER && "MemoryLimiter" in description.orEmpty())

        private const val REASON_MEMORY_LIMITER = 17

        private val SUBREASON = Regex(" subreason=\\d+ \\(([A-Z_ ]+)\\)")

        /** Уточнену причину Android віддає лише текстом. Без неї не видно, чи систему змусила пам'ять, чи застосунок закрила прошивка. */
        internal fun detail(exit: String): String =
            SUBREASON.find(exit)?.groupValues?.get(1)?.takeIf { it != "UNKNOWN" }?.let { " (${it.lowercase()})" }.orEmpty()

        /** Нуль означає, що система не встигла виміряти пам'ять, а не що її не було. */
        internal fun memory(pssKb: Long, rssKb: Long): String = when {
            pssKb > 0 -> ", pss ${pssKb / 1024} MB"
            rssKb > 0 -> ", rss ${rssKb / 1024} MB"
            else -> ""
        }

        private const val MAX_EXITS = 15

        // Числа нових причин старіший Android просто не поверне.
        @SuppressLint("InlinedApi")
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
            ApplicationExitInfo.REASON_FREEZER to "frozen app was called",
            ApplicationExitInfo.REASON_PACKAGE_STATE_CHANGE to "package was disabled or changed",
            ApplicationExitInfo.REASON_PACKAGE_UPDATED to "app was updated",
            ApplicationExitInfo.REASON_OTHER to "stopped by the system"
        )

        /** Зависання та збої в нативному коді помічає лише система; винятки Java записуємо самі. */
        private fun exits(context: Context, since: Long): List<Crash> = runCatching {
            context.getSystemService(ActivityManager::class.java)
                .getHistoricalProcessExitReasons(null, 0, 0)
                .filter { it.timestamp > since }
                .mapNotNull { exit ->
                    val kind = when {
                        exit.reason == ApplicationExitInfo.REASON_ANR -> "ANR"
                        exit.reason == ApplicationExitInfo.REASON_CRASH_NATIVE -> "native crash"
                        isMemoryLimit(exit.reason, exit.description) -> "app memory limit${memory(exit.pss, exit.rss)}"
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
