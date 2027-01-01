package com.craftforge.app.ui.screens

import android.content.Context
import android.text.format.DateUtils
import android.text.format.Formatter
import android.widget.Toast
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.craftforge.app.R
import com.craftforge.app.service.LongTasks
import com.craftforge.app.ui.theme.AppIcons
import com.craftforge.app.ui.theme.InfoCardStyles
import com.craftforge.app.ui.theme.SettingsBadgeRow
import com.craftforge.app.ui.theme.SettingsDivider
import com.craftforge.app.ui.theme.SettingsNavigationRow
import com.craftforge.app.ui.theme.StyledBlockCard
import com.craftforge.app.util.StorageCare
import com.craftforge.app.util.StorageState
import com.craftforge.app.util.TrimResult
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Стан файлової системи й ручне очищення вільних блоків. Потрібен root або Shizuku; сегменти видно лише з root. */
@Composable
internal fun StorageCareCard(styles: InfoCardStyles, care: StorageCare = StorageCare.default) {
    val app = LocalContext.current.applicationContext
    var state by remember { mutableStateOf<StorageState?>(null) }
    val isTrimming by care.isTrimming.collectAsStateWithLifecycle()

    LaunchedEffect(isTrimming) { if (!isTrimming) state = withContext(Dispatchers.IO) { care.read() } }

    StyledBlockCard(title = stringResource(R.string.care_title), styles = styles) {
        state?.let { known ->
            val rows = listOfNotNull(
                Triple(R.string.care_file_system, R.string.care_file_system_help, known.fileSystem.uppercase()),
                known.freeBytes?.let { Triple(R.string.care_free, R.string.care_free_help, Formatter.formatShortFileSize(app, it)) },
                known.dirtyBytes?.let { Triple(R.string.care_dirty, R.string.care_dirty_help, Formatter.formatShortFileSize(app, it)) },
                known.writtenKb?.let { Triple(R.string.care_written, R.string.care_written_help, Formatter.formatShortFileSize(app, it * 1024)) },
                known.maintainedMs?.let {
                    Triple(R.string.care_maintained, R.string.care_maintained_help, DateUtils.formatDateTime(app, it, DateUtils.FORMAT_SHOW_DATE or DateUtils.FORMAT_SHOW_TIME or DateUtils.FORMAT_ABBREV_ALL))
                }
            )
            rows.forEach { (title, help, value) ->
                SettingsBadgeRow(stringResource(title), stringResource(help), value, isRooted = true, styles = styles)
                SettingsDivider(styles)
            }
        }
        SettingsNavigationRow(
            title = stringResource(R.string.care_trim),
            subtitle = stringResource(if (isTrimming) R.string.care_trimming else R.string.care_trim_help),
            styles = styles,
            icon = AppIcons.Storage,
            enabled = !isTrimming
        ) { trim(app, care) }
    }
}

/** Живе довше за екран: очищення може тривати кілька хвилин. */
private fun trim(app: Context, care: StorageCare) {
    tweakScope.launch {
        val result = LongTasks.run(app, R.string.care_trimming) { withContext(Dispatchers.IO) { care.trim() } } ?: return@launch
        val text = when (result) {
            is TrimResult.Done ->
                if (result.bytes > 0) app.getString(R.string.care_done, Formatter.formatShortFileSize(app, result.bytes)) else app.getString(R.string.care_done_nothing)
            TrimResult.Unknown -> app.getString(R.string.care_done_unknown)
            TrimResult.Slow -> app.getString(R.string.care_slow)
            TrimResult.Failed -> app.getString(R.string.care_failed)
        }
        Toast.makeText(app, text, Toast.LENGTH_LONG).show()
    }
}
