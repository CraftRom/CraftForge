package com.craftforge.app.util

import android.util.Log
import java.io.File
import java.io.InputStream
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread

object RootManager {

    private const val TAG = "RootManager"

    data class CmdResult(
        val code: Int,
        val out: String,
        val err: String,
        val used: String? = null
    ) {
        val ok: Boolean get() = code == 0
    }

    private class CachedRead(val value: String?, val atNanos: Long)

    @Volatile
    private var cachedSu: String? = null

    @Volatile
    private var lastSuFailureNanos: Long? = null

    private val shellLock = Any()
    private var shell: RootShell? = null
    private var persistentShellUnsupported = false

    private val existsCache = ConcurrentHashMap<String, Boolean>()
    private val writableCache = ConcurrentHashMap<String, Boolean>()
    private val readCache = ConcurrentHashMap<String, CachedRead>()

    /** Значення вузлів змінює й сама система, тому кеш лише згладжує серію читань поспіль. */
    private val READ_TTL_NANOS = TimeUnit.MILLISECONDS.toNanos(1_500)

    /** Після відмови не перебираємо всі шляхи su на кожну команду. */
    private val SU_RETRY_NANOS = TimeUnit.SECONDS.toNanos(5)

    /** Користувачеві потрібен час, щоб відповісти на запит root-менеджера. */
    private const val SU_PROMPT_TIMEOUT_SEC = 30L

    private const val CACHE_LIMIT = 512

    private fun <K, V> cachePut(map: ConcurrentHashMap<K, V>, key: K, value: V) {
        if (map.size >= CACHE_LIMIT) map.clear()
        map[key] = value
    }


    private val defaultSuCandidates = listOf(
        "su",
        "/system/bin/su",
        "/system/xbin/su",
        "/sbin/su",
        "/su/bin/su",
        "/data/adb/magisk/su",
        "/data/adb/ksu/bin/su",
        "/data/adb/ap/bin/su",
        "/data/adb/apatch/bin/su"
    )

    /** Замінюється в тестах на локальну оболонку. */
    @Volatile
    internal var suCandidates: List<String> = defaultSuCandidates

    internal fun resetForTests(candidates: List<String>) {
        synchronized(shellLock) {
            shell?.close()
            shell = null
            persistentShellUnsupported = false
        }
        cachedSu = null
        lastSuFailureNanos = null
        suCandidates = candidates
        clearNodeCaches()
    }

    private fun shQuote(s: String): String = "'" + s.replace("'", "'\\''") + "'"

    fun shellQuote(s: String): String = shQuote(s)

    /**
     * Потоки вичитуються паралельно з очікуванням: інакше процес із виводом, більшим за буфер
     * каналу (~64 КБ), блокується назавжди, а виклик завершується хибним тайм-аутом.
     */
    private fun runProcess(cmd: List<String>, timeoutSec: Long = 12): CmdResult {
        return try {
            val p = ProcessBuilder(cmd).start()
            runCatching { p.outputStream.close() }
            val out = drain(p.inputStream)
            val err = drain(p.errorStream)

            if (!p.waitFor(timeoutSec, TimeUnit.SECONDS)) {
                p.destroy()
                return CmdResult(-1, "", "timeout", used = cmd.firstOrNull())
            }
            CmdResult(p.exitValue(), out(), err(), used = cmd.firstOrNull())
        } catch (t: Exception) {
            if (t is InterruptedException) Thread.currentThread().interrupt()
            CmdResult(-1, "", t.message ?: "exception", used = cmd.firstOrNull())
        }
    }

    private fun drain(stream: InputStream): () -> String {
        val buffer = StringBuffer()
        val reader = thread(isDaemon = true) {
            runCatching { stream.bufferedReader().forEachLine { buffer.append(it).append('\n') } }
        }
        return {
            reader.join(1_000)
            buffer.toString().trim()
        }
    }

    private fun testSu(suPath: String): Boolean {
        val r = runProcess(listOf(suPath, "-c", "id -u"), SU_PROMPT_TIMEOUT_SEC)
        val ok = r.ok && r.out.trim() == "0"
        Log.d(TAG, "testSu: $suPath -> ok=$ok code=${r.code} out='${r.out}' err='${r.err}'")
        return ok
    }

    /** Чи реально надано root (а не лише знайдено файл su). Може показати запит root-менеджера. */
    fun hasRoot(): Boolean = resolveSu() != null

    @Synchronized
    fun resolveSu(): String? {
        cachedSu?.let { return it }
        lastSuFailureNanos?.let { if (System.nanoTime() - it < SU_RETRY_NANOS) return null }

        for (candidate in suCandidates) {
            if (testSu(candidate)) {
                cachedSu = candidate
                lastSuFailureNanos = null
                // До отримання root недоступні вузли могли закешуватись як відсутні.
                clearNodeCaches()
                Log.i(TAG, "resolveSu: using $candidate")
                return candidate
            }
        }

        lastSuFailureNanos = System.nanoTime()
        Log.w(TAG, "resolveSu: no working su found")
        return null
    }

    /** Повертає робочу постійну оболонку або null, якщо менеджер root її не підтримує. */
    private fun obtainShell(su: String): RootShell? = synchronized(shellLock) {
        if (persistentShellUnsupported) return null
        shell?.takeIf { it.isAlive }?.let { return it }
        shell = null
        val fresh = runCatching { RootShell(listOf(su)) }.getOrNull() ?: return null
        val probe = fresh.exec("id -u", timeoutSec = 12)
        if (probe.ok && probe.out == "0") {
            shell = fresh
            fresh
        } else {
            Log.w(TAG, "obtainShell: persistent shell unavailable (${probe.err}), using one-shot su")
            fresh.close()
            persistentShellUnsupported = true
            null
        }
    }

    fun execRoot(cmd: String, timeoutSec: Long = 12): CmdResult {
        val su = resolveSu()
            ?: return CmdResult(-1, "", "no_su", used = null)

        val r = obtainShell(su)?.exec(cmd, timeoutSec) ?: runProcess(listOf(su, "-c", cmd), timeoutSec)
        if (!r.ok) {
            Log.w(TAG, "execRoot FAIL code=${r.code} used=${r.used} cmd=$cmd err=${r.err}")
        } else {
            Log.d(TAG, "execRoot OK used=${r.used} cmd=$cmd out=${r.out}")
        }
        return r
    }

    /** Окремий процес для довгих операцій (swapoff, mkswap), щоб вони не блокували спільну сесію. */
    fun execRootIsolated(cmd: String, timeoutSec: Long): CmdResult {
        val su = resolveSu() ?: return CmdResult(-1, "", "no_su", used = null)
        return runProcess(listOf(su, "-c", cmd), timeoutSec)
    }

    fun execRootScript(commands: List<String>, timeoutSec: Long = 20): CmdResult =
        if (commands.isEmpty()) {
            CmdResult(0, "", "", used = "script")
        } else {
            execRootIsolated(commands.joinToString("\n"), timeoutSec)
        }

    fun clearNodeCaches() {
        existsCache.clear()
        writableCache.clear()
        readCache.clear()
    }

    fun invalidateNodeCache(path: String?) {
        if (path.isNullOrBlank()) return
        existsCache.remove(path)
        writableCache.remove(path)
        readCache.remove(path)
    }

    fun nodeExists(path: String, forceRefresh: Boolean = false): Boolean {
        if (!forceRefresh) {
            existsCache[path]?.let { return it }
        }

        val direct = runCatching { File(path).exists() }.getOrDefault(false)
        if (direct) {
            cachePut(existsCache, path, true)
            return true
        }

        val r = execRoot("[ -e ${shQuote(path)} ] && echo 1 || echo 0")
        val ok = r.out == "1"
        // Невдала перевірка (немає root, тайм-аут) не означає, що вузла не існує.
        if (r.ok) cachePut(existsCache, path, ok)
        return ok
    }

    fun nodeWritable(path: String, forceRefresh: Boolean = false): Boolean {
        if (!forceRefresh) {
            writableCache[path]?.let { return it }
        }

        val file = File(path)
        val directWritable = runCatching { file.exists() && file.canWrite() }.getOrDefault(false)
        if (directWritable) {
            cachePut(existsCache, path, true)
            cachePut(writableCache, path, true)
            return true
        }

        val r = execRoot("[ -w ${shQuote(path)} ] && echo 1 || echo 0")
        val ok = r.out == "1"
        if (r.ok) {
            if (ok) cachePut(existsCache, path, true)
            cachePut(writableCache, path, ok)
        }
        return ok
    }

    fun readNode(path: String, forceRefresh: Boolean = false): String? {
        if (!forceRefresh) {
            readCache[path]?.let { if (System.nanoTime() - it.atNanos < READ_TTL_NANOS) return it.value }
        }
        if (!nodeExists(path)) return null

        val value = runCatching {
            val file = File(path)
            if (file.canRead()) file.readText().trim().ifEmpty { null } else null
        }.getOrNull() ?: execRoot("cat ${shQuote(path)}").let { r -> if (r.ok) r.out.ifEmpty { null } else null }

        cachePut(readCache, path, CachedRead(value, System.nanoTime()))
        return value
    }

    /**
     * Записує значення й перевіряє, що ядро його прийняло. Успіх визначає [NodeValues.matches],
     * бо більшість вузлів повертають значення в іншому форматі.
     */
    fun writeNode(path: String, value: String, verify: Boolean = true, timeoutSec: Long = 12): CmdResult {
        if (!nodeExists(path)) {
            return CmdResult(-1, "", "node_missing", used = path)
        }
        val target = value.trim()
        if (verify) {
            val before = readNode(path, forceRefresh = true)
            if (NodeValues.matches(target, before)) {
                return CmdResult(0, before.orEmpty(), "noop_same_value", used = path)
            }
        }

        val write = execRoot("printf %s ${shQuote(target)} > ${shQuote(path)}", timeoutSec)
        readCache.remove(path)
        if (!verify) return write

        val after = readNode(path, forceRefresh = true)
        return if (write.ok && NodeValues.matches(target, after)) {
            CmdResult(0, after.orEmpty(), write.err, used = path)
        } else {
            CmdResult(
                code = if (write.code != 0) write.code else -1,
                out = after.orEmpty(),
                err = write.err.ifBlank { "readback_mismatch" },
                used = path
            )
        }
    }

    fun readNodeViaRoot(cmdOrPath: String): String? {
        val trimmed = cmdOrPath.trim()
        val cmd = if (trimmed.startsWith("cat ") || trimmed.contains(" ")) {
            trimmed
        } else {
            "cat ${shQuote(trimmed)}"
        }
        val r = execRoot(cmd)
        return if (r.ok) r.out else null
    }
}
