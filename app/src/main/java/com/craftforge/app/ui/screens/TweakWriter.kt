package com.craftforge.app.ui.screens

import android.content.Context
import android.content.SharedPreferences
import android.widget.Toast
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import androidx.core.content.edit
import com.craftforge.app.R
import com.craftforge.app.util.RootManager
import com.craftforge.app.util.TweakPrefs
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/**
 * Живе довше за екран: якщо вийти одразу після вибору, ядро вже прийме значення, тож його треба
 * й зберегти, інакше після перезавантаження твік мовчки зникне.
 */
internal val tweakScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

/**
 * Спільний сценарій для екранів налаштувань: запис поза головним потоком, перевірка, що ядро
 * прийняло значення, збереження для автозастосування лише в разі успіху, інакше відкат UI.
 */
class TweakWriter(
    private val context: Context,
    private val scope: CoroutineScope,
    private val prefs: SharedPreferences
) {
    /** Швидкі послідовні вибори мають записатися в тому ж порядку. */
    private val order = Mutex()

    fun write(
        label: String,
        paths: List<String>,
        value: String,
        prefKey: String,
        onFailure: () -> Unit
    ) {
        if (paths.isEmpty()) return onFailure()
        run(label, prefKey, value, onFailure) { paths.map { RootManager.writeNode(it, value) } }
    }

    fun run(
        label: String,
        prefKey: String,
        prefValue: String,
        onFailure: () -> Unit,
        onSuccess: () -> Unit = {},
        action: suspend () -> List<RootManager.CmdResult>
    ) {
        scope.launch {
            val results = order.withLock { withContext(Dispatchers.IO) { action() } }
            val failed = results.firstOrNull { !it.ok }
            if (failed == null && results.isNotEmpty()) {
                prefs.edit { putString(prefKey, prefValue) }
                onSuccess()
            } else {
                onFailure()
                val reason = failed?.err.orEmpty().ifBlank { context.getString(R.string.common_unknown) }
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
