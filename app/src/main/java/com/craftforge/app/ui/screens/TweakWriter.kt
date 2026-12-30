package com.craftforge.app.ui.screens

import android.content.Context
import android.content.SharedPreferences
import android.widget.Toast
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import androidx.core.content.edit
import com.craftforge.app.R
import com.craftforge.app.service.TweaksService
import com.craftforge.app.util.CrashLog
import com.craftforge.app.util.RootManager
import com.craftforge.app.util.TweakPrefs
import com.craftforge.app.util.TweakQueue
import com.craftforge.app.util.TweakTrial
import com.craftforge.app.util.ZramManager
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

/**
 * Живе довше за екран: якщо вийти одразу після вибору, ядро вже прийме значення, тож його треба
 * й зберегти, інакше після перезавантаження твік мовчки зникне.
 */
internal val tweakScope = CoroutineScope(
    SupervisorJob() + Dispatchers.Main.immediate + CrashLog.handler("Action") { onTweakFailed() }
)

/** Дія обірвалася через помилку в самому застосунку; задає застосунок під час запуску. */
@Volatile
internal var onTweakFailed: () -> Unit = {}

/** Виняток стає звичайною відмовою, інакше екран так і чекав би на відповідь. */
internal fun failedResult(error: Throwable): RootManager.CmdResult {
    if (error is CancellationException) throw error
    CrashLog.record("Tweak", error)
    return RootManager.CmdResult(-1, "", error.message ?: error.javaClass.simpleName)
}

/** Відмову системи показуємо: перемикач інакше просто не ввімкнувся б без пояснень. */
internal fun startTweaksService(context: Context) {
    if (!TweaksService.start(context)) Toast.makeText(context.applicationContext, R.string.start_failed_title, Toast.LENGTH_LONG).show()
}

/** Стежить за збереженими твіками: їх змінюють і плитка, і служба, і дія, розпочата до повороту екрана. */
@Composable
internal fun <T> rememberFromPrefs(prefs: SharedPreferences, read: () -> T): MutableState<T> {
    val state = remember(prefs) { mutableStateOf(read()) }
    DisposableEffect(prefs) {
        val listener = SharedPreferences.OnSharedPreferenceChangeListener { _, _ -> state.value = read() }
        prefs.registerOnSharedPreferenceChangeListener(listener)
        state.value = read()
        onDispose { prefs.unregisterOnSharedPreferenceChangeListener(listener) }
    }
    return state
}

/** У черзі працює лише запис. Після виходу з неї результат обробляє потік виклику. */
internal suspend fun <T> runGuardedTweak(action: suspend () -> T): T =
    TweakQueue.run { TweakTrial.guarded(action) }

/** Викликати з головного потоку: саме тоді місце в черзі займається в порядку натискань. */
internal fun launchTweak(action: suspend () -> Unit) {
    tweakScope.launch { runGuardedTweak(action) }
}

/**
 * Спільний сценарій для екранів налаштувань: запис поза головним потоком, перевірка, що ядро
 * прийняло значення, збереження для автозастосування лише в разі успіху.
 */
class TweakWriter(
    private val context: Context,
    private val scope: CoroutineScope,
    private val prefs: SharedPreferences
) {
    /**
     * @param forget твіки, які ядро скидає разом із цим записом: збережене вже не відповідало б дійсності.
     * @param onActual отримує те, що після запису насправді є в ядрі, — і в разі успіху, і в разі відмови.
     */
    fun write(
        label: String,
        paths: List<String>,
        value: String,
        prefKey: String,
        forget: Set<String> = emptySet(),
        onActual: (String) -> Unit
    ) {
        if (paths.isEmpty()) return onActual("")
        var actual = ""
        run(label, prefKey, value, onFailure = { onActual(actual) }, onSuccess = { onActual(actual) }, save = {
            prefs.edit {
                forget.forEach(::remove)
                putString(prefKey, value)
            }
        }) {
            RootManager.writeGroup(paths.map { it to value }).also {
                actual = RootManager.readNode(paths.first(), forceRefresh = true).orEmpty()
            }
        }
    }

    fun run(
        label: String,
        prefKey: String,
        prefValue: String,
        onFailure: () -> Unit,
        onSuccess: () -> Unit = {},
        save: () -> Unit = { prefs.edit { putString(prefKey, prefValue) } },
        action: suspend () -> List<RootManager.CmdResult>
    ) {
        scope.launch {
            val results = runGuardedTweak {
                runCatching { action() }.getOrElse { listOf(failedResult(it)) }.also { results -> if (results.isNotEmpty() && results.all { it.ok }) save() }
            }
            val failed = results.firstOrNull { !it.ok }
            if (failed == null && results.isNotEmpty()) {
                onSuccess()
            } else {
                onFailure()
                val reason = context.kernelFailure(failed?.err.orEmpty())
                Toast.makeText(context, context.getString(R.string.tweak_apply_failed, label, reason), Toast.LENGTH_LONG).show()
            }
        }
    }
}

@Composable
fun rememberTweakWriter(): TweakWriter {
    val context = LocalContext.current
    return remember(context) {
        TweakWriter(context.applicationContext, tweakScope, TweakPrefs.open(context))
    }
}

internal fun Context.kernelFailure(reason: String): String {
    val error = reason.lowercase()
    val id = when {
        error.startsWith("swap_recovery_failed") -> R.string.probe_swap_recovery_failed
        error.startsWith("rollback_failed") || "rollback:" in error -> R.string.probe_restore_failed
        error == "zram_config_protected" -> R.string.zram_config_protected
        error == "cpu_protected" -> R.string.cpu_offline_protected
        error == "thermal_protected" -> R.string.cpu_thermal_subtitle
        error == "storage_changed" -> R.string.storage_changed
        error == "mmd_setup_running" -> R.string.zram_setup_running
        error == "memory_unavailable" -> R.string.zram_memory_unavailable
        error == "guard_unavailable" -> R.string.probe_guard_unavailable
        error == "timeout" || error == "swapoff_timeout" -> R.string.probe_timeout
        error == "algorithm_not_supported" || error == ZramManager.REASON_RECOMPRESSION_UNSUPPORTED -> R.string.probe_invalid_node
        error in setOf("no_unique_active_zram", "zram_device_changed", "zram_device_missing") -> R.string.probe_swap_unavailable
        error == "no_su" || error == "shell_dead" || "shell_closed" in error -> R.string.probe_lost_root
        "enoent" in error || "no such file" in error || "node_missing" in error || "node_unreadable" in error -> R.string.probe_lost_node
        listOf("eacces", "erofs", "permission denied", "read-only", "operation not permitted").any { it in error } -> R.string.probe_locked_node
        "ebusy" in error || "busy" in error -> R.string.probe_busy_node
        "einval" in error || "invalid argument" in error || "unknown_frequency" in error -> R.string.probe_invalid_node
        "readback_mismatch" in error -> R.string.probe_failed_verify
        error.isBlank() -> R.string.common_unknown
        else -> return reason.take(256)
    }
    return getString(id)
}
