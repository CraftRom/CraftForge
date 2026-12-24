package com.craftforge.app.util

import android.content.SharedPreferences
import android.util.Log
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

/** Перемикає профілі за умовами. Працює, доки активна корутина [run]. */
class AutoEngine(
    private val prefs: SharedPreferences,
    private val auto: AutoProfiles,
    private val profiles: TweakProfiles,
    private val states: Flow<DeviceState>,
    /** Поки користувач не відповів, чи залишити зміну, профіль не чіпаємо. */
    private val isTrialPending: Flow<Boolean>,
    private val onSwitched: (AutoChoice?) -> Unit = {},
    /** Не давати процесору заснути: з вимкненим екраном очікування й запис інакше обірвалися б на півдорозі. */
    private val keepAwake: (Boolean) -> Unit = {},
    private val settleMs: Long = SETTLE_MS,
    private val retryMs: Long = RETRY_MS,
    private val noRootRetryMs: Long = NO_ROOT_RETRY_MS
) {
    suspend fun run() {
        val choices = combine(states, auto.rules) { state, rules -> rules.choose(state) { profiles.resolve(it) != null } }
        combine(choices.distinctUntilChanged(), isTrialPending.distinctUntilChanged()) { choice, busy -> choice to busy }
            .collectLatest { (choice, busy) ->
                auto.wanted = choice
                if (busy) return@collectLatest
                while (!settleAndSwitch(choice)) pause()
                if (choice != null && choice == auto.active.value?.choice) {
                    delay(BootGuard.STABILITY_WINDOW_MS)
                    auto.markStable()
                }
            }
    }

    /** Без root чекаємо довше: кожна перевірка може показати запит root-менеджера. */
    private suspend fun pause() {
        delay(retryMs)
        withTimeoutOrNull(noRootRetryMs) { while (RootManager.rootState == false) delay(retryMs) }
    }

    private suspend fun settleAndSwitch(choice: AutoChoice?): Boolean {
        val isNeeded = choice != auto.active.value?.choice && (choice == null || choice != auto.held)
        if (isNeeded) keepAwake(true)
        try {
            // Екран чи застосунок часто змінюються на мить, а кожне перемикання — це десятки записів.
            delay(settleMs)
            return withContext(NonCancellable) { switchTo(choice) }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w("AutoEngine", "Unable to switch profile", e)
            return false
        } finally {
            if (isNeeded) keepAwake(false)
        }
    }

    /** @return false, якщо зараз перемкнути не можна й варто спробувати ще раз. */
    private suspend fun switchTo(choice: AutoChoice?): Boolean {
        if (choice != null && choice == auto.held) return true
        auto.held = null
        val now = auto.active.value
        if (choice == now?.choice) return true
        if (!RootManager.hasRoot()) return false
        val tweaks = choice?.let { profiles.resolve(it.profile, create = true) }
        if (choice != null && tweaks == null) return true
        TweakApplier.switchAuto(prefs, auto, choice, tweaks.orEmpty()) ?: return false
        onSwitched(choice)
        return true
    }

    private companion object {
        const val SETTLE_MS = 2_000L
        const val RETRY_MS = 30_000L
        const val NO_ROOT_RETRY_MS = 300_000L
    }
}
