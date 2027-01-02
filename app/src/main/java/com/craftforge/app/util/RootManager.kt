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
        val used: String? = null,
        /** Ядро прийняло значення, але система зараз тримає жорсткішу межу (нагрів, енергозбереження). */
        val limited: Boolean = false
    ) {
        val ok: Boolean get() = code == 0

        /** Ядро відмовило саме в цьому значенні. */
        val isRejected: Boolean get() = !ok && !isTemporary(err)
    }

    private class CachedRead(val value: String?, val atNanos: Long)

    @Volatile
    private var cachedSu: String? = null

    @Volatile
    private var lastSuFailureNanos: Long? = null

    /** Що відповів кожен шлях su, коли root отримати не вдалося; для звіту діагностики. */
    @Volatile
    var suFailures: List<String> = emptyList()
        private set

    private val suLock = Any()
    private val shellLock = Any()
    private var shell: RootShell? = null
    private var persistentShellUnsupported = false

    /** Сесія вже раз не відповіла вчасно. */
    private var hasShellStalled = false

    private val existsCache = ConcurrentHashMap<String, Boolean>()
    private val writableCache = ConcurrentHashMap<String, Boolean>()
    private val acceptsCache = ConcurrentHashMap<String, Boolean>()
    private val readCache = ConcurrentHashMap<String, CachedRead>()

    /** Значення вузлів змінює й сама система, тому кеш лише згладжує серію читань поспіль. */
    private val READ_TTL_NANOS = TimeUnit.MILLISECONDS.toNanos(1_500)

    /** Після відмови не перебираємо всі шляхи su на кожну команду. */
    private val SU_RETRY_NANOS = TimeUnit.SECONDS.toNanos(5)

    /** Користувачеві потрібен час, щоб відповісти на запит root-менеджера. */
    private const val SU_PROMPT_TIMEOUT_SEC = 30L

    private const val CACHE_LIMIT = 512

    private const val NODE_MARK = "@craftforge-node "

    internal const val NO_ANSWER = "no answer to the request"
    internal const val REFUSED = "refused"

    const val ERR_TIMEOUT = "timeout"
    const val ERR_READBACK_MISMATCH = "readback_mismatch"
    internal const val ERR_NO_SU = "no_su"
    internal const val ERR_SHELL_DEAD = "shell_dead"

    private val TEMPORARY_ERRORS = setOf(ERR_TIMEOUT, ERR_NO_SU, ERR_SHELL_DEAD, "node_missing", "node_unreadable", "storage_changed")
    private val TEMPORARY_TEXTS = listOf("resource busy", "broken pipe", "stream closed")

    /**
     * Завадило щось тимчасове: зник root, не відповіла оболонка, вузол зайнятий чи його ще немає. Про саме значення це
     * нічого не каже, тож вибір користувача через таку помилку забувати не можна. Так само, коли не вдалося з'ясувати, на
     * якому диску лежить /data.
     */
    internal fun isTemporary(error: String): Boolean {
        val reason = error.removePrefix("rollback_failed: ").lowercase()
        return reason in TEMPORARY_ERRORS || TEMPORARY_TEXTS.any { it in reason }
    }

    private fun <K, V> cachePut(map: ConcurrentHashMap<K, V>, key: K, value: V) {
        if (map.size >= CACHE_LIMIT) map.clear()
        map[key] = value
    }

    /** Отримує вузол і його поточне значення перед кожною зміною. */
    @Volatile
    var beforeWrite: ((path: String, current: String) -> Unit)? = null

    /**
     * Отримує значення вузла перед кожною зміною. У межі частоти є ще й край таблиці ядра: саму межу
     * могло тимчасово змінити щось інше.
     */
    @Volatile
    var onChange: ((path: String, current: String, edge: String?) -> Unit)? = null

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

    /** У тестах вимикається, щоб замість підставлених вузлів не прочитати вузли комп'ютера, на якому вони запущені. */
    @Volatile
    internal var readsDirectly = true
        private set

    /**
     * Root від Shizuku чи Sui, запущеної з root: su застосункові тоді можуть і не дозволити. Відповідає null, коли її немає.
     * Постійної сесії там немає, тож su пробуємо першим.
     */
    @Volatile
    internal var shizukuRoot: ((command: String, timeoutSec: Long) -> CmdResult?)? = null

    /** Відповіді йдуть через [com.craftforge.app.shell.ShellService], а він довгі обрізає з кінця. */
    internal val isRootFromShizuku: Boolean get() = cachedSu == SHIZUKU

    /** Підставляється замість шляху до su. */
    internal const val SHIZUKU = "shizuku"

    /**
     * Shizuku з'явилася вже після того, як su відмовив. Сам su вдруге не питаємо. Викликати поза головним потоком.
     *
     * @return true, якщо тепер root дає саме вона.
     */
    fun adoptShizukuRoot(): Boolean = synchronized(suLock) {
        if (cachedSu == null && lastSuFailureNanos != null && testSu(SHIZUKU).ok) useSu(SHIZUKU)
        cachedSu == SHIZUKU
    }

    /** Shizuku зупинилася: інакше до наступної команди застосунок вважав би, що root досі є. */
    internal fun forgetShizukuRoot() = synchronized(suLock) { if (cachedSu == SHIZUKU) loseRoot("$SHIZUKU: stopped") }

    private fun useSu(path: String) {
        cachedSu = path
        lastSuFailureNanos = null
        suFailures = emptyList()
        // До отримання root недоступні вузли могли закешуватись як відсутні.
        clearNodeCaches()
        Log.i(TAG, "resolveSu: using $path")
    }

    internal fun resetForTests(candidates: List<String>, readsDirectly: Boolean = true) {
        this.readsDirectly = readsDirectly
        synchronized(shellLock) {
            shell?.close()
            shell = null
            persistentShellUnsupported = false
            hasShellStalled = false
        }
        cachedSu = null
        lastSuFailureNanos = null
        suCandidates = candidates
        shizukuRoot = null
        clearNodeCaches()
    }

    private fun shQuote(s: String): String = "'" + s.replace("'", "'\\''") + "'"

    fun shellQuote(s: String): String = shQuote(s)

    /**
     * Потоки вичитуються паралельно з очікуванням: інакше процес із виводом, більшим за буфер
     * каналу (~64 КБ), блокується назавжди, а виклик завершується хибним тайм-аутом.
     */
    private fun runProcess(cmd: List<String>, timeoutSec: Long = 12): CmdResult {
        if (cmd.first() == SHIZUKU) return shizukuRoot?.invoke(cmd.last(), timeoutSec) ?: CmdResult(-1, "", ERR_NO_SU, used = SHIZUKU)
        return try {
            val p = ProcessBuilder(cmd).start()
            runCatching { p.outputStream.close() }
            val out = drain(p.inputStream)
            val err = drain(p.errorStream)

            if (!p.waitFor(timeoutSec, TimeUnit.SECONDS)) {
                p.destroyForcibly()
                return CmdResult(-1, "", ERR_TIMEOUT, used = cmd.firstOrNull())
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

    private fun testSu(suPath: String): CmdResult {
        val r = runProcess(listOf(suPath, "-c", "id -u"), SU_PROMPT_TIMEOUT_SEC)
        val ok = r.ok && r.out.trim() == "0"
        Log.d(TAG, "testSu: $suPath -> ok=$ok code=${r.code} out='${r.out}' err='${r.err}'")
        return if (r.ok && !ok) r.copy(code = -1) else r
    }

    /** Чи реально надано root (а не лише знайдено файл su). Може показати запит root-менеджера. */
    fun hasRoot(retryNow: Boolean = false): Boolean = resolveSu(retryNow) != null

    /** Відомий результат останньої перевірки; null, якщо її ще не було або вона триває. Не блокує. */
    val rootState: Boolean?
        get() = if (cachedSu != null) true else if (lastSuFailureNanos != null) false else null

    /**
     * @param retryNow користувач просить перевірити ще раз, тож паузу після відмови пропускаємо. Відмова,
     * отримана вже під час очікування цього виклику, рахується відповіддю: другий запит не показуємо.
     */
    fun resolveSu(retryNow: Boolean = false): String? {
        val askedAt = System.nanoTime()
        return synchronized(suLock) { findSu(askedAt, retryNow) }
    }

    private fun findSu(askedAt: Long, retryNow: Boolean): String? {
        cachedSu?.let { return it }
        lastSuFailureNanos?.let { failedAt ->
            if (if (retryNow) failedAt - askedAt >= 0 else System.nanoTime() - failedAt < SU_RETRY_NANOS) return null
        }

        val failures = mutableListOf<String>()
        for (candidate in suCandidates) {
            val result = testSu(candidate)
            if (!result.ok) failures += "$candidate: ${describe(result)}"
            // Запит без відповіді: інші шляхи ведуть до того самого менеджера і чекали б іще стільки ж.
            if (result.err == ERR_TIMEOUT) break
            if (result.ok) {
                useSu(candidate)
                return candidate
            }
        }
        if (shizukuRoot != null && testSu(SHIZUKU).ok) {
            useSu(SHIZUKU)
            return SHIZUKU
        }

        suFailures = failures
        lastSuFailureNanos = System.nanoTime()
        Log.w(TAG, "resolveSu: no working su found")
        return null
    }

    /** KernelSU та APatch ховають su від застосунків без дозволу, тож «не знайдено» ще не означає, що root немає. */
    private fun describe(result: CmdResult): String = when {
        result.err == ERR_TIMEOUT -> NO_ANSWER
        Regex("error[=:] ?2\\b").containsMatchIn(result.err) -> "not found"
        Regex("error[=:] ?13\\b").containsMatchIn(result.err) -> "not allowed to run"
        else -> "$REFUSED, " + (result.err.ifBlank { result.out }.lineSequence().first().take(120).ifBlank { "code ${result.code}" })
    }

    /** Повертає робочу постійну оболонку або null, якщо менеджер root її не підтримує. */
    private fun obtainShell(su: String): RootShell? = synchronized(shellLock) {
        if (su == SHIZUKU) return null
        if (persistentShellUnsupported) return null
        shell?.takeIf { it.isAlive }?.let { return it }
        shell?.close()
        shell = null
        val fresh = runCatching { RootShell(listOf(su)) }.getOrNull() ?: return null
        val probe = fresh.exec("id -u", timeoutSec = 12)
        if (probe.ok && probe.out == "0") return fresh.also { shell = it }
        fresh.close()
        // Або менеджер не вміє тримати сесію, або доступ уже відкликано.
        val single = testSu(su)
        if (single.ok) {
            Log.w(TAG, "obtainShell: persistent shell unavailable (${probe.err}), using one-shot su")
            // Одразу після завантаження могла просто забаритися система. Без сесії кожне читання — новий процес su,
            // тож відмовлятися від неї до кінця роботи варто лише тоді, коли це повторилося.
            persistentShellUnsupported = probe.err != ERR_TIMEOUT || hasShellStalled
            hasShellStalled = true
        } else {
            loseRoot("$su: ${describe(single)}")
        }
        null
    }

    /** Доступ відкликали, поки застосунок працював: інакше він вважав би, що root досі є. */
    private fun loseRoot(reason: String) {
        Log.w(TAG, "Root access is lost: $reason")
        suFailures = listOf(reason)
        lastSuFailureNanos = System.nanoTime()
        cachedSu = null
        // Доступ може повернутися вже від іншого менеджера чи його нової версії, тож висновки про сесію застаріли.
        synchronized(shellLock) {
            persistentShellUnsupported = false
            hasShellStalled = false
        }
        clearNodeCaches()
    }

    fun execRoot(cmd: String, timeoutSec: Long = 12): CmdResult = NodeLoads.answer(cmd) { execLive(cmd, timeoutSec) }

    /** Відповіді на кілька команд читання одним або кількома запитами. Тих, що не встигли відповісти, тут немає. */
    internal fun execBatch(commands: List<String>): Map<String, CmdResult> {
        val groups = mutableListOf<MutableList<String>>()
        var size = 0
        for (command in commands) {
            if (groups.isEmpty() || size + command.length > NodeLoads.MAX_BATCH_CHARS) {
                groups += mutableListOf<String>()
                size = 0
            }
            groups.last() += command
            size += command.length + BATCH_OVERHEAD
        }
        return groups.fold(emptyMap()) { found, group ->
            val mark = NodeLoads.newMark()
            val result = execLive(NodeLoads.batchScript(group, mark), BATCH_TIMEOUT_SEC)
            if (result.ok) found + NodeLoads.parseBatch(group, mark, result.out) else found
        }
    }

    private const val BATCH_OVERHEAD = 120
    private const val BATCH_TIMEOUT_SEC = 12L

    private fun execLive(cmd: String, timeoutSec: Long): CmdResult {
        val su = resolveSu()
            ?: return CmdResult(-1, "", "no_su", used = null)

        val r = obtainShell(su)?.exec(cmd, timeoutSec) ?: run {
            if (cachedSu == null) return CmdResult(-1, "", "no_su", used = null)
            runProcess(listOf(su, "-c", cmd), timeoutSec).also { if (it.isNotStarted) loseRoot("$su: ${describe(it)}") }
        }
        if (!r.ok) {
            Log.w(TAG, "execRoot FAIL code=${r.code} used=${r.used} err=${r.err.take(512)}")
        }
        return r
    }

    /** Без root: лише те, що система дозволяє звичайному застосунку. */
    fun execPlain(cmd: String, timeoutSec: Long): CmdResult = runProcess(listOf("sh", "-c", cmd), timeoutSec)

    /** Окремий процес для довгих операцій (swapoff, mkswap), щоб вони не блокували спільну сесію. */
    fun execRootIsolated(cmd: String, timeoutSec: Long): CmdResult {
        val su = resolveSu() ?: return CmdResult(-1, "", "no_su", used = null)
        // Довгі операції змінюють ядро й самі: наприклад, перебудова ZRAM.
        NodeLoads.forget()
        return runProcess(listOf(su, "-c", cmd), timeoutSec).also {
            NodeLoads.forget()
            if (!it.ok) Log.w(TAG, "isolated code=${it.code} err=${it.err.take(512)}")
            if (it.isNotStarted) loseRoot("$su: ${describe(it)}")
        }
    }

    /** Самого `su` більше немає чи його заборонено запускати: KernelSU так ховає його після відкликання. */
    private val CmdResult.isNotStarted: Boolean get() = code == -1 && (err == ERR_NO_SU || Regex("error[=:] ?(2|13)\\b").containsMatchIn(err))

    /**
     * Запускає скрипт, що переживе застосунок. Android заморожує й завершує всю групу процесів
     * застосунку, тому скрипт спершу з неї виходить.
     */
    fun execDetached(script: String, prepare: String = "true", root: String = ""): CmdResult {
        val leave = "for g in $CGROUPS; do [ -e ${shQuote(root)}\"\$g\" ] && echo \$\$ > ${shQuote(root)}\"\$g\"; done\n"
        // Відповідь дає саме дочірній sh. Закриває канал до тривалого очікування.
        val child = leave + "echo ready; exec >/dev/null\n" + script
        return execRoot("($prepare) && command -v setsid >/dev/null && " +
            "ready=\$(setsid sh -c ${shQuote(child)} </dev/null 2>/dev/null &) && [ \"\$ready\" = ready ]")
    }

    private const val CGROUPS = "/sys/fs/cgroup/cgroup.procs /acct/cgroup.procs"

    /**
     * KernelSU запускає root у групах самого застосунку: згорнутий, він дістав би лише повільні ядра або й зовсім
     * зупинився б. Magisk робить це в групах свого процесу, і там це нічого не змінює.
     */
    internal const val LEAVE_CGROUPS =
        "for g in $CGROUPS /dev/cpuset/cgroup.procs /dev/cpuctl/cgroup.procs /dev/stune/cgroup.procs; do [ -e \"\$g\" ] && echo \$\$ > \"\$g\"; done 2>/dev/null; "

    fun clearNodeCaches() {
        NodeLoads.forget()
        existsCache.clear()
        writableCache.clear()
        acceptsCache.clear()
        readCache.clear()
    }

    fun invalidateNodeCache(path: String?) {
        if (path.isNullOrBlank()) return
        existsCache.remove(path)
        writableCache.remove(path)
        acceptsCache.remove(path)
        readCache.remove(path)
    }

    fun nodeExists(path: String, forceRefresh: Boolean = false): Boolean {
        if (!forceRefresh) {
            existsCache[path]?.let { return it }
        }

        val direct = readsDirectly && runCatching { File(path).exists() }.getOrDefault(false)
        if (direct) {
            cachePut(existsCache, path, true)
            return true
        }

        val r = execRoot(existsCommand(path))
        val ok = r.ok && r.out == "1"
        // Невдала перевірка (немає root, тайм-аут) не означає, що вузла не існує.
        if (r.ok && !NodeLoads.isStale) cachePut(existsCache, path, ok)
        return ok
    }

    fun nodeWritable(path: String, forceRefresh: Boolean = false): Boolean = nodeWritableOrNull(path, forceRefresh) == true

    /** null — перевірити не вдалося (немає root, оболонка не відповіла), тож висновків робити не можна. */
    internal fun nodeWritableOrNull(path: String, forceRefresh: Boolean = false): Boolean? {
        if (!forceRefresh) {
            writableCache[path]?.let { return it }
        }

        // Для root `[ -w ]` істинне завжди, а sysfs однаково відхилить запис, якщо в режимі файлу немає
        // жодного біта запису. Тому дивимося й на самі біти.
        val r = execRoot(writableCommand(path))
        if (!r.ok) return null
        val ok = r.out == "1"
        if (NodeLoads.isStale) return ok
        if (ok) cachePut(existsCache, path, true)
        cachePut(writableCache, path, ok)
        return ok
    }

    /**
     * Чи приймає вузол запис насправді: деякі ядра відхиляють його попри дозволи файлу. Пишемо те саме
     * значення, що вже стоїть, тож налаштування не змінюється.
     */
    fun nodeAcceptsWrites(path: String): Boolean {
        if (acceptsCache[path] == true) return true
        val quoted = shQuote(path)
        // Це запис, хоч і того самого значення: повторювати його з пам'яті чи в пакеті не можна.
        val ok = execLive("v=\$(cat $quoted) && [ -n \"\$v\" ] && printf %s \"\$v\" > $quoted", 12).ok
        if (ok) cachePut(acceptsCache, path, true)
        return ok
    }

    fun readNode(path: String, forceRefresh: Boolean = false): String? {
        if (!forceRefresh) {
            readCache[path]?.let { if (System.nanoTime() - it.atNanos < READ_TTL_NANOS) return it.value }
        }
        if (!nodeExists(path, forceRefresh = forceRefresh && existsCache[path] == false)) return null

        // mem_limit can be write-only. mm_stat exposes its effective byte value.
        if (path.endsWith("/mem_limit") && "/block/zram" in path) {
            readNode(path.substringBeforeLast('/') + "/mm_stat", forceRefresh)
                ?.let(NodeValues::options)?.getOrNull(3)?.toLongOrNull()?.let { return it.toString() }
        }
        val value = (runCatching {
            val file = File(path)
            if (readsDirectly && file.canRead()) file.readText().trim().ifEmpty { null } else null
        }.getOrNull() ?: execRoot(readCommand(path)).let { r -> if (r.ok) r.out.ifEmpty { null } else null })
            ?.let { NodeValues.withoutJournal(path, it) }

        if (!NodeLoads.isStale) cachePut(readCache, path, CachedRead(value, System.nanoTime()))
        return value
    }

    private fun existsCommand(path: String) = "[ -e ${shQuote(path)} ] && echo 1 || echo 0"

    private fun writableCommand(path: String): String {
        val quoted = shQuote(path)
        return "[ -w $quoted ] && case \"\$(stat -L -c %A $quoted)\" in ??w*|?????w*|????????w*) echo 1;; *) echo 0;; esac || echo 0"
    }

    private fun readCommand(path: String) = "cat ${shQuote(path)}"

    /** Усе, що екрани питають про вузол: чи він є, чи приймає запис і що в ньому. */
    internal fun nodeCommands(path: String) = listOf(existsCommand(path), writableCommand(path), readCommand(path))

    /** Свіжі значення багатьох вузлів одним викликом root; відсутніх у відповіді немає. */
    fun readNodes(paths: List<String>): Map<String, String> {
        if (paths.isEmpty()) return emptyMap()
        val out = execRoot(
            paths.withIndex().joinToString("\n") { (index, path) ->
                "[ -e ${shQuote(path)} ] && { echo; echo '$NODE_MARK$index'; cat ${shQuote(path)} 2>/dev/null; }"
            } + "\ntrue"
        ).takeIf { it.ok }?.out ?: return emptyMap()
        return out.split(NODE_MARK).drop(1).mapNotNull { chunk ->
            val path = chunk.substringBefore('\n').trim().toIntOrNull()?.let(paths::getOrNull)
            val value = chunk.substringAfter('\n', "").trim()
            if (path != null && value.isNotEmpty()) path to NodeValues.withoutJournal(path, value) else null
        }.toMap().toMutableMap().also { values ->
            paths.filter { it.endsWith("/mem_limit") && "/block/zram" in it }.forEach { path ->
                readNode(path, true)?.let { values[path] = it }
            }
        }
    }

    /** Поки діє сильніший рівень підсилення, ядра Qualcomm показують саме його; 0 скидає всі попередні. */
    internal fun writeCommand(path: String, value: String): String {
        // Old trial journals can still contain thermal switch changes.
        if (CpuTweak.THERMAL.nodes.any { path.endsWith(it) }) return "false"
        val reset = if (path.endsWith("/sched_boost") && value != "0") "printf %s 0 > ${shQuote(path)} && " else ""
        // PPM першим: інакше він одразу переписав би межу попередньою. На оновлення йому потрібна мить.
        val ppm = PpmLimits.command(path, value)?.let { "$it; sleep 0.1; " }.orEmpty()
        return "$ppm${reset}printf %s ${shQuote(value)} > ${shQuote(path)}"
    }

    /**
     * Записує значення й перевіряє, що ядро його прийняло. Успіх визначає [NodeValues.matches],
     * бо більшість вузлів повертають значення в іншому форматі.
     */
    fun writeNode(
        path: String,
        value: String,
        verify: Boolean = true,
        timeoutSec: Long = 12,
        skipIfSame: Boolean = true
    ): CmdResult {
        if (CpuTweak.THERMAL.nodes.any { path.endsWith(it) }) return CmdResult(-1, "", "thermal_protected", used = path)
        if ("/sys/block/" in path && "/queue/" in path && !DataDisk.ownsQueue(path)) {
            return CmdResult(-1, "", "storage_changed", used = path)
        }
        if (!nodeExists(path, forceRefresh = true)) {
            return CmdResult(-1, "", "node_missing", used = path)
        }
        val target = value.trim()
        if (verify) {
            val before = readNode(path, forceRefresh = true)
            if (before == null) return CmdResult(-1, "", "node_unreadable", used = path)
            if (skipIfSame && NodeValues.matches(target, before)) {
                return CmdResult(0, before, "noop_same_value", used = path)
            }
            beforeWrite?.invoke(path, before)
            onChange?.invoke(path, before, null)
        }

        NodeLoads.forget()
        val write = execRoot(writeCommand(path, target), timeoutSec)
        NodeLoads.forget()
        readCache.remove(path)
        if (!verify) return write

        val after = readNode(path, forceRefresh = true)
        return if (write.ok && NodeValues.matches(target, after)) {
            CmdResult(0, after.orEmpty(), write.err, used = path)
        } else {
            CmdResult(
                code = if (write.code != 0) write.code else -1,
                out = after.orEmpty(),
                err = write.err.ifBlank { if (write.ok) ERR_READBACK_MISMATCH else "write_failed" },
                used = path
            )
        }
    }

    /**
     * Записує межу частоти. Вузол показує не наше значення, а підсумкове, з урахуванням меж від теплового
     * захисту, тому «прийнято, але зараз діє жорсткіша межа» — це не відмова. З тієї ж причини запис не
     * пропускається, коли значення збігається: збіг міг дати саме тепловий захист.
     *
     * @param available частоти з таблиці ядра. Початковою межею вважаємо край таблиці, а не прочитане
     * значення: під час запису його могли тимчасово змінити тепловий захист чи підсилення від дотику.
     */
    fun writeFrequency(write: FreqWrite, minPath: String, maxPath: String, available: List<Long>): CmdResult {
        val path = if (write.isMax) maxPath else minPath
        val stock = if (write.isMax) available.maxOrNull() else available.minOrNull()
        if (stock != null && nodeExists(path)) {
            beforeWrite?.invoke(path, stock.toString())
            onChange?.let { it(path, readNode(path, forceRefresh = true) ?: stock.toString(), stock.toString()) }
        }
        val result = writeNode(path, write.value.toString(), skipIfSame = false)
        if (result.err != ERR_READBACK_MISMATCH) return result
        val actual = result.out.toLongOrNull() ?: return result
        val otherLimit = readNode(if (write.isMax) minPath else maxPath, forceRefresh = true)?.toLongOrNull() ?: 0L
        return if (FrequencyLimits.isHeldBySystem(write, actual, otherLimit)) {
            result.copy(code = 0, err = "", limited = true)
        } else {
            result
        }
    }

    /** Один план для CPU та GPU. Після відмови не виконуємо залежні записи. */
    internal fun writeFrequencyPlan(
        writes: List<FreqWrite>, minPath: String, maxPath: String, available: List<Long>,
        currentMin: Long, currentMax: Long
    ): List<CmdResult> {
        if (writes.isEmpty()) return emptyList()
        fun path(write: FreqWrite) = if (write.isMax) maxPath else minPath
        if (minPath == maxPath || currentMin < 0 || currentMax < 0 || writes.any { it.value <= 0 }) {
            return listOf(CmdResult(-1, "", "invalid_frequency", used = path(writes.first())))
        }
        val results = mutableListOf<CmdResult>()
        for ((index, write) in writes.withIndex()) {
            val result = writeFrequency(write, minPath, maxPath, available)
            results += result
            if (result.ok) continue

            // Повертаємо межі у зворотному порядку. Не перезаписуємо пізнішу зміну іншої служби.
            var restored = true
            for (i in index downTo 0) {
                val node = path(writes[i])
                val original = if (writes[i].isMax) currentMax else currentMin
                val now = readNode(node, forceRefresh = true)?.toLongOrNull()
                // У PPM могла лишитися нова межа, навіть якщо сам вузол її не показує.
                if (now == original && !results[i].limited && !PpmLimits.controls(node)) continue
                if (now == null || now != results[i].out.toLongOrNull() ||
                    !writeNode(node, original.toString(), skipIfSame = false).ok) restored = false
            }
            if (!restored) results[index] = result.copy(err = "rollback_failed: ${result.err}")
            break
        }
        return results
    }

    /** Записує кілька вузлів одного твіка. Якщо один відмовив, повертає всім попередні значення. */
    fun writeGroup(writes: List<Pair<String, String>>): List<CmdResult> {
        val touched = mutableListOf<Pair<String, String>>()
        val results = mutableListOf<CmdResult>()
        val validated = writes.map { (path, raw) ->
            // Перевірка спирається на сусідні вузли. Якщо якийсь не прочитався, саме значення може бути й придатним.
            var isUnknown = false
            val value = KernelValidation.target(path, raw) { node -> readNode(node, forceRefresh = true).also { if (it == null) isUnknown = true } }
                ?: return listOf(CmdResult(-1, "", if (isUnknown) "node_unreadable" else "EINVAL", used = path))
            path to value
        }
        for ((path, value) in validated) {
            val before = readNode(path, forceRefresh = true)
            val result = if (before == null) {
                CmdResult(-1, "", "node_unreadable", used = path)
            } else {
                touched += path to NodeValues.selected(before)
                writeNode(path, value)
            }
            results += result
            if (!result.ok) {
                val restored = touched.asReversed().map { (node, original) -> writeNode(node, original) }
                if (restored.any { !it.ok }) {
                    val failure = results.last()
                    results[results.lastIndex] = failure.copy(err = "rollback_failed: ${failure.err}")
                }
                break
            }
        }
        return results
    }

}
