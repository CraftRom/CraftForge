package com.craftforge.app.util

import android.content.SharedPreferences
import android.util.Log
import androidx.core.content.edit
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withTimeoutOrNull

/** Застосовує всі збережені твіки: при старті, з профілю чи з плитки. */
object TweakApplier {

    enum class Step { CPU, ZRAM, NODES, DONE }

    /** @param rebootNeeded частину початкових значень поверне лише перезавантаження. */
    data class Summary(val applied: Int, val failed: Int, val rebootNeeded: Boolean = false)

    private const val TAG = "TweakApplier"
    internal const val ZRAM_KEY = "saved_zram_comp"
    private const val GROUP_TIMEOUT_MS = 30_000L

    /** Є, лише доки триває перемикання: "<завантаження> <manual|auto>". */
    private const val KEY_UNFINISHED = "switch_unfinished"
    private const val MANUAL = "manual"
    private const val AUTO = "auto"

    /** Номер завантаження; 0 — невідомий, тоді перерване перемикання не продовжуємо. */
    @Volatile
    var bootCount: () -> Int = { 0 }

    private fun begin(kind: String): SharedPreferences.Editor.() -> Unit = { putString(KEY_UNFINISHED, "${bootCount()} $kind") }

    private fun end(prefs: SharedPreferences) = prefs.edit(commit = true) { remove(KEY_UNFINISHED) }

    private fun unfinished(prefs: SharedPreferences): String? = prefs.getString(KEY_UNFINISHED, null)?.substringAfter(' ')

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


    suspend fun applySaved(
        prefs: SharedPreferences,
        onStep: (Step) -> Unit = {},
        onZram: suspend (ZramApplyStage, Int) -> Unit = { _, _ -> }
    ): Summary = TweakQueue.run {
        resume(prefs)
        apply(prefs, withZram = true, onStep, onZram)
    }

    /**
     * Процес зник посеред перемикання: вибір уже збережено, а в ядрі ще лишилися значення попереднього набору.
     * Викликати до того, як хтось прочитає збережені твіки; ядро доробляє [finishSwitch].
     */
    fun recover(prefs: SharedPreferences, auto: AutoProfiles) {
        val mark = prefs.getString(KEY_UNFINISHED, null) ?: return
        val boot = bootCount()
        // Після перезавантаження ядро має типові значення, а чи застосовувати збережені, вирішує захист від збоїв.
        if (boot <= 0 || mark.substringBefore(' ') != "$boot") return end(prefs)
        // Умови оцінимо наново: інакше профіль вважався б застосованим.
        if (unfinished(prefs) == AUTO && auto.active.value != null) {
            TweakPrefs.replaceSaved(prefs, auto.base(prefs))
            auto.end()
        }
    }

    /** @return null, якщо доробляти нічого або зараз не можна. */
    suspend fun finishSwitch(prefs: SharedPreferences): Summary? = TweakQueue.run {
        val kind = unfinished(prefs) ?: return@run null
        if (TweakTrial.default?.isActive == true || !RootManager.hasRoot()) return@run null
        resume(prefs)
        apply(prefs, withZram = kind == MANUAL)
    }

    /** Позначку знімаємо до роботи: якщо процес завершує саме вона, пробувати щоразу наново не можна. */
    private suspend fun resume(prefs: SharedPreferences) {
        val kind = unfinished(prefs) ?: return
        end(prefs)
        restoreStock(skipZram = kind == AUTO || prefs.contains(ZRAM_KEY))
    }

    private suspend fun apply(
        prefs: SharedPreferences,
        withZram: Boolean,
        onStep: (Step) -> Unit = {},
        onZram: suspend (ZramApplyStage, Int) -> Unit = { _, _ -> }
    ): Summary {
        var applied = 0
        var failed = 0
        fun count(ok: Boolean) { if (ok) applied++ else failed++ }

        // Keeper never edits the user's choices. Only prune a rejected setting on profile/boot application.
        val rejected = mutableSetOf<String>()
        fun reject(key: String) { rejected += key }
        onStep(Step.CPU)
        withTimeoutOrNull(GROUP_TIMEOUT_MS) { KernelControlEngine.applySavedCpuTweaks(prefs, ::reject) }
            ?.forEach { count(it.ok) } ?: count(false)

        val compression = if (withZram) prefs.getString(ZRAM_KEY, null)?.trim().orEmpty() else ""
        if (compression.isNotEmpty()) {
            onStep(Step.ZRAM)
            // Без зовнішнього тайм-ауту: переривання між swapoff і swapon лишило б пристрій без swap.
            val result = rebuildZram(compression, onZram)
            if (!result.ok && !ZramManager.isTemporary(result.err)) reject(ZRAM_KEY)
            count(result.ok)
        }

        onStep(Step.NODES)
        SavedNodeTweaks.default.apply(prefs, ::reject).forEach { result ->
            if (!result.ok) Log.w(TAG, "Saved tweak rejected: ${result.used} ${result.err}")
            count(result.ok)
        }
        withTimeoutOrNull(GROUP_TIMEOUT_MS) { GpuController.default.applySaved(prefs, ::reject) }
            ?.forEach { count(it.ok) } ?: count(false)

        // Без root не прочитати й переліків, з якими звіряємо вибір, тож тоді такі відмови нічого не означають.
        if (rejected.isNotEmpty() && RootManager.hasRoot()) prefs.edit { rejected.forEach { remove(it) } }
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
    ): RootManager.CmdResult = TweakQueue.run {
        rebuildZram(algorithm, onZram, change).also { if (it.ok) prefs.edit { putString(ZRAM_KEY, algorithm) } }
    }

    /** Користувач вибрав набір. Те, чого в ньому немає, повертається до початкового. */
    suspend fun switchTo(prefs: SharedPreferences, tweaks: Map<String, String>, auto: AutoProfiles? = null): Summary = TweakQueue.run {
        val hadTweaks = TweakPrefs.savedCount(prefs) > 0
        TweakTrial.default?.drop()
        if (auto != null) {
            // Спершу власний вибір, і лише тоді новий: процес може зникнути між будь-якими двома записами.
            if (auto.active.value != null) TweakPrefs.replaceSaved(prefs, auto.base(prefs), begin(MANUAL))
            auto.holdManual()
        }
        TweakPrefs.replaceSaved(prefs, tweaks, begin(MANUAL))
        val restored = restoreStock(skipZram = ZRAM_KEY in tweaks)
        if (tweaks.isEmpty()) {
            // Твіки могла застосувати старіша версія, яка початкових значень не запам'ятовувала.
            end(prefs)
            val isComplete = restored != null && restored.failed == 0 && (restored.restored > 0 || !hadTweaks)
            return@run Summary(applied = 0, failed = 0, rebootNeeded = !isComplete)
        }
        val summary = apply(prefs, withZram = true)
        end(prefs)
        summary.copy(failed = summary.failed + (restored?.failed ?: 0))
    }

    /**
     * Перемикає профіль за умовою; з [choice] = null повертає вибір користувача. ZRAM не чіпає: його
     * перебудова вивантажує всю пам'ять підкачки й триває надто довго, щоб робити це самочинно.
     *
     * @return null, якщо користувач саме вирішує, чи залишити ризиковану зміну, або щойно вибрав профіль сам.
     */
    suspend fun switchAuto(prefs: SharedPreferences, auto: AutoProfiles, choice: AutoChoice?, tweaks: Map<String, String>): Summary? = TweakQueue.run {
        if (TweakTrial.default?.isActive == true || (choice != null && choice == auto.held)) return@run null
        val base = auto.base(prefs)
        // Між двома автоматичними профілями теж: інакше твіки першого здавалися б змінами користувача.
        TweakPrefs.replaceSaved(prefs, base, begin(AUTO))
        if (choice == null) {
            auto.end()
        } else {
            val applied = tweaks - ZRAM_KEY + base.filterKeys { it == ZRAM_KEY }
            auto.begin(prefs, choice, applied)
            TweakPrefs.replaceSaved(prefs, applied)
        }
        val restored = restoreStock(skipZram = true)
        val summary = apply(prefs, withZram = false)
        end(prefs)
        summary.copy(failed = summary.failed + (restored?.failed ?: 0))
    }

    private suspend fun restoreStock(skipZram: Boolean) =
        StockValues.default?.restore(skipZram).also { KernelControlEngine.invalidateGovernorTunables() }
}
