package com.craftforge.app.util

import com.craftforge.app.shell.Privileged
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

/** @param failed скільки застосунків система відмовилася компілювати. */
data class OptimizeState(val done: Int = 0, val total: Int = 0, val failed: Int = 0, val isRunning: Boolean = false)

/**
 * Компілює застосунки за тим, як ними користувалися: те саме система робить уночі під час заряджання. Триває хвилини,
 * тому не залежить від екрана. Готове система пропускає сама.
 */
class AppOptimizer internal constructor(private val exec: (String) -> RootManager.CmdResult) {
    private val _state = MutableStateFlow(OptimizeState())
    val state: StateFlow<OptimizeState> = _state.asStateFlow()
    private var job: Job? = null

    /** @param keepAlive виконує роботу так, щоб система не заморозила згорнутий застосунок. */
    @Synchronized
    fun start(scope: CoroutineScope, packages: List<String>, keepAlive: suspend (suspend () -> Unit) -> Unit = { it() }) {
        if (_state.value.isRunning || packages.isEmpty()) return
        _state.value = OptimizeState(total = packages.size, isRunning = true)
        job = scope.launch {
            keepAlive {
                for (name in packages) {
                    if (!isActive) break
                    val result = exec("cmd package compile -m speed-profile ${RootManager.shellQuote(name)} 2>&1")
                    val isOk = result.ok && "Success" in result.out
                    _state.value = _state.value.run { copy(done = done + 1, failed = if (isOk) failed else failed + 1) }
                }
            }
        }.also { started ->
            // Не finally: зупинене ще до початку до нього не дійшло б, і зупинка тривала б вічно.
            started.invokeOnCompletion { _state.value = _state.value.copy(isRunning = false) }
        }
    }

    /** Застосунок, який компілюється зараз, система доробить. */
    @Synchronized
    fun stop() {
        job?.cancel()
    }

    companion object {
        /** Великий застосунок на слабкому телефоні компілюється кілька хвилин. */
        private const val TIMEOUT_SEC = 300L
        val default = AppOptimizer { Privileged.execLong(it, TIMEOUT_SEC) }
    }
}
