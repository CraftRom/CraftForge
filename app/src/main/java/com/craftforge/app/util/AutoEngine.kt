package com.craftforge.app.util

import android.content.SharedPreferences
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.withContext

/** Перемикає профілі за умовами. Працює, доки активна корутина [run]. */
class AutoEngine(
    private val prefs: SharedPreferences,
    private val auto: AutoProfiles,
    private val profiles: TweakProfiles,
    private val states: Flow<DeviceState>,
    /** Поки користувач не відповів, чи залишити зміну, профіль не чіпаємо. */
    private val isTrialPending: Flow<Boolean>,
    private val onSwitched: (AutoChoice?) -> Unit = {},
    private val settleMs: Long = SETTLE_MS
) {
    suspend fun run() {
        val choices = combine(states, auto.rules) { state, rules -> rules.choose(state) { profiles.resolve(it) != null } }
        combine(choices.distinctUntilChanged(), isTrialPending.distinctUntilChanged()) { choice, busy -> choice to busy }
            .collectLatest { (choice, busy) ->
                auto.wanted = choice
                if (busy) return@collectLatest
                // Екран чи застосунок часто змінюються на мить, а кожне перемикання — це десятки записів.
                delay(settleMs)
                withContext(NonCancellable) { switchTo(choice) }
            }
    }

    private suspend fun switchTo(choice: AutoChoice?) {
        if (choice != null && choice == auto.held) return
        auto.held = null
        val now = auto.active.value
        if (choice == now?.choice || !RootManager.hasRoot()) return
        val tweaks = choice?.let { profiles.resolve(it.profile, create = true) }
        if (choice != null && tweaks == null) return
        if (TweakApplier.switchAuto(prefs, auto, choice, tweaks.orEmpty()) != null) onSwitched(choice)
    }

    private companion object {
        const val SETTLE_MS = 2_000L
    }
}
