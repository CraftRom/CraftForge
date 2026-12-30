package com.craftforge.app.ui.screens

import android.widget.Toast
import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.craftforge.app.R
import com.craftforge.app.service.LongTasks
import com.craftforge.app.ui.components.SmoothProgress
import com.craftforge.app.ui.theme.AppIcons
import com.craftforge.app.ui.theme.InfoCardStyles
import com.craftforge.app.ui.theme.SettingsNavigationRow
import com.craftforge.app.util.AppControlState
import com.craftforge.app.util.AppControls
import com.craftforge.app.util.AppOptimizer
import com.craftforge.app.util.AppUse
import com.craftforge.app.util.CrashLog
import com.craftforge.app.util.GameMode
import com.craftforge.app.util.GameState
import com.craftforge.app.util.StandbyBucket
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.plus
import kotlinx.coroutines.withContext

@get:StringRes
private val StandbyBucket.title: Int
    get() = when (this) {
        StandbyBucket.ACTIVE -> R.string.control_bucket_active
        StandbyBucket.WORKING_SET -> R.string.control_bucket_working
        StandbyBucket.FREQUENT -> R.string.control_bucket_frequent
        StandbyBucket.RARE -> R.string.control_bucket_rare
        StandbyBucket.RESTRICTED -> R.string.control_bucket_restricted
    }

/** Власний режим окремо не пропонуємо: його вмикає вибір роздільності. */
private val GAME_MODES = listOf(
    GameMode.STANDARD to R.string.control_game_standard,
    GameMode.PERFORMANCE to R.string.control_game_performance,
    GameMode.BATTERY to R.string.control_game_battery
)
private val GAME_SCALES = setOf(100, 90, 80, 70, 60, 50)

/** Спершу пояснення: з самої назви не видно, що саме зміниться. Компіляція застосунків, якими користувалися: корисна після оновлення прошивки. */
@Composable
internal fun OptimizeRow(packages: List<String>, styles: InfoCardStyles, optimizer: AppOptimizer = AppOptimizer.default) {
    val state by optimizer.state.collectAsStateWithLifecycle()
    val context = LocalContext.current.applicationContext
    var isAsking by rememberSaveable { mutableStateOf(false) }
    SettingsNavigationRow(
        title = stringResource(if (state.isRunning) R.string.optimize_stop else R.string.optimize_title),
        subtitle = when {
            state.isRunning -> stringResource(R.string.optimize_progress, state.done, state.total)
            state.total == 0 -> stringResource(R.string.optimize_text)
            state.done < state.total -> stringResource(R.string.optimize_stopped, state.done, state.total)
            state.failed > 0 -> stringResource(R.string.optimize_done_failed, state.done - state.failed, state.failed)
            else -> stringResource(R.string.optimize_done, state.done)
        },
        styles = styles, icon = AppIcons.Better, enabled = state.isRunning || packages.isNotEmpty()
    ) { if (state.isRunning) optimizer.stop() else isAsking = true }
    if (isAsking) ConfirmDialog(R.string.optimize_title, stringResource(R.string.optimize_about, packages.size), R.string.optimize_start, { isAsking = false }) {
        isAsking = false
        optimizer.start(tweakScope + Dispatchers.IO, packages) { work -> LongTasks.run(context, R.string.optimize_running, work) }
    }
    if (state.isRunning) SmoothProgress(state.done.toFloat() / state.total, Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp))
}

/** Дії у вікні застосунку. Для потрібних телефону застосунків їх немає. */
@Composable
internal fun AppControlRows(item: AppUse, controls: AppControls) {
    val app = LocalContext.current.applicationContext
    val resources = LocalResources.current
    var state by remember(item.key) { mutableStateOf<AppControlState?>(null) }
    var isBusy by remember(item.key) { mutableStateOf(false) }
    var isStopping by remember(item.key) { mutableStateOf(false) }
    var changes by remember(item.key) { mutableIntStateOf(0) }
    LaunchedEffect(item.key, changes) {
        state = CrashLog.loadOrNull("AppControls") { controls.read(item.packages) }
        isBusy = false
    }
    val now = state ?: return

    fun change(@StringRes done: Int?, action: () -> String?) {
        isBusy = true
        // Дія має завершитися, навіть якщо закрити вікно.
        tweakScope.launch {
            try {
                val error = withContext(Dispatchers.IO) { action() }
                val text = if (error != null) resources.getString(R.string.apps_failed, item.name.orEmpty(), error) else done?.let(resources::getString)
                if (text != null) Toast.makeText(app, text, Toast.LENGTH_LONG).show()
            } finally {
                changes++
            }
        }
    }

    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        now.bucket?.let { current ->
            Text(stringResource(R.string.control_bucket), style = MaterialTheme.typography.titleSmall)
            Text(stringResource(R.string.control_bucket_text), style = MaterialTheme.typography.bodySmall)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                StandbyBucket.entries.forEach { bucket ->
                    FilterChip(
                        bucket == current, { if (bucket != current) change(null) { controls.setBucket(item.packages, bucket) } },
                        { Text(stringResource(bucket.title)) }, enabled = !isBusy
                    )
                }
            }
        }
        now.game?.let { game ->
            GameRows(game, isBusy, { change(null) { controls.setGameMode(item.packages, it) } }) { change(R.string.control_game_reopen) { controls.setGameScale(item.packages, it) } }
        }
        now.isDataRestricted?.let { isRestricted ->
            TextButton({ change(null) { controls.setDataRestricted(item.packages, !isRestricted) } }, enabled = !isBusy) {
                Text(stringResource(if (isRestricted) R.string.control_data_allow else R.string.control_data_restrict))
            }
        }
        TextButton({ isStopping = true }, enabled = !isBusy) { Text(stringResource(R.string.control_stop)) }
    }

    if (isStopping) AlertDialog(
        onDismissRequest = { isStopping = false },
        title = { Text(stringResource(R.string.control_stop_title, item.name.orEmpty())) },
        text = { Text(stringResource(R.string.control_stop_text)) },
        confirmButton = {
            TextButton({
                isStopping = false
                change(R.string.control_stopped) { controls.stop(item.packages) }
            }) { Text(stringResource(R.string.control_stop_confirm)) }
        },
        dismissButton = { TextButton({ isStopping = false }) { Text(stringResource(R.string.common_cancel)) } }
    )
}

@Composable
private fun GameRows(game: GameState, isBusy: Boolean, onMode: (GameMode) -> Unit, onScale: (Int) -> Unit) {
    Text(stringResource(R.string.control_game), style = MaterialTheme.typography.titleSmall)
    Text(stringResource(R.string.control_game_text), style = MaterialTheme.typography.bodySmall)
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        GAME_MODES.filter { (mode, _) -> mode == GameMode.STANDARD || mode in game.available }.forEach { (mode, title) ->
            FilterChip(mode == game.mode, { if (mode != game.mode) onMode(mode) }, { Text(stringResource(title)) }, enabled = !isBusy)
        }
    }
    if (GameMode.CUSTOM !in game.available) return
    Text(stringResource(R.string.control_game_scale), style = MaterialTheme.typography.titleSmall)
    Text(stringResource(R.string.control_game_scale_text), style = MaterialTheme.typography.bodySmall)
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        // Значення, задане деінде, теж показуємо.
        (GAME_SCALES + game.scalePercent).sortedDescending().forEach { percent ->
            FilterChip(
                percent == game.scalePercent, { if (percent != game.scalePercent) onScale(percent) },
                { Text(stringResource(R.string.control_game_percent, percent)) }, enabled = !isBusy
            )
        }
    }
}
