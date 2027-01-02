package com.craftforge.app.util

import android.os.Process
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

enum class ZramApplyStage {
    PREPARING,
    SWAPOFF,
    RESETTING,
    SETTING_ALGO,
    RESTORING_SIZE,
    REENABLING_SWAP,
    VERIFYING,
    DONE
}

/** Доступ до ядра, відокремлений від логіки, щоб сценарії збоїв можна було тестувати. */
interface ZramBackend {
    fun exists(path: String): Boolean
    fun read(path: String): String?
    fun write(path: String, value: String): RootManager.CmdResult
    fun exec(cmd: String, timeoutSec: Long): RootManager.CmdResult
    fun swapOff(device: String, timeoutSec: Long) = exec("swapoff ${RootManager.shellQuote(device)}", timeoutSec)

    /** Швидко повертає сторінки в пам'ять ще до swapoff. Лише допомога: що не вдалося, забере swapoff. */
    fun readBack(timeoutSec: Long) = Unit

    /** Закриває застосунки, які система тримає лише про запас. */
    fun closeCached() = Unit
    fun setupRunning(): Boolean = false

    /**
     * Запускає окремий процес root, який сам увімкне swap, якщо застосунок зникне посеред операції:
     * swapoff забирає пам'ять, і саме тоді система найімовірніше його завершить чи заморозить.
     */
    fun startGuard(recovery: String, name: String, resume: String): Boolean = true
    fun guardArmed(): Boolean = true
    fun prepareReset(): Boolean = true
    fun pageSize(): Long = 4096L

    /** Вміст `recomp_algorithm`; порожній, якщо вузла немає, і null, якщо прочитати не вдалося. */
    fun readRecompression(sys: String): String? = "$sys/recomp_algorithm".let { if (exists(it)) read(it) else "" }
    fun stopGuard() = Unit
}

private object RootZramBackend : ZramBackend {
    override fun exists(path: String) = RootManager.nodeExists(path)
    override fun read(path: String) = RootManager.readNode(path, forceRefresh = true)
    override fun write(path: String, value: String) = RootManager.writeNode(path, value, verify = false)

    /**
     * Час обмежує сама root-команда: якщо вбити лише клієнт `su`, swapoff працював би далі сам і
     * вимкнув би swap уже після того, як ми визнали операцію невдалою.
     */
    override fun exec(cmd: String, timeoutSec: Long) = RootManager.execRootIsolated(
        "command -v timeout >/dev/null 2>&1 && timeout $timeoutSec $cmd",
        timeoutSec + CLIENT_MARGIN_SEC
    )

    // The watchdog can recover only after this shell has confirmed the same active device.
    override fun swapOff(device: String, timeoutSec: Long): RootManager.CmdResult {
        val pattern = RootManager.shellQuote("^$device[[:space:]]")
        return RootManager.execRootIsolated(
            RootManager.LEAVE_CGROUPS + "renice -n -10 \$\$ >/dev/null 2>&1; grep -Eq $pattern /proc/swaps && cat $GUARD_TOKEN > $GUARD_TOKEN.armed && " +
                "timeout $timeoutSec swapoff ${RootManager.shellQuote(device)}",
            timeoutSec + CLIENT_MARGIN_SEC
        )
    }

    override fun readBack(timeoutSec: Long) {
        if (!SwapReader.isWorthIt(System.getProperty("os.version"))) return
        val apk = SwapReader.apk ?: return
        RootManager.execRootIsolated(RootManager.LEAVE_CGROUPS + SwapReader.command(apk, pageSize(), timeoutSec), timeoutSec + CLIENT_MARGIN_SEC)
    }

    override fun setupRunning() = Mmd.setupRunning()

    override fun closeCached() {
        RootManager.execRootIsolated("timeout 10 am kill-all", 10 + CLIENT_MARGIN_SEC)
    }

    // An empty recompression list is valid. A failed read is not evidence of an empty list.
    override fun readRecompression(sys: String): String? {
        val node = RootManager.shellQuote("$sys/recomp_algorithm")
        return RootManager.execRoot("if [ -e $node ]; then cat $node; fi").takeIf { it.ok }?.out
    }

    override fun pageSize() = android.system.Os.sysconf(android.system.OsConstants._SC_PAGESIZE)

    override fun startGuard(recovery: String, name: String, resume: String): Boolean {
        val id = System.nanoTime().toString()
        return RootManager.execDetached(
            ZramManager.guardScript(GUARD_TOKEN, id, Process.myPid(), recovery, name = name, resume = resume),
            prepare = ZramManager.guardPrepare(GUARD_TOKEN, id)
        ).ok
    }

    override fun guardArmed() = RootManager.execRoot(
        "test -s $GUARD_TOKEN && test \"\$(cat $GUARD_TOKEN.armed)\" = \"\$(cat $GUARD_TOKEN)\""
    ).ok

    override fun prepareReset() = RootManager.execRoot("cat $GUARD_TOKEN.armed > $GUARD_TOKEN.reset").ok

    override fun stopGuard() {
        RootManager.execRoot("rm -f $GUARD_TOKEN $GUARD_TOKEN.armed $GUARD_TOKEN.reset")
    }

    private const val CLIENT_MARGIN_SEC = 5L

    /** У пам'яті, тож після перезавантаження нічого не лишиться. */
    private const val GUARD_TOKEN = "/dev/.craftforge-zram"
}

/**
 * Що змінити в ZRAM; null — лишити, як є.
 *
 * @param secondary алгоритм повторного стиснення. Сам нічого не стискає: ядро лише дозволяє [ZramManager.recompress].
 * @param dedup зберігати однакові сторінки один раз; так уміють лише ядра Snapdragon 4.x.
 */
data class ZramChoice(val algorithm: String? = null, val sizeBytes: Long? = null, val secondary: String? = null, val dedup: Boolean? = null) {
    val isEmpty get() = algorithm == null && sizeBytes == null && secondary == null && dedup == null

    override fun toString() = listOfNotNull(
        algorithm, sizeBytes?.let { "$it bytes" }, secondary?.let { "recompression $it" }, dedup?.let { "dedup ${if (it) 1 else 0}" }
    ).joinToString()
}

/** @param savedKb на скільки поменшала пам'ять, яку займає ZRAM. */
data class ZramRecompression(val savedKb: Long, val error: String? = null)

class ZramManager internal constructor(
    private val backend: ZramBackend,
    private val swapOffPollMs: Long = 1_000L,
    /** Для звіту: повідомлення на екрані зникає, а без запису не видно, що завадило чи що тривало довго. */
    private val onLog: (String) -> Unit = {},
    /** Отримує попередній алгоритм безпосередньо перед зміною: після неї процес може вже не дожити до запису. */
    private val onChanged: (String, String) -> Unit = { _, _ -> }
) {

    /** Перебудовуємо лише активний swap, не довільний блочний пристрій. */
    suspend fun applyCompressionAlgorithm(
        algorithm: String,
        onProgress: suspend (ZramApplyStage, Int) -> Unit = { _, _ -> }
    ): RootManager.CmdResult = rebuild(algorithm, onProgress = onProgress)

    suspend fun apply(choice: ZramChoice, onProgress: suspend (ZramApplyStage, Int) -> Unit = { _, _ -> }): RootManager.CmdResult =
        rebuild(choice.algorithm, choice.sizeBytes, null, choice.secondary, choice.dedup, onProgress)

    /**
     * Перестискає вже витіснені сторінки сильнішим алгоритмом. Swap при цьому працює далі, а сторінка, яка
     * меншою не стала, лишається як була. Команда чекає, доки ядро обійде весь пристрій.
     */
    suspend fun recompress(): ZramRecompression = withContext(Dispatchers.IO + NonCancellable) {
        operationLock.withLock {
            try {
                recompressLocked()
            } catch (e: Exception) {
                ZramRecompression(0, e.message ?: "zram_exception")
            }
        }.also { result ->
            runCatching { onLog(result.error?.let { "recompression refused: $it" } ?: "recompression saved ${result.savedKb} kB") }
        }
    }

    private fun recompressLocked(): ZramRecompression {
        val swap = active(backend.read(SWAPS_PATH)) ?: return ZramRecompression(0, "no_unique_active_zram")
        val sys = "/sys/block/${swap.name}"
        if (backend.setupRunning()) return ZramRecompression(0, "mmd_setup_running")
        val algorithm = recompressionAlgorithm(backend.read("$sys/comp_algorithm"), backend.readRecompression(sys))
            ?: return ZramRecompression(0, REASON_NO_RECOMPRESSION)
        val before = poolKb(sys)
        val written = backend.exec("sh -c ${RootManager.shellQuote("echo algo=$algorithm > $sys/recompress")}", RECOMPRESS_TIMEOUT_SEC)
        if (!written.ok) return ZramRecompression(0, written.err.ifBlank { "recompress_failed" })
        // Звільнене місце розкидане по блоках: доки їх не ущільнено, системі воно не повертається.
        if (backend.exists("$sys/compact")) backend.exec("sh -c ${RootManager.shellQuote("echo 1 > $sys/compact")}", SHORT_TIMEOUT_SEC)
        return ZramRecompression((before - poolKb(sys)).coerceAtLeast(0))
    }

    /** @param algorithm null — лишити теперішній. */
    internal suspend fun rebuild(
        algorithm: String?, requestedBytes: Long? = null, expectedPath: String? = null, recompression: String? = null, dedup: Boolean? = null,
        onProgress: suspend (ZramApplyStage, Int) -> Unit = { _, _ -> }
    ): RootManager.CmdResult = withContext(Dispatchers.IO + NonCancellable) {
        try {
            rebuildLocked(algorithm, requestedBytes, expectedPath, recompression, dedup, onProgress)
        } catch (e: Exception) {
            failure(e.message ?: "zram_exception")
        }.also { if (!it.ok) runCatching { onLog(describe(ZramChoice(algorithm, requestedBytes, recompression, dedup), it.err)) } }
    }

    private suspend fun rebuildLocked(
        algorithm: String?, requestedBytes: Long?, expectedPath: String?, recompression: String?, dedup: Boolean?,
        onProgress: suspend (ZramApplyStage, Int) -> Unit
    ): RootManager.CmdResult =
        operationLock.withLock {
            val swap = active(backend.read(SWAPS_PATH)) ?: return@withLock failure("no_unique_active_zram")
            val sys = "/sys/block/${swap.name}"
            if (expectedPath != null && expectedPath != "$sys/comp_algorithm") return@withLock failure("zram_device_changed")
            val quoted = RootManager.shellQuote(swap.path)
            if (!backend.exists(swap.path)) return@withLock failure("zram_device_missing")
            val raw = backend.read("$sys/comp_algorithm") ?: return@withLock failure("comp_algorithm_unavailable")
            val before = parseCurrentAlgorithm(raw)
            val target = algorithm?.trim() ?: before
            if (!ALGORITHM.matches(before) || !ALGORITHM.matches(target) || target !in NodeValues.options(raw))
                return@withLock failure("algorithm_not_supported")
            val size = backend.read("$sys/disksize")?.trim()?.toLongOrNull()?.takeIf { it > 0 }
                ?: return@withLock failure("disksize_unavailable")
            val bytes = if (requestedBytes == null) size else alignSize(requestedBytes, backend.pageSize())
                ?: return@withLock failure("invalid_disksize")
            // Від 6.2 reset стирає й алгоритми повторного стиснення, тож їх теж треба повернути.
            val secondary = parseRecompression(backend.readRecompression(sys))
            val isSecondarySet = recompression == null || secondary?.let(::lastOf) == recompression
            if (!isSecondarySet && secondary != null &&
                (recompression !in NodeValues.options(raw) || !backend.exists("$sys/recomp_algorithm"))
            ) return@withLock failure(REASON_RECOMPRESSION_UNSUPPORTED)
            // Перемкнути можна лише порожній пристрій, тож і тут потрібна перебудова. reset цього вибору не стирає.
            fun currentDedup() = NodeValues.toBooleanOrNull(if (backend.exists("$sys/use_dedup")) backend.read("$sys/use_dedup") else null)
            val oldDedup = if (dedup == null) null else currentDedup() ?: return@withLock failure(REASON_DEDUP_UNSUPPORTED)
            if (target == before && size == bytes && isSecondarySet && dedup == oldDedup) {
                return@withLock RootManager.CmdResult(0, before, "noop_same_value", used = "$sys/comp_algorithm")
            }
            if (bytes != size) {
                val total = readMemoryKb("MemTotal")?.takeIf { it > 0 } ?: return@withLock failure("memory_unavailable")
                if (!isReasonable(bytes, total)) return@withLock failure("invalid_disksize")
            }
            if (backend.setupRunning()) return@withLock failure("mmd_setup_running")
            suspend fun progress(stage: ZramApplyStage, percent: Int) {
                try { onProgress(stage, percent) } catch (_: Exception) { /* UI не перериває відновлення. */ }
            }
            progress(ZramApplyStage.PREPARING, 10)
            if (secondary == null) return@withLock failure("zram_config_protected")
            // Замінюємо той, яким стискатиме [recompress]; решту, яку задав виробник, лишаємо.
            val order = secondary.keys.maxOrNull() ?: FIRST_SECONDARY
            val wantedSecondary = if (isSecondarySet || recompression == null) secondary else secondary + (order to recompression)
            val backing = backend.read("$sys/backing_dev")?.trim()
            if (backing.isNullOrBlank() && backend.exists("$sys/backing_dev")) return@withLock failure("backing_dev_unreadable")
            val device = backing?.takeUnless { it.isBlank() || it == "none" }
            val streams = backend.read("$sys/max_comp_streams")?.trim()?.toIntOrNull()?.takeIf { it > 0 }
            if (streams == null && backend.exists("$sys/max_comp_streams")) return@withLock failure("streams_unreadable")
            fun limit() = backend.read("$sys/mem_limit")?.let(NodeValues::bytes)
                ?: backend.read("$sys/mm_stat")?.let(NodeValues::options)?.getOrNull(3)?.toLongOrNull()
            // На новіших ядрах це кількість активних CPU, на старих — окреме налаштування.
            fun onlineCount() = NodeValues.parseCpuList(backend.read("/sys/devices/system/cpu/online").orEmpty()).size
            val matchedOnline = streams != null && streams == onlineCount()
            val mem = if (backend.exists("$sys/mem_limit")) {
                limit()?.takeIf { it >= 0 } ?: return@withLock failure("mem_limit_unreadable")
            } else null
            fun obstacle(): String? {
                val latest = active(backend.read(SWAPS_PATH))
                if (latest?.path != swap.path || latest.priority != swap.priority) return "zram_device_changed"
                val free = readMemAvailableKb() ?: return "memory_unavailable"
                return when {
                    !hasRoom(latest.usedKb, sys, free) -> REASON_LOW_MEMORY
                    bytes / 1024 <= latest.usedKb -> REASON_SIZE_IN_USE
                    else -> null
                }
            }
            var obstacle = obstacle()
            if (obstacle == REASON_LOW_MEMORY || obstacle == REASON_SIZE_IN_USE) {
                backend.closeCached()
                // Пам'ять завершених процесів звільняється не одразу.
                for (check in 1..CLOSE_POLLS) {
                    obstacle = obstacle()
                    if (obstacle == null) break
                    delay(swapOffPollMs)
                }
            }
            if (obstacle != null) return@withLock failure(obstacle)
            val rescue = recovery(quoted, before, size, device, swap.priority, sys, streams, mem, secondary)
            if (!backend.startGuard(rescue, swap.name, activation(quoted, swap.priority))) return@withLock failure("guard_unavailable")
            fun enabled(): Boolean? = parseSwaps(backend.read(SWAPS_PATH))?.any { it.name == swap.name }
            suspend fun configure(algo: String, disk: Long, rollback: Boolean): String? {
                if (enabled() != false) return "swap_not_confirmed_off"
                if (!rollback) progress(ZramApplyStage.RESETTING, 82)
                val reset = backend.write("$sys/reset", "1")
                if (!reset.ok) return reset.err.ifBlank { "reset_failed" }
                var degraded: String? = null
                fun restore(leaf: String, value: String, check: () -> Boolean): Boolean {
                    val result = backend.write("$sys/$leaf", value)
                    if (result.ok && check()) return true
                    degraded = result.err.ifBlank { "${leaf}_restore_failed" }
                    return rollback
                }
                if (!rollback) progress(ZramApplyStage.SETTING_ALGO, 85)
                // На 4.4 reset повертає один потік, навіть якщо раніше їх було стільки ж, як CPU.
                if (streams != null) {
                    fun currentStreams() = backend.read("$sys/max_comp_streams")?.trim()?.toIntOrNull()
                    val current = currentStreams()
                    if (current != streams && !(matchedOnline && current == onlineCount()) &&
                        !restore("max_comp_streams", "$streams") {
                            val actual = currentStreams()
                            actual == streams || actual == onlineCount()
                        }) return degraded
                }
                if (!restore("comp_algorithm", algo) { parseCurrentAlgorithm(backend.read("$sys/comp_algorithm").orEmpty()) == algo }) return degraded
                for ((priority, name) in if (rollback) secondary else wantedSecondary) {
                    if (!restore("recomp_algorithm", recompression(priority, name)) {
                            parseRecompression(backend.readRecompression(sys))?.get(priority) == name
                        }) return degraded
                }
                val wantedDedup = if (rollback) oldDedup else dedup
                if (wantedDedup != null && currentDedup() != wantedDedup &&
                    !restore("use_dedup", if (wantedDedup) "1" else "0") { currentDedup() == wantedDedup }) return degraded
                if (device != null && !restore("backing_dev", device) { backend.read("$sys/backing_dev")?.trim() == device }) return degraded
                if (mem != null && mem > 0 && !restore("mem_limit", "$mem") { limit() == mem }) return degraded
                if (!rollback) progress(ZramApplyStage.RESTORING_SIZE, 88)
                val sized = backend.write("$sys/disksize", "$disk")
                if (!sized.ok || backend.read("$sys/disksize")?.trim()?.toLongOrNull() != disk)
                    return sized.err.ifBlank { "disksize_readback_mismatch" }
                val made = backend.exec("mkswap $quoted", SHORT_TIMEOUT_SEC)
                if (!made.ok) return made.err.ifBlank { "mkswap_failed" }
                if (!rollback) progress(ZramApplyStage.REENABLING_SWAP, 94)
                val priority = swap.priority.takeIf { it >= 0 }?.let { "-p $it " }.orEmpty()
                var on = backend.exec("swapon $priority$quoted", SHORT_TIMEOUT_SEC)
                var fallback = false
                if (!on.ok && priority.isNotEmpty() && enabled() == false && UNSUPPORTED_OPTION.containsMatchIn(on.err)) {
                    fallback = true
                    on = backend.exec("swapon $quoted", SHORT_TIMEOUT_SEC)
                }
                val actual = parseSwaps(backend.read(SWAPS_PATH))?.firstOrNull { it.name == swap.name }
                if (!on.ok || actual == null) return on.err.ifBlank { "swapon_failed" }
                if (!fallback && swap.priority >= 0 && actual.priority != swap.priority) return "priority_mismatch"
                return degraded
            }
            suspend fun recover(reason: String): RootManager.CmdResult {
                if (enabled() != false) return failure(reason)
                val error = try { configure(before, size, true) } catch (e: Exception) { e.message ?: "rollback_failed" }
                if (enabled() == false) {
                    val lastTry = backend.exec("swapon $quoted", SHORT_TIMEOUT_SEC)
                    if (!lastTry.ok || enabled() != true) return failure("swap_recovery_failed: $reason | ${lastTry.err}")
                }
                return failure(if (error == null) reason else "$reason | rollback: $error")
            }
            var swapOffIssued = false
            var keepGuard = false
            var resetAllowed = false
            fun resumeOriginal(reason: String): RootManager.CmdResult {
                // Без підтвердженого swapoff не можна скидати пристрій чи повторно форматувати його.
                keepGuard = true
                if (enabled() == false && backend.guardArmed()) {
                    val priority = swap.priority.takeIf { it >= 0 }?.let { "-p $it " }.orEmpty()
                    val result = backend.exec("swapon $priority$quoted", SHORT_TIMEOUT_SEC)
                    if (!result.ok && priority.isNotEmpty() && enabled() == false) {
                        backend.exec("swapon $quoted", SHORT_TIMEOUT_SEC)
                    }
                    if (enabled() != true) return failure("swap_recovery_failed: $reason")
                    keepGuard = false
                }
                return failure(reason)
            }
            try {
                progress(ZramApplyStage.SWAPOFF, SWAPOFF_FROM)
                obstacle()?.let { return@withLock failure(it) }
                val started = System.nanoTime()
                val snapshot = backend.read(SWAPS_PATH)
                val initial = active(snapshot)?.takeIf { it.path == swap.path && it.priority == swap.priority }?.usedKb
                    ?: return@withLock failure("zram_device_changed")
                // VmSwap охоплює всі пристрої. Для інших сховищ ми не резервували RAM.
                val onlySwap = snapshot.orEmpty().lineSequence().count { it.isNotBlank() } == 2
                var rest = initial
                var readAt = started
                val off = tracking(swap.name, initial, { progress(ZramApplyStage.SWAPOFF, it) }) {
                    if (onlySwap && initial >= READ_BACK_KB) {
                        backend.readBack(READ_BACK_TIMEOUT_SEC)
                        rest = usedKb(swap.name) ?: 0
                    }
                    readAt = System.nanoTime()
                    obstacle()?.let { return@withLock failure(it) }
                    if (backend.setupRunning()) return@withLock failure("mmd_setup_running")
                    swapOffIssued = true
                    backend.swapOff(swap.path, SWAPOFF_TIMEOUT_SEC)
                }
                val offAt = System.nanoTime()
                if (off.err == RootManager.ERR_TIMEOUT || off.code == TIMEOUT_EXIT_CODE) {
                    repeat(SWAPOFF_POLLS) { if (enabled() == true) delay(swapOffPollMs) }
                    if (enabled() != false) {
                        keepGuard = true
                        return@withLock failure("swapoff_timeout")
                    }
                } else if (!off.ok) {
                    return@withLock resumeOriginal(off.err.ifBlank { "swapoff_failed" })
                }
                if (enabled() != false) return@withLock resumeOriginal("swap_not_confirmed_off")
                if (!backend.prepareReset()) return@withLock resumeOriginal("guard_unavailable")
                resetAllowed = true
                if (target != before) onChanged("$sys/comp_algorithm", before)
                if (bytes != size) onChanged("$sys/disksize", "$size")
                if (oldDedup != null && dedup != oldDedup) onChanged("$sys/use_dedup", if (oldDedup) "1" else "0")
                if (wantedSecondary != secondary) secondary[order]?.let { onChanged("$sys/recomp_algorithm", it) }
                val error = configure(target, bytes, false)
                if (error != null) return@withLock recover(error)
                progress(ZramApplyStage.VERIFYING, 98)
                if (enabled() != true) return@withLock recover("swap_verification_failed")
                progress(ZramApplyStage.DONE, 100)
                fun seconds(from: Long, to: Long) = "${(to - from) / 100_000_000 / 10.0} s"
                runCatching {
                    onLog("$target, $bytes bytes: swap $initial -> $rest kB in ${seconds(started, readAt)}, " +
                        "swapoff ${seconds(readAt, offAt)}, setup ${seconds(offAt, System.nanoTime())}")
                }
                RootManager.CmdResult(0, target, "", used = "$sys/comp_algorithm")
            } catch (e: Exception) {
                val reason = e.message ?: "zram_exception"
                when {
                    resetAllowed -> recover(reason)
                    swapOffIssued -> resumeOriginal(reason)
                    else -> failure(reason)
                }
            } finally {
                if (!swapOffIssued || (!keepGuard && enabled() == true)) backend.stopGuard()
            }
        }

    private fun usedKb(name: String): Long? = parseSwaps(backend.read(SWAPS_PATH))?.firstOrNull { it.name == name }?.usedKb

    /** Поки триває [work], показує, яку частину даних уже повернуто: саме на це йде майже весь час. */
    private suspend inline fun <T> tracking(name: String, initial: Long, crossinline show: suspend (Int) -> Unit, work: () -> T): T {
        val watcher = CoroutineScope(currentCoroutineContext()).launch {
            var shown = SWAPOFF_FROM
            while (true) {
                delay(TRACK_MS)
                val left = runCatching { usedKb(name) }.getOrNull() ?: continue
                val percent = SWAPOFF_FROM + ((initial - left).coerceAtLeast(0) * (SWAPOFF_TO - SWAPOFF_FROM) / initial.coerceAtLeast(1)).toInt()
                if (percent > shown) show(percent)
                shown = maxOf(shown, percent)
            }
        }
        return try { work() } finally { watcher.cancelAndJoin() }
    }

    /**
     * Сторінки повертаються в пам'ять, але стиснені копії при цьому звільняються. Зараховуємо лише половину:
     * частина блоків спорожніє аж наприкінці.
     */
    private fun hasRoom(usedKb: Long, sys: String, freeKb: Long): Boolean =
        freeKb > RESERVE_KB && usedKb - minOf(usedKb, poolKb(sys)) / 2 < freeKb - RESERVE_KB

    private fun poolKb(sys: String): Long =
        backend.read("$sys/mm_stat")?.let(NodeValues::options)?.getOrNull(2)?.toLongOrNull()?.takeIf { it > 0 }?.div(1024) ?: 0L

    private fun describe(choice: ZramChoice, reason: String): String {
        val swap = active(backend.read(SWAPS_PATH))
        return "$choice refused: $reason (swap used ${swap?.usedKb ?: "-"} kB, pool ${swap?.let { poolKb("/sys/block/${it.name}") } ?: "-"} kB, " +
            "available ${readMemAvailableKb() ?: "-"} kB)"
    }

    private fun readMemAvailableKb(): Long? = readMemoryKb("MemAvailable")

    private fun readMemoryKb(name: String): Long? = backend.read(MEMINFO_PATH).orEmpty()
        .lineSequence()
        .firstOrNull { it.startsWith("$name:") }
        ?.split(WHITESPACE)
        ?.getOrNull(1)
        ?.toLongOrNull()

    private fun failure(reason: String) = RootManager.CmdResult(-1, "", reason, used = COMP_PATH)

    companion object {
        const val REASON_LOW_MEMORY = "not_enough_free_memory"

        /** Зараз у ZRAM більше даних, ніж умістить новий розмір. */
        internal const val REASON_SIZE_IN_USE = "disksize_below_used"

        /** Ядро не вміє стискати повторно або вміє, але не цим алгоритмом. */
        internal const val REASON_RECOMPRESSION_UNSUPPORTED = "recompression_not_supported"
        internal const val REASON_DEDUP_UNSUPPORTED = "dedup_not_supported"
        internal const val REASON_NO_RECOMPRESSION = "recompression_not_configured"

        internal const val COMP_PATH = "/sys/block/zram0/comp_algorithm"
        internal const val RESET_PATH = "/sys/block/zram0/reset"
        internal const val DISKSIZE_PATH = "/sys/block/zram0/disksize"
        internal const val BACKING_DEV_PATH = "/sys/block/zram0/backing_dev"
        internal const val SWAPS_PATH = "/proc/swaps"
        internal const val MEMINFO_PATH = "/proc/meminfo"

        private const val RESERVE_KB = 65_536L
        private const val SWAPOFF_TIMEOUT_SEC = 120L
        private const val SHORT_TIMEOUT_SEC = 20L
        /** Запис повертається лише після обходу всіх сторінок; на кількох гігабайтах це хвилини. */
        private const val RECOMPRESS_TIMEOUT_SEC = 600L
        private const val FIRST_SECONDARY = 1
        private const val SWAPOFF_POLLS = 30
        private const val SWAPOFF_FROM = 12
        private const val SWAPOFF_TO = 80
        private const val TRACK_MS = 500L
        private const val CLOSE_POLLS = 5
        private const val READ_BACK_TIMEOUT_SEC = 60L

        /** Меншу кількість swapoff забере швидше, ніж запуститься помічник. */
        private const val READ_BACK_KB = 32_768L
        /** Код, з яким утиліта `timeout` завершується, коли перервала команду. */
        private const val TIMEOUT_EXIT_CODE = 124
        internal data class Swap(val path: String, val usedKb: Long, val priority: Int) {
            val name get() = path.substringAfterLast('/')
        }

        private val ALGORITHM = Regex("[a-zA-Z0-9_-]+")
        private val UNSUPPORTED_OPTION = Regex("unknown option|invalid option|unrecognized option|unsupported option|bad option|usage:", RegexOption.IGNORE_CASE)
        private val RECOMPRESSION = Regex("#(\\d):[^\\[]*\\[([a-zA-Z0-9_-]+)][^\\[#]*")
        private val DEVICE = Regex("/dev/(block/)?zram[0-9]+")
        internal fun parseSwaps(raw: String?): List<Swap>? {
            val lines = raw?.lineSequence()?.filter { it.isNotBlank() }?.toList() ?: return null
            if (lines.firstOrNull()?.trim()?.split(WHITESPACE) != listOf("Filename", "Type", "Size", "Used", "Priority")) return null
            val result = mutableListOf<Swap>()
            for (line in lines.drop(1)) {
                val f = line.trim().split(WHITESPACE)
                if (f.size != 5) return null
                if (!DEVICE.matches(f[0])) continue
                val size = f[2].toLongOrNull() ?: return null
                val used = f[3].toLongOrNull() ?: return null
                val priority = f[4].toIntOrNull() ?: return null
                if (f[1] != "partition" || size <= 0 || used !in 0..size || priority > 32767) return null
                result += Swap(f[0], used, priority)
            }
            return result
        }

        internal fun active(raw: String?) = parseSwaps(raw)?.singleOrNull()

        /**
         * `algorithm_params` від 6.12 є завжди й лише для запису, тож дізнатися, чи виробник щось туди записував, не можна.
         * Перебудову це не забороняє: рівень стиснення стосується попереднього алгоритму, а після перезавантаження повернеться.
         */
        internal fun canRebuild(sys: String) = parseRecompression(RootZramBackend.readRecompression(sys)) != null

        /** `#1: lzo [zstd]` -> `{1=zstd}`; null, якщо формат незнайомий: тоді повернути налаштування після reset не вийде. */
        internal fun parseRecompression(raw: String?): Map<Int, String>? {
            val lines = raw?.lines()?.filter { it.isNotBlank() } ?: return null
            val compressors = mutableMapOf<Int, String>()
            for (line in lines) {
                val match = RECOMPRESSION.matchEntire(line.trim()) ?: return null
                val priority = match.groupValues[1].toInt()
                if (priority == 0 || compressors.put(priority, match.groupValues[2]) != null) return null
            }
            return compressors
        }

        /** Чим можна стиснути повторно; null, якщо другого алгоритму не задано або він той самий, що й основний. */
        internal fun recompressionAlgorithm(primary: String?, secondary: String?): String? =
            parseRecompression(secondary)?.let(::lastOf)?.takeIf { it != primary?.let(::parseCurrentAlgorithm) }

        /** Останній за пріоритетом: його виробник вважає найсильнішим. */
        private fun lastOf(secondary: Map<Int, String>): String? = secondary.maxByOrNull { it.key }?.value

        /** Заданий алгоритм повторного стиснення; порожній, якщо його не задано, і null, якщо ядро цього не вміє. */
        internal fun readSecondary(sys: String): String? =
            if (RootManager.nodeExists("$sys/recompress")) parseRecompression(RootZramBackend.readRecompression(sys))?.let { lastOf(it).orEmpty() } else null

        private fun recompression(priority: Int, algorithm: String) = "algo=$algorithm priority=$priority"

        internal fun sysPath(root: String = ""): String? =
            active(RootManager.readNode("$root/proc/swaps", true))?.let { "$root/sys/block/${it.name}" }

        internal fun alignSize(bytes: Long, page: Long): Long? {
            if (page !in listOf(4096L, 16384L, 65536L) || bytes < page || bytes > Long.MAX_VALUE - page + 1) return null
            return (bytes + page - 1) / page * page
        }


        private const val MIB = 1L shl 20
        private const val GIB = 1L shl 30

        /** Профіль міг прийти з іншого телефона. Самі виробники ставлять до двох обсягів пам'яті. */
        private fun isReasonable(bytes: Long, totalKb: Long): Boolean =
            bytes >= 64 * MIB && bytes / 1024 / 3 <= totalKb

        /** Більше за півтора обсягу пам'яті сенсу не має: стиснені дані теж займають її. */
        internal fun sizeOptions(totalKb: Long, vararg known: Long?): List<Long> =
            (SIZES.filter { it / 1024 * 2 <= totalKb * 3 } + known.filterNotNull()).distinct().sorted()

        private val SIZES = listOf(512 * MIB, GIB, 3 * GIB / 2, 2 * GIB, 3 * GIB, 4 * GIB, 6 * GIB, 8 * GIB, 12 * GIB, 16 * GIB)

        private val WHITESPACE = Regex("\\s+")

        /** Спільний для всіх екземплярів: сервіс і екран не мають перебудовувати zram0 одночасно. */
        private val operationLock = Mutex()

        /** Куди записати причину відмови; задає застосунок під час запуску. */
        @Volatile
        internal var onLog: (String) -> Unit = {}

        internal fun system() = ZramManager(
            RootZramBackend, onChanged = { path, value -> StockValues.default?.remember(path, value) }, onLog = { onLog(it) }
        )

        /** Тести підставляють модель: інакше вони читали б підкачку комп'ютера, на якому запущені. */
        @Volatile
        var default: ZramManager = system()
            internal set

        private const val GUARD_POLL_SEC = 5
        private const val GUARD_POLLS = 60

        private fun activation(device: String, priority: Int?): String =
            priority?.takeIf { it >= 0 }?.let { "timeout 20 swapon -p $it $device || timeout 20 swapon $device" }
                ?: "timeout 20 swapon $device"

        internal fun recovery(
            quotedDevice: String, algorithm: String, diskSize: Long, backingDevice: String?, priority: Int?,
            sys: String = "/sys/block/zram0", streams: Int? = null, limit: Long? = null,
            secondary: Map<Int, String> = emptyMap()
        ): String = listOfNotNull(
            "echo 1 > $sys/reset || exit 1",
            backingDevice?.let { "echo ${RootManager.shellQuote(it)} > $sys/backing_dev" },
            streams?.let { "echo $it > $sys/max_comp_streams" },
            "echo ${RootManager.shellQuote(algorithm)} > $sys/comp_algorithm",
            *secondary.map { (order, name) -> "echo ${RootManager.shellQuote(recompression(order, name))} > $sys/recomp_algorithm" }.toTypedArray(),
            limit?.takeIf { it > 0 }?.let { "echo $it > $sys/mem_limit" },
            "echo $diskSize > $sys/disksize || exit 1",
            "timeout 20 mkswap $quotedDevice || exit 1",
            activation(quotedDevice, priority)
        ).joinToString("\n")

        /**
         * Поки триває swapoff попереднього процесу, нового сторожа не ставимо: він замінив би того, хто має
         * повернути swap, а друга спроба swapoff однаково завершилася б помилкою.
         */
        internal fun guardPrepare(token: String, id: String): String {
            val tools = listOf("timeout", "swapoff", "mkswap", "swapon", "grep", "setsid", "pidof", "cat", "sleep", "rm")
            return tools.joinToString(" && ") { "command -v $it >/dev/null" } +
                " && ! pidof swapoff >/dev/null 2>&1 && rm -f $token.armed $token.reset && echo $id > $token"
        }

        /** Причина може минути сама, а про алгоритм нічого не каже: вузол зник, не прочитався або пам'яті зараз замало. */
        private val TEMPORARY = setOf(
            REASON_LOW_MEMORY, REASON_SIZE_IN_USE, "no_unique_active_zram", "guard_unavailable", "memory_unavailable",
            "zram_device_missing", "zram_device_changed", "comp_algorithm_unavailable", "disksize_unavailable",
            "mmd_setup_running", "backing_dev_unreadable", "streams_unreadable", "mem_limit_unreadable"
        )

        /**
         * Вибраний алгоритм забувати не варто. `swapoff_timeout` сюди навмисно не входить: інакше кожне завантаження
         * знову на дві хвилини навантажувало б телефон і затримувало перемикання профілів.
         */
        internal fun isTemporary(reason: String) = reason in TEMPORARY || RootManager.isTemporary(reason) ||
            // Так swapoff каже, що вивантажувати підкачку нікуди.
            "cannot allocate memory" in reason.lowercase()

        /**
         * Підкачку зараз не звільнити, але одразу після завантаження вона майже порожня. Ядра до 5.1 для кожної її
         * сторінки перебирають пам'ять процесів, тож на них це може тривати довше за будь-яку розумну межу.
         */
        internal fun isSwapTooFull(reason: String) = reason == REASON_LOW_MEMORY || reason == REASON_SIZE_IN_USE || reason == "swapoff_timeout" ||
            "cannot allocate memory" in reason.lowercase()

        /** Відмовлено ще до того, як щось змінено: модуль стиснення міг просто не встигнути завантажитися. */
        internal fun isUntouched(reason: String) = reason in setOf("algorithm_not_supported", "invalid_disksize", "zram_config_protected", REASON_RECOMPRESSION_UNSUPPORTED)

        /** Чекає, доки застосунок закінчить (зникне [token]). Якщо він помер чи завис, вмикає swap сам. */
        internal fun guardScript(
            token: String, id: String, pid: Int, recovery: String,
            swaps: String = SWAPS_PATH, pollSec: Int = GUARD_POLL_SEC, polls: Int = GUARD_POLLS, name: String = "zram0",
            resume: String
        ): String = """
            mine() { [ "${'$'}(cat ${RootManager.shellQuote(token)} 2>/dev/null)" = ${RootManager.shellQuote(id)} ]; }
            n=0
            while mine && [ ${'$'}n -lt $polls ] && [ -d /proc/$pid ]; do sleep $pollSec; n=${'$'}((n+1)); done
            n=0
            while mine && [ ${'$'}n -lt $polls ] && grep -Eq ${RootManager.shellQuote("^/dev/(block/)?$name[[:space:]]")} ${RootManager.shellQuote(swaps)}; do sleep $pollSec; n=${'$'}((n+1)); done
            mine || exit 0
            grep -Eq '^Filename[[:space:]]+Type[[:space:]]+Size[[:space:]]+Used[[:space:]]+Priority' ${RootManager.shellQuote(swaps)} || exit 1
            [ "${'$'}(cat ${RootManager.shellQuote("$token.armed")} 2>/dev/null)" = ${RootManager.shellQuote(id)} ] || exit 0
            mine || exit 0
            reset_id=${'$'}(cat ${RootManager.shellQuote("$token.reset")} 2>/dev/null)
            rm -f ${RootManager.shellQuote(token)} ${RootManager.shellQuote("$token.armed")} ${RootManager.shellQuote("$token.reset")}
            grep -Eq ${RootManager.shellQuote("^/dev/(block/)?$name[[:space:]]")} ${RootManager.shellQuote(swaps)}
            [ ${'$'}? -eq 1 ] || exit 0
            if [ "${'$'}reset_id" != ${RootManager.shellQuote(id)} ]; then
                $resume
                exit ${'$'}?
            fi
        """.trimIndent() + "\n" + recovery

        fun parseCurrentAlgorithm(raw: String): String =
            if ('[' in raw) NodeValues.selected(raw) else NodeValues.options(raw).singleOrNull().orEmpty()
    }
}
