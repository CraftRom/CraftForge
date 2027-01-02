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

    enum class Step { CPU, NODES, ZRAM, DONE }

    /**
     * @param rebootNeeded частину початкових значень поверне лише перезавантаження.
     * @param isZramRebuilt ZRAM справді перебудовано, а не просто звірено.
     */
    data class Summary(val applied: Int, val failed: Int, val rebootNeeded: Boolean = false, val isZramRebuilt: Boolean = false)

    private const val TAG = "TweakApplier"
    internal const val ZRAM_KEY = "saved_zram_comp"
    internal const val ZRAM_SIZE_KEY = "saved_zram_size"
    internal const val ZRAM_RECOMPRESSION_KEY = "saved_zram_recomp"
    internal const val ZRAM_DEDUP_KEY = "saved_zram_dedup"

    /** Їх міняє лише сам користувач: перебудова надто довга й важка для автоматичних профілів. */
    internal val ZRAM_KEYS = setOf(ZRAM_KEY, ZRAM_SIZE_KEY, ZRAM_RECOMPRESSION_KEY, ZRAM_DEDUP_KEY)
    private val REFUSED_KEYS = mapOf(
        "algorithm_not_supported" to ZRAM_KEY, "invalid_disksize" to ZRAM_SIZE_KEY,
        ZramManager.REASON_RECOMPRESSION_UNSUPPORTED to ZRAM_RECOMPRESSION_KEY, ZramManager.REASON_DEDUP_UNSUPPORTED to ZRAM_DEDUP_KEY
    )
    private const val GROUP_TIMEOUT_MS = 30_000L

    /** Є, лише доки триває перемикання: "<завантаження> <manual|auto>". */
    private const val KEY_UNFINISHED = "switch_unfinished"
    /** Номер завантаження, на якому підкачку звільнити не вдалося: до наступного ZRAM не чіпаємо. */
    private const val KEY_ZRAM_DEFERRED = "zram_deferred_boot"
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

    private val _isRecompressing = MutableStateFlow(false)

    /** Триває повторне стиснення, хоч би який екран його почав. */
    val isRecompressing: StateFlow<Boolean> = _isRecompressing.asStateFlow()

    /** Поза чергою твіків: налаштувань воно не міняє, а перебудови ZRAM чекають на нього самі. */
    suspend fun recompressZram(work: suspend () -> ZramRecompression = ZramManager.default::recompress): ZramRecompression? {
        if (!_isRecompressing.compareAndSet(expect = false, update = true)) return null
        return try { work() } finally { _isRecompressing.value = false }
    }

    private suspend fun rebuildZram(
        choice: ZramChoice,
        onZram: suspend (ZramApplyStage, Int) -> Unit,
        change: suspend (ZramChoice, suspend (ZramApplyStage, Int) -> Unit) -> RootManager.CmdResult = ZramManager.default::apply
    ): RootManager.CmdResult {
        try {
            return change(choice) { stage, percent ->
                _zram.value = ZramProgress(stage, percent)
                onZram(stage, percent)
            }
        } finally {
            _zram.value = null
        }
    }


    /**
     * @param isLast false — невдовзі буде [recheck], тож відмови ще не остаточні. Одразу після завантаження модулі
     * ядра можуть ще не завантажитися, а прошивка тримає власні межі: забутий через це вибір уже не повернувся б.
     */
    suspend fun applySaved(
        prefs: SharedPreferences,
        isLast: Boolean = true,
        onStep: (Step) -> Unit = {},
        onZram: suspend (ZramApplyStage, Int) -> Unit = { _, _ -> }
    ): Summary = TweakQueue.run {
        resume(prefs)
        apply(prefs, withZram = true, isLast, onStep, onZram)
    }

    /**
     * Звіряє все ще раз: скрипти виробника вмикають підкачку й задають свої значення вже після завантаження.
     *
     * @return null, якщо користувач саме вирішує, чи залишити ризиковану зміну.
     */
    suspend fun recheck(
        prefs: SharedPreferences,
        isLast: Boolean,
        onZram: suspend (ZramApplyStage, Int) -> Unit = { _, _ -> }
    ): Summary? = TweakQueue.run {
        if (TweakTrial.default?.isActive == true || !RootManager.hasRoot()) return@run null
        // Кеш міг запам'ятати, що вузла ще немає.
        RootManager.clearNodeCaches()
        KernelControlEngine.invalidateGovernorTunables()
        apply(prefs, withZram = true, isLast, onZram = onZram)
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
        restoreStock(skipZram = kind == AUTO || ZRAM_KEYS.any(prefs::contains))
    }

    private suspend fun apply(
        prefs: SharedPreferences,
        withZram: Boolean,
        isLast: Boolean = true,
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

        onStep(Step.NODES)
        SavedNodeTweaks.default.apply(prefs, ::reject).forEach { result ->
            if (!result.ok) Log.w(TAG, "Saved tweak rejected: ${result.used} ${result.err}")
            count(result.ok)
        }
        withTimeoutOrNull(GROUP_TIMEOUT_MS) { GpuController.default.applySaved(prefs, ::reject) }
            ?.forEach { count(it.ok) } ?: count(false)

        // Відмови в решті твіків остаточні лише наприкінці.
        if (!isLast) rejected.clear()

        // Останнім: swapoff може тривати хвилини, і решта твіків не повинна його чекати.
        val chosen = if (withZram && !isZramDeferred(prefs)) savedZram(prefs) else ZramChoice()
        var isZramRebuilt = false
        // Поки буде ще одна звірка, чекати на систему тут не треба: до ZRAM дійде черга в ній.
        if (!chosen.isEmpty && (isLast || !Mmd.isSettingUp())) {
            onStep(Step.ZRAM)
            // Чого в наборі немає, повертаємо до початкового: два окремі swapoff тривали б удвічі довше.
            val stock = StockValues.default?.zram()
            val wanted = ZramChoice(chosen.algorithm ?: stock?.algorithm, chosen.sizeBytes ?: stock?.sizeBytes, chosen.secondary ?: stock?.secondary, chosen.dedup ?: stock?.dedup)
            // Без зовнішнього тайм-ауту: переривання між swapoff і swapon лишило б пристрій без swap.
            var result = rebuildZram(wanted, onZram)
            val chosenKeys = listOfNotNull(
                chosen.algorithm?.let { ZRAM_KEY }, chosen.sizeBytes?.let { ZRAM_SIZE_KEY }, chosen.secondary?.let { ZRAM_RECOMPRESSION_KEY },
                chosen.dedup?.let { ZRAM_DEDUP_KEY }
            )
            // Одного зі значень ядро не знає: решта від цього не гірша.
            val unknown = mutableSetOf<String>()
            var rest = wanted
            while (isLast) {
                val key = REFUSED_KEYS[result.err]?.takeIf { it in chosenKeys && it !in unknown } ?: break
                unknown += key
                reject(key)
                count(false)
                rest = when (key) {
                    ZRAM_KEY -> rest.copy(algorithm = stock?.algorithm)
                    ZRAM_SIZE_KEY -> rest.copy(sizeBytes = stock?.sizeBytes)
                    ZRAM_DEDUP_KEY -> rest.copy(dedup = null)
                    else -> rest.copy(secondary = stock?.secondary)
                }
                if (rest.isEmpty) break
                result = rebuildZram(rest, onZram)
            }
            val left = chosenKeys - unknown
            isZramRebuilt = result.ok && result.err != "noop_same_value"
            // Якщо невдалою була вже сама перебудова, повторювати її за пів хвилини не варто.
            if (!result.ok && !ZramManager.isTemporary(result.err) && (isLast || !ZramManager.isUntouched(result.err))) left.forEach(::reject)
            left.forEach { _ -> count(result.ok) }
        }

        // Без root не прочитати й переліків, з якими звіряємо вибір, тож тоді такі відмови нічого не означають.
        if (rejected.isNotEmpty() && RootManager.hasRoot()) TweakPrefs.refuse(prefs, rejected)
        onStep(Step.DONE)
        return Summary(applied, failed, isZramRebuilt = isZramRebuilt)
    }

    /**
     * Користувач змінив алгоритм ZRAM. Перебудова триває довго; якби за цей час перемкнувся профіль, вибір
     * зберігся б уже поверх нового набору.
     */
    suspend fun setZram(
        prefs: SharedPreferences,
        algorithm: String? = null,
        sizeBytes: Long? = null,
        secondary: String? = null,
        dedup: Boolean? = null,
        change: suspend (ZramChoice, suspend (ZramApplyStage, Int) -> Unit) -> RootManager.CmdResult = ZramManager.default::apply,
        onZram: suspend (ZramApplyStage, Int) -> Unit = { _, _ -> }
    ): RootManager.CmdResult = TweakQueue.run {
        // Відповідь на дотик має бути одразу; без нього про роботу каже вже перший крок самої перебудови.
        _zram.value = ZramProgress(ZramApplyStage.PREPARING, 0)
        // Решта вибору могла ще чекати на перезавантаження: застосуємо все однією перебудовою.
        val waiting = scheduledZram(prefs)
        val choice = ZramChoice(algorithm ?: waiting?.algorithm, sizeBytes ?: waiting?.sizeBytes, secondary ?: waiting?.secondary, dedup ?: waiting?.dedup)
        rebuildZram(choice, onZram, change).also { result ->
            val boot = bootCount()
            val isDeferred = !result.ok && ZramManager.isSwapTooFull(result.err) && boot > 0 && prefs.getBoolean(BootGuard.KEY_RUN_ON_BOOT, false)
            if (result.ok || isDeferred) prefs.edit(commit = true) {
                save(choice)
                if (isDeferred) putInt(KEY_ZRAM_DEFERRED, boot) else remove(KEY_ZRAM_DEFERRED)
            }
        }
    }

    /**
     * Лише зберігає вибір: після перезавантаження ZRAM майже порожній, і вимикати його швидко.
     *
     * @return false, якщо система не каже номера завантаження: тоді не відрізнити, чи воно вже відбулося.
     */
    suspend fun scheduleZram(prefs: SharedPreferences, choice: ZramChoice): Boolean = TweakQueue.run {
        val boot = bootCount()
        if (boot <= 0) return@run false
        if (!prefs.getBoolean(BootGuard.KEY_RUN_ON_BOOT, false)) BootGuard(prefs).setRunOnBoot(true, boot)
        prefs.edit(commit = true) {
            save(choice)
            putInt(KEY_ZRAM_DEFERRED, boot)
        }
        true
    }

    private fun SharedPreferences.Editor.save(choice: ZramChoice) {
        choice.algorithm?.let { putString(ZRAM_KEY, it) }
        choice.sizeBytes?.let { putString(ZRAM_SIZE_KEY, "$it") }
        choice.secondary?.let { putString(ZRAM_RECOMPRESSION_KEY, it) }
        choice.dedup?.let { putString(ZRAM_DEDUP_KEY, if (it) "1" else "0") }
    }

    private fun savedZram(prefs: SharedPreferences) = ZramChoice(
        prefs.getString(ZRAM_KEY, null)?.trim()?.ifEmpty { null },
        // Нечитабельне число ядру не підійде, тож про нього скаже сама перебудова.
        prefs.getString(ZRAM_SIZE_KEY, null)?.let { it.trim().toLongOrNull() ?: 0L },
        prefs.getString(ZRAM_RECOMPRESSION_KEY, null)?.trim()?.ifEmpty { null },
        prefs.getString(ZRAM_DEDUP_KEY, null)?.let { it == "1" }
    )

    /** Вибір, який чекає на перезавантаження. */
    fun scheduledZram(prefs: SharedPreferences): ZramChoice? = if (isZramDeferred(prefs)) savedZram(prefs) else null

    /** Вибір збережено, але застосується він після перезавантаження. */
    fun isZramDeferred(prefs: SharedPreferences): Boolean = prefs.getInt(KEY_ZRAM_DEFERRED, 0).let { it > 0 && it == bootCount() }

    /** Користувач вибрав набір. Те, чого в ньому немає, повертається до початкового. */
    suspend fun switchTo(prefs: SharedPreferences, tweaks: Map<String, String>, auto: AutoProfiles? = null): Summary = TweakQueue.run {
        val hadTweaks = TweakPrefs.savedCount(prefs) > 0
        TweakTrial.default?.drop()
        if (auto != null) {
            // Спершу власний вибір, і лише тоді новий: процес може зникнути між будь-якими двома записами.
            if (auto.active.value != null) TweakPrefs.replaceSaved(prefs, auto.base(prefs), begin(MANUAL))
            auto.holdManual()
        }
        TweakPrefs.replaceSaved(prefs, tweaks) {
            begin(MANUAL)()
            remove(KEY_ZRAM_DEFERRED)
        }
        val restored = restoreStock(skipZram = ZRAM_KEYS.any(tweaks::containsKey))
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
            val applied = tweaks - ZRAM_KEYS + base.filterKeys(ZRAM_KEYS::contains)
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
