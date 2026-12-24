package com.craftforge.app.util

import android.os.Process
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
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

    /**
     * Запускає окремий процес root, який сам увімкне swap, якщо застосунок зникне посеред операції:
     * swapoff забирає пам'ять, і саме тоді система найімовірніше його завершить чи заморозить.
     */
    fun startGuard(recovery: String) = Unit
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
        "if command -v timeout >/dev/null 2>&1; then timeout $timeoutSec $cmd; else $cmd; fi",
        timeoutSec + CLIENT_MARGIN_SEC
    )

    override fun startGuard(recovery: String) {
        val id = System.nanoTime().toString()
        RootManager.execDetached(ZramManager.guardScript(GUARD_TOKEN, id, Process.myPid(), recovery), prepare = "echo $id > $GUARD_TOKEN")
    }

    override fun stopGuard() {
        RootManager.execRoot("rm -f $GUARD_TOKEN")
    }

    private const val CLIENT_MARGIN_SEC = 5L

    /** У пам'яті, тож після перезавантаження нічого не лишиться. */
    private const val GUARD_TOKEN = "/dev/.craftforge-zram"
}

class ZramManager internal constructor(
    private val backend: ZramBackend,
    private val swapOffPollMs: Long = 1_000L,
    /** Отримує попередній алгоритм, щойно його справді змінено. */
    private val onChanged: (String) -> Unit = {}
) {

    private data class SwapState(val active: Boolean, val usedKb: Long, val priority: Int?)

    /**
     * Змінює алгоритм через swapoff -> reset -> comp_algorithm -> disksize -> mkswap -> swapon.
     *
     * Операцію не можна скасувати (закритий екран посеред процесу залишив би пристрій без swap),
     * а в разі збою відновлюються попередні алгоритм, розмір і swap.
     */
    suspend fun applyCompressionAlgorithm(
        algorithm: String,
        onProgress: suspend (ZramApplyStage, Int) -> Unit = { _, _ -> }
    ): RootManager.CmdResult = withContext(Dispatchers.IO + NonCancellable) {
        operationLock.withLock {
            // Якщо swap лишився вимкненим, сторож спробує ввімкнути його ще раз.
            apply(algorithm.trim(), onProgress).also { if (readSwapState().active) backend.stopGuard() }
        }
    }

    private suspend fun apply(
        algorithm: String,
        report: suspend (ZramApplyStage, Int) -> Unit
    ): RootManager.CmdResult {
        if (algorithm.isEmpty()) return failure("empty_algorithm")
        val compRaw = backend.read(COMP_PATH) ?: return failure("comp_algorithm_unavailable")
        val previousAlgorithm = parseCurrentAlgorithm(compRaw)
        if (previousAlgorithm == algorithm) {
            report(ZramApplyStage.DONE, 100)
            return RootManager.CmdResult(0, previousAlgorithm, "noop_same_value", used = COMP_PATH)
        }
        if (algorithm !in NodeValues.options(compRaw)) return failure("algorithm_not_supported")

        report(ZramApplyStage.PREPARING, 10)
        val device = DEVICE_CANDIDATES.firstOrNull { backend.exists(it) } ?: return failure("zram_device_missing")
        val quotedDevice = RootManager.shellQuote(device)
        val diskSize = backend.read(DISKSIZE_PATH)?.toLongOrNull() ?: return failure("disksize_unavailable")
        val backingDevice = backend.read(BACKING_DEV_PATH)?.takeIf { it.isNotBlank() && it != "none" }
        val swap = readSwapState()

        if (swap.active) {
            // Під час swapoff усі сторінки повертаються в RAM; якщо місця немає, почнеться OOM.
            val availableKb = readMemAvailableKb()
            if (availableKb != null && swap.usedKb > availableKb) return failure(REASON_LOW_MEMORY)

            backend.startGuard(recovery(quotedDevice, previousAlgorithm, diskSize, backingDevice, swap.priority))
            report(ZramApplyStage.SWAPOFF, 25)
            val swapOff = backend.exec("swapoff $quotedDevice", SWAPOFF_TIMEOUT_SEC)
            val timedOut = swapOff.err == RootManager.ERR_TIMEOUT || swapOff.code == TIMEOUT_EXIT_CODE
            if (timedOut) awaitSwapOff()
            if (readSwapState().active) return failure(if (timedOut) "swapoff_timeout" else swapOff.err.ifBlank { "swapoff_failed" })
        }

        suspend fun configure(target: String, onStage: suspend (ZramApplyStage, Int) -> Unit): String? {
            onStage(ZramApplyStage.RESETTING, 45)
            val reset = backend.write(RESET_PATH, "1")
            if (!reset.ok) return reset.err.ifBlank { "reset_failed" }

            onStage(ZramApplyStage.SETTING_ALGO, 60)
            val setAlgorithm = backend.write(COMP_PATH, target)
            if (parseCurrentAlgorithm(backend.read(COMP_PATH).orEmpty()) != target) {
                return setAlgorithm.err.ifBlank { "algorithm_readback_mismatch" }
            }

            if (diskSize > 0L) {
                onStage(ZramApplyStage.RESTORING_SIZE, 78)
                // reset від'єднує backing device, а приєднати його можна лише до disksize.
                backingDevice?.let { backend.write(BACKING_DEV_PATH, it) }
                val setSize = backend.write(DISKSIZE_PATH, diskSize.toString())
                if (backend.read(DISKSIZE_PATH)?.toLongOrNull() != diskSize) {
                    return setSize.err.ifBlank { "disksize_readback_mismatch" }
                }
                val makeSwap = backend.exec("mkswap $quotedDevice", SHORT_TIMEOUT_SEC)
                if (!makeSwap.ok) return makeSwap.err.ifBlank { "mkswap_failed" }
            }

            if (swap.active) {
                onStage(ZramApplyStage.REENABLING_SWAP, 90)
                // Від'ємні пріоритети ядро призначає саме, передати їх у swapon не можна.
                val priority = swap.priority?.takeIf { it >= 0 }?.let { "-p $it " }.orEmpty()
                val swapOn = backend.exec("swapon $priority$quotedDevice", SHORT_TIMEOUT_SEC)
                if (!readSwapState().active) return swapOn.err.ifBlank { "swapon_failed" }
            }
            return null
        }

        val error = configure(algorithm, report)
        if (error != null) {
            val rollbackError = configure(previousAlgorithm) { _, _ -> }
            return failure(if (rollbackError == null) error else "$error | rollback: $rollbackError")
        }

        onChanged(previousAlgorithm)
        report(ZramApplyStage.VERIFYING, 98)
        report(ZramApplyStage.DONE, 100)
        return RootManager.CmdResult(0, algorithm, "", used = COMP_PATH)
    }

    /** Формат рядка: Filename Type Size Used Priority. */
    private fun readSwapState(): SwapState {
        val columns = backend.read(SWAPS_PATH).orEmpty()
            .lineSequence()
            .map { it.trim().split(WHITESPACE) }
            .firstOrNull { it.first().substringAfterLast('/') == "zram0" }
            ?: return SwapState(active = false, usedKb = 0L, priority = null)
        return SwapState(
            active = true,
            usedKb = columns.getOrNull(3)?.toLongOrNull() ?: 0L,
            priority = columns.getOrNull(4)?.toIntOrNull()
        )
    }

    /** Команда могла пережити тайм-аут. Якщо swap зник, операцію треба довести до кінця й увімкнути його знову. */
    private suspend fun awaitSwapOff() {
        repeat(SWAPOFF_POLLS) {
            if (!readSwapState().active) return
            delay(swapOffPollMs)
        }
    }

    private fun readMemAvailableKb(): Long? = backend.read(MEMINFO_PATH).orEmpty()
        .lineSequence()
        .firstOrNull { it.startsWith("MemAvailable:") }
        ?.split(WHITESPACE)
        ?.getOrNull(1)
        ?.toLongOrNull()

    private fun failure(reason: String) = RootManager.CmdResult(-1, "", reason, used = COMP_PATH)

    companion object {
        const val REASON_LOW_MEMORY = "not_enough_free_memory"

        internal const val COMP_PATH = "/sys/block/zram0/comp_algorithm"
        internal const val RESET_PATH = "/sys/block/zram0/reset"
        internal const val DISKSIZE_PATH = "/sys/block/zram0/disksize"
        internal const val BACKING_DEV_PATH = "/sys/block/zram0/backing_dev"
        internal const val SWAPS_PATH = "/proc/swaps"
        internal const val MEMINFO_PATH = "/proc/meminfo"

        private const val SWAPOFF_TIMEOUT_SEC = 120L
        private const val SHORT_TIMEOUT_SEC = 20L
        private const val SWAPOFF_POLLS = 30
        /** Код, з яким утиліта `timeout` завершується, коли перервала команду. */
        private const val TIMEOUT_EXIT_CODE = 124
        private val DEVICE_CANDIDATES = listOf("/dev/block/zram0", "/dev/zram0")
        private val WHITESPACE = Regex("\\s+")

        /** Спільний для всіх екземплярів: сервіс і екран не мають перебудовувати zram0 одночасно. */
        private val operationLock = Mutex()

        val default: ZramManager by lazy { ZramManager(RootZramBackend) { StockValues.default?.remember(COMP_PATH, it) } }

        private const val GUARD_POLL_SEC = 5
        private const val GUARD_POLLS = 60

        internal fun recovery(quotedDevice: String, algorithm: String, diskSize: Long, backingDevice: String?, priority: Int?): String = listOfNotNull(
            "echo 1 > $RESET_PATH",
            backingDevice?.let { "echo ${RootManager.shellQuote(it)} > $BACKING_DEV_PATH" },
            "echo ${RootManager.shellQuote(algorithm)} > $COMP_PATH",
            "echo $diskSize > $DISKSIZE_PATH",
            "mkswap $quotedDevice",
            "swapon ${priority?.takeIf { it >= 0 }?.let { "-p $it " }.orEmpty()}$quotedDevice"
        ).joinToString("\n")

        /** Чекає, доки застосунок закінчить (зникне [token]). Якщо він помер чи завис, вмикає swap сам. */
        internal fun guardScript(
            token: String, id: String, pid: Int, recovery: String,
            swaps: String = SWAPS_PATH, pollSec: Int = GUARD_POLL_SEC, polls: Int = GUARD_POLLS
        ): String = """
            mine() { [ "${'$'}(cat $token 2>/dev/null)" = $id ]; }
            n=0
            while mine && [ ${'$'}n -lt $polls ] && [ -d /proc/$pid ]; do sleep $pollSec; n=${'$'}((n+1)); done
            n=0
            while mine && [ ${'$'}n -lt $polls ] && grep -q zram0 $swaps; do sleep $pollSec; n=${'$'}((n+1)); done
            mine || exit 0
            rm -f $token
            grep -q zram0 $swaps && exit 0
        """.trimIndent() + "\n" + recovery

        fun parseCurrentAlgorithm(raw: String): String =
            if ('[' in raw) NodeValues.selected(raw) else NodeValues.options(raw).firstOrNull().orEmpty()
    }
}
