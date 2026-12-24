package com.craftforge.app.util

import android.content.SharedPreferences
import android.util.Log
import kotlinx.coroutines.withTimeoutOrNull

/** Застосовує всі збережені твіки: при старті, з профілю чи з плитки. */
object TweakApplier {

    enum class Step { CPU, ZRAM, NODES, DONE }

    /** @param rebootNeeded частину початкових значень поверне лише перезавантаження. */
    data class Summary(val applied: Int, val failed: Int, val rebootNeeded: Boolean = false)

    private const val TAG = "TweakApplier"
    private const val GROUP_TIMEOUT_MS = 30_000L

    suspend fun applySaved(
        prefs: SharedPreferences,
        onStep: (Step) -> Unit = {},
        onZram: suspend (ZramApplyStage, Int) -> Unit = { _, _ -> }
    ): Summary {
        var applied = 0
        var failed = 0
        fun count(ok: Boolean) { if (ok) applied++ else failed++ }

        onStep(Step.CPU)
        TweakQueue.run { withTimeoutOrNull(GROUP_TIMEOUT_MS) { KernelControlEngine.applySavedCpuTweaks(prefs) } }
            ?.forEach { count(it.ok) } ?: count(false)

        val compression = prefs.getString("saved_zram_comp", null)?.trim().orEmpty()
        if (compression.isNotEmpty()) {
            onStep(Step.ZRAM)
            // Без зовнішнього тайм-ауту: переривання між swapoff і swapon лишило б пристрій без swap.
            count(ZramManager.default.applyCompressionAlgorithm(compression, onZram).ok)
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

    /** Замінює збережені твіки новим набором. Те, чого в наборі немає, повертається до початкового. */
    suspend fun switchTo(prefs: SharedPreferences, tweaks: Map<String, String>): Summary {
        val hadTweaks = TweakPrefs.savedCount(prefs) > 0
        val restored = TweakQueue.run {
            TweakTrial.default?.drop()
            TweakPrefs.replaceSaved(prefs, tweaks)
            StockValues.default?.restore(skipZram = "saved_zram_comp" in tweaks).also {
                KernelControlEngine.invalidateGovernorTunables()
            }
        }
        if (tweaks.isEmpty()) {
            // Твіки могла застосувати старіша версія, яка початкових значень не запам'ятовувала.
            val isComplete = restored != null && restored.failed == 0 && (restored.restored > 0 || !hadTweaks)
            return Summary(applied = 0, failed = 0, rebootNeeded = !isComplete)
        }
        val summary = applySaved(prefs)
        return summary.copy(failed = summary.failed + (restored?.failed ?: 0))
    }
}
