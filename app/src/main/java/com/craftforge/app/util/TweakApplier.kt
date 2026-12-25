package com.craftforge.app.util

import android.content.SharedPreferences
import android.util.Log
import androidx.core.content.edit
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull

/** Застосовує всі збережені твіки: при старті, з профілю чи з плитки. */
object TweakApplier {

    enum class Step { CPU, ZRAM, NODES, DONE }

    /** @param rebootNeeded частину початкових значень поверне лише перезавантаження. */
    data class Summary(val applied: Int, val failed: Int, val rebootNeeded: Boolean = false)

    private const val TAG = "TweakApplier"
    internal const val ZRAM_KEY = "saved_zram_comp"
    private const val GROUP_TIMEOUT_MS = 30_000L

    data class ZramProgress(val stage: ZramApplyStage, val percent: Int)

    private val _zram = MutableStateFlow<ZramProgress?>(null)

    /** Перебудова ZRAM, яка триває зараз, хоч би хто її почав; null — жодної. */
    val zram: StateFlow<ZramProgress?> = _zram.asStateFlow()

    private suspend fun rebuildZram(
        algorithm: String,
        onZram: suspend (ZramApplyStage, Int) -> Unit,
        change: suspend (String, suspend (ZramApplyStage, Int) -> Unit) -> RootManager.CmdResult = ZramManager.default::applyCompressionAlgorithm
    ): RootManager.CmdResult {
        _zram.value = ZramProgress(ZramApplyStage.PREPARING, 0)
        try {
            return change(algorithm) { stage, percent ->
                _zram.value = ZramProgress(stage, percent)
                onZram(stage, percent)
            }
        } finally {
            _zram.value = null
        }
    }

    /** Два набори, застосовані водночас, перемішалися б. */
    private val switching = Mutex()

    suspend fun applySaved(
        prefs: SharedPreferences,
        onStep: (Step) -> Unit = {},
        onZram: suspend (ZramApplyStage, Int) -> Unit = { _, _ -> }
    ): Summary = switching.withLock { apply(prefs, withZram = true, onStep, onZram) }

    private suspend fun apply(
        prefs: SharedPreferences,
        withZram: Boolean,
        onStep: (Step) -> Unit = {},
        onZram: suspend (ZramApplyStage, Int) -> Unit = { _, _ -> }
    ): Summary {
        var applied = 0
        var failed = 0
        fun count(ok: Boolean) { if (ok) applied++ else failed++ }

        onStep(Step.CPU)
        TweakQueue.run { withTimeoutOrNull(GROUP_TIMEOUT_MS) { KernelControlEngine.applySavedCpuTweaks(prefs) } }
            ?.forEach { count(it.ok) } ?: count(false)

        val compression = if (withZram) prefs.getString(ZRAM_KEY, null)?.trim().orEmpty() else ""
        if (compression.isNotEmpty()) {
            onStep(Step.ZRAM)
            // Без зовнішнього тайм-ауту: переривання між swapoff і swapon лишило б пристрій без swap.
            count(rebuildZram(compression, onZram).ok)
        }

        onStep(Step.NODES)
        TweakQueue.run { SavedNodeTweaks.default.apply(prefs) }.forEach { result ->
            if (!result.ok) Log.w(TAG, "Saved tweak rejected: ${result.used} ${result.err}")
            count(result.ok)
        }
        TweakQueue.run { withTimeoutOrNull(GROUP_TIMEOUT_MS) { GpuController.default.applySaved(prefs) } }
            ?.forEach { count(it.ok) } ?: count(false)

        onStep(Step.DONE)
        return Summary(applied, failed)
    }

    /**
     * Користувач змінив алгоритм ZRAM. Перебудова триває довго; якби за цей час перемкнувся профіль, вибір
     * зберігся б уже поверх нового набору.
     */
    suspend fun setZram(
        prefs: SharedPreferences,
        algorithm: String,
        change: suspend (String, suspend (ZramApplyStage, Int) -> Unit) -> RootManager.CmdResult = ZramManager.default::applyCompressionAlgorithm,
        onZram: suspend (ZramApplyStage, Int) -> Unit = { _, _ -> }
    ): RootManager.CmdResult = switching.withLock {
        rebuildZram(algorithm, onZram, change).also { if (it.ok) prefs.edit { putString(ZRAM_KEY, algorithm) } }
    }

    /** Користувач вибрав набір. Те, чого в ньому немає, повертається до початкового. */
    suspend fun switchTo(prefs: SharedPreferences, tweaks: Map<String, String>, auto: AutoProfiles? = null): Summary = switching.withLock {
        val hadTweaks = TweakPrefs.savedCount(prefs) > 0
        val restored = TweakQueue.run {
            TweakTrial.default?.drop()
            TweakPrefs.replaceSaved(prefs, tweaks)
            auto?.holdManual()
            restoreStock(skipZram = ZRAM_KEY in tweaks)
        }
        if (tweaks.isEmpty()) {
            // Твіки могла застосувати старіша версія, яка початкових значень не запам'ятовувала.
            val isComplete = restored != null && restored.failed == 0 && (restored.restored > 0 || !hadTweaks)
            return@withLock Summary(applied = 0, failed = 0, rebootNeeded = !isComplete)
        }
        val summary = apply(prefs, withZram = true)
        summary.copy(failed = summary.failed + (restored?.failed ?: 0))
    }

    /**
     * Перемикає профіль за умовою; з [choice] = null повертає вибір користувача. ZRAM не чіпає: його
     * перебудова вивантажує всю пам'ять підкачки й триває надто довго, щоб робити це самочинно.
     *
     * @return null, якщо користувач саме вирішує, чи залишити ризиковану зміну, або щойно вибрав профіль сам.
     */
    suspend fun switchAuto(prefs: SharedPreferences, auto: AutoProfiles, choice: AutoChoice?, tweaks: Map<String, String>): Summary? = switching.withLock {
        var isBusy = false
        val restored = TweakQueue.run {
            // Поки чекали на чергу, користувач міг вибрати профіль сам.
            isBusy = TweakTrial.default?.isActive == true || (choice != null && choice == auto.held)
            if (isBusy) return@run null
            val base = auto.base(prefs)
            if (choice == null) {
                TweakPrefs.replaceSaved(prefs, base)
                auto.end()
            } else {
                val applied = tweaks - ZRAM_KEY + base.filterKeys { it == ZRAM_KEY }
                auto.begin(prefs, choice, applied)
                TweakPrefs.replaceSaved(prefs, applied)
            }
            restoreStock(skipZram = true)
        }
        if (isBusy) return@withLock null
        val summary = apply(prefs, withZram = false)
        summary.copy(failed = summary.failed + (restored?.failed ?: 0))
    }

    private suspend fun restoreStock(skipZram: Boolean) =
        StockValues.default?.restore(skipZram).also { KernelControlEngine.invalidateGovernorTunables() }
}
