package com.craftforge.app.ui.components

import android.content.ClipData
import android.content.ClipboardManager
import android.os.Build
import android.widget.Toast
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onLongClick
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.craftforge.app.R
import com.craftforge.app.data.CoreLoad
import com.craftforge.app.data.DeviceInfoItem
import com.craftforge.app.data.DeviceInfoSection
import com.craftforge.app.data.LiveSeries
import com.craftforge.app.ui.theme.InfoCardStyles
import com.craftforge.app.ui.theme.SettingsDivider
import com.craftforge.app.ui.theme.StyledBlockCard
import com.craftforge.app.ui.theme.infoCardStyles

/** Довше значення праворуч стиснулося б у вузький стовпчик, тож переносимо його під назву. */
private const val INLINE_VALUE_CHARS = 24
private const val COLLAPSE_OVER = 12
private const val COLLAPSED_ROWS = 5
private const val CORES_WIDE_DP = 560

/** Рядок «назва — значення». Довге натискання копіює значення. */
@Composable
fun InfoRow(label: String, value: String, styles: InfoCardStyles = infoCardStyles()) {
    val context = LocalContext.current
    val valueColor = if (value == stringResource(R.string.permission_missing)) MaterialTheme.colorScheme.error else styles.valueTextColor
    val haptics = LocalHapticFeedback.current
    val copyLabel = stringResource(R.string.info_copy)
    val copy by rememberUpdatedState {
        haptics.performHapticFeedback(HapticFeedbackType.LongPress)
        context.getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText(label, value))
        // Від Android 13 система сама показує, що скопійовано.
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) {
            Toast.makeText(context, R.string.info_copied, Toast.LENGTH_SHORT).show()
        }
    }
    // Не combinedClickable: той озвучував би й підсвічував звичайне натискання, яке нічого не робить.
    val row = Modifier
        .fillMaxWidth()
        .pointerInput(Unit) { detectTapGestures(onLongPress = { copy() }) }
        .semantics(mergeDescendants = true) { onLongClick(copyLabel) { copy(); true } }
        .heightIn(min = 48.dp)
        .padding(horizontal = 16.dp, vertical = 10.dp)

    if (value.length <= INLINE_VALUE_CHARS) {
        Row(row, horizontalArrangement = Arrangement.spacedBy(16.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(label, Modifier.weight(1f), styles.mutedTextColor, style = MaterialTheme.typography.bodySmall)
            Text(value, color = valueColor, style = MaterialTheme.typography.labelLarge, textAlign = TextAlign.End)
        }
    } else {
        Column(row, verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(label, color = styles.mutedTextColor, style = MaterialTheme.typography.bodySmall)
            Text(value, color = valueColor, style = MaterialTheme.typography.labelLarge)
        }
    }
}

/** Картка з рядками. Довгий перелік (датчики) спершу згорнуто. */
@Composable
fun InfoSectionCard(section: DeviceInfoSection, styles: InfoCardStyles = infoCardStyles()) {
    val isLong = section.items.size > COLLAPSE_OVER
    var isExpanded by rememberSaveable(section.title) { mutableStateOf(false) }
    val visible = if (isLong && !isExpanded) section.items.take(COLLAPSED_ROWS) else section.items
    StyledBlockCard(title = section.title, styles = styles) {
        Column(Modifier.animateContentSize()) {
            visible.forEachIndexed { index, item ->
                if (index > 0) SettingsDivider(styles)
                InfoRow(item.label, item.value, styles)
            }
            if (isLong) {
                SettingsDivider(styles)
                Text(
                    text = if (isExpanded) stringResource(R.string.info_show_less) else stringResource(R.string.info_show_all, section.items.size),
                    color = styles.accentColor,
                    style = MaterialTheme.typography.labelLarge,
                    textAlign = TextAlign.Center,
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable(role = Role.Button) { isExpanded = !isExpanded }
                        .padding(vertical = 14.dp)
                )
            }
        }
    }
}

@Composable
fun InfoSectionCard(title: String, rows: List<Pair<String, String>>, styles: InfoCardStyles = infoCardStyles()) =
    InfoSectionCard(DeviceInfoSection(title, rows.map { (label, value) -> DeviceInfoItem(label, value) }), styles)

/** Поточне значення великим шрифтом і його історія. [series] має містити хоча б один вимір. */
@Composable
fun MetricCard(
    title: String,
    value: String,
    note: String,
    series: LiveSeries,
    format: (Float) -> String,
    range: ClosedFloatingPointRange<Float> = PERCENT_RANGE,
    color: Color = MaterialTheme.colorScheme.primary,
    styles: InfoCardStyles = infoCardStyles()
) {
    StyledBlockCard(title = title, styles = styles) {
        Column(
            Modifier
                .fillMaxWidth()
                .clearAndSetSemantics { contentDescription = listOf(title, value, note).filter(String::isNotEmpty).joinToString(", ") }
                .padding(16.dp)
        ) {
            Row(verticalAlignment = Alignment.Bottom, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(value, color = styles.titleTextColor, style = MaterialTheme.typography.headlineSmall)
                Text(
                    note,
                    Modifier.weight(1f).padding(bottom = 3.dp),
                    styles.mutedTextColor,
                    style = MaterialTheme.typography.bodySmall,
                    textAlign = TextAlign.End
                )
            }
            LiveChart(series, color, Modifier.padding(top = 12.dp, bottom = 8.dp).height(96.dp), range)
            Text(
                stringResource(R.string.chart_min_max, format(series.points.min()), format(series.points.max())),
                color = styles.mutedTextColor,
                style = MaterialTheme.typography.bodySmall
            )
        }
    }
}

/** Кільцева шкала з підписами під нею. */
@Composable
fun GaugeColumn(label: String, note: String, percent: Int?, color: Color, modifier: Modifier = Modifier, styles: InfoCardStyles = infoCardStyles()) {
    Column(modifier.semantics(mergeDescendants = true) {}, horizontalAlignment = Alignment.CenterHorizontally) {
        RingGauge(percent, color)
        Text(label, Modifier.padding(top = 10.dp), styles.titleTextColor, style = MaterialTheme.typography.labelLarge, textAlign = TextAlign.Center)
        Text(note, color = styles.mutedTextColor, style = MaterialTheme.typography.bodySmall, textAlign = TextAlign.Center)
    }
}

@Composable
fun LevelRow(label: String, note: String, percent: Int, color: Color, styles: InfoCardStyles = infoCardStyles()) {
    Column(Modifier.fillMaxWidth().semantics(mergeDescendants = true) {}.padding(16.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(label, Modifier.weight(1f), styles.titleTextColor, style = MaterialTheme.typography.titleSmall)
            Text("$percent%", color = styles.titleTextColor, style = MaterialTheme.typography.labelLarge)
        }
        LevelBar(percent, color, Modifier.padding(top = 10.dp, bottom = 8.dp))
        Text(note, color = styles.mutedTextColor, style = MaterialTheme.typography.bodySmall)
    }
}

/** Частота кожного ядра відносно його власного максимуму: інакше малі ядра здавалися б незавантаженими. */
@Composable
fun CoresCard(cores: List<CoreLoad>, styles: InfoCardStyles = infoCardStyles()) {
    val slide = if (cores.any { it.frequency.hasMotion }) rememberSlide(cores.maxOf { it.frequency.tick }) else null
    StyledBlockCard(title = stringResource(R.string.detail_core_usage), styles = styles) {
        Text(
            stringResource(R.string.cpu_frequency_note),
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 4.dp),
            color = styles.mutedTextColor,
            style = MaterialTheme.typography.bodySmall
        )
        BoxWithConstraints(Modifier.fillMaxWidth().padding(12.dp)) {
            val columns = if (maxWidth >= CORES_WIDE_DP.dp) 4 else 2
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                cores.withIndex().chunked(columns).forEach { row ->
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        row.forEach { (index, core) -> CoreTile(index, core, styles, Modifier.weight(1f), slide) }
                        repeat(columns - row.size) { Spacer(Modifier.weight(1f)) }
                    }
                }
            }
        }
    }
}

@Composable
private fun CoreTile(index: Int, core: CoreLoad, styles: InfoCardStyles, modifier: Modifier, slide: State<Float>?) {
    val hasReading = core.mhz > 0
    val value = if (hasReading) "${core.mhz} MHz" else stringResource(R.string.common_unavailable)
    val limit = if (core.maxMhz > 0) stringResource(R.string.core_max, core.maxMhz) else stringResource(R.string.cpu_unknown_limit)
    val ceiling = maxOf(core.maxMhz.toFloat(), core.frequency.points.maxOrNull() ?: 1f)
    Column(
        modifier
            .clip(RoundedCornerShape(12.dp))
            .background(styles.chartBackgroundColor)
            .clearAndSetSemantics { contentDescription = "CPU $index, $value, $limit" }
            .padding(12.dp)
    ) {
        Text("CPU $index", color = styles.mutedTextColor, style = MaterialTheme.typography.bodySmall)
        Text(value, color = if (hasReading) styles.titleTextColor else styles.mutedTextColor, style = MaterialTheme.typography.titleSmall)
        LiveChart(
            core.frequency, styles.accentColor, Modifier.padding(vertical = 6.dp).height(48.dp),
            range = 0f..ceiling, sharedSlide = slide
        )
        Text(limit, color = styles.mutedTextColor, style = MaterialTheme.typography.bodySmall)
    }
}

/** Обриси карток, поки дані збираються: зміст з'являється на тих самих місцях, без стрибка. */
@Composable
fun LoadingCards(styles: InfoCardStyles = infoCardStyles()) {
    val transition = rememberInfiniteTransition(label = "loading")
    val alpha = transition.animateFloat(0.4f, 1f, infiniteRepeatable(tween(900), RepeatMode.Reverse), label = "alpha")
    val description = stringResource(R.string.common_loading)
    Column(Modifier.fillMaxWidth().clearAndSetSemantics { contentDescription = description }.graphicsLayer { this.alpha = alpha.value }) {
        repeat(2) {
            StyledBlockCard(title = "", styles = styles) {
                repeat(4) { row ->
                    if (row > 0) SettingsDivider(styles)
                    Row(Modifier.fillMaxWidth().height(48.dp).padding(horizontal = 16.dp), verticalAlignment = Alignment.CenterVertically) {
                        Placeholder(0.35f, styles)
                        Spacer(Modifier.weight(1f))
                        Placeholder(0.4f, styles)
                    }
                }
            }
        }
    }
}

@Composable
private fun Placeholder(width: Float, styles: InfoCardStyles) = Box(
    Modifier.fillMaxWidth(width).height(12.dp).clip(RoundedCornerShape(6.dp)).background(styles.progressTrackColor)
)
