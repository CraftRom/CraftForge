package com.craftforge.app.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.BatteryChargingFull
import androidx.compose.material.icons.filled.Storage
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.craftforge.app.R
import com.craftforge.app.data.DeviceInfoItem
import com.craftforge.app.data.models.BatteryData
import com.craftforge.app.data.models.RamData
import com.craftforge.app.data.models.StorageData
import com.craftforge.app.ui.theme.InfoCardStyles
import com.craftforge.app.ui.theme.InfoRowStyled
import com.craftforge.app.ui.theme.RamGraphCompose
import com.craftforge.app.ui.theme.infoCardStyles

@Composable
fun InfoProgressBar(progress: Float, styles: InfoCardStyles, modifier: Modifier = Modifier) {
    LinearProgressIndicator(
        progress = { progress },
        modifier = modifier
            .height(4.dp)
            .clip(RoundedCornerShape(2.dp)),
        color = styles.accentColor,
        trackColor = styles.progressTrackColor,
        strokeCap = StrokeCap.Round
    )
}

@Composable
fun InfoBlock(
    title: String,
    icon: ImageVector?,
    contentPadding: Dp = 12.dp,
    styles: InfoCardStyles = infoCardStyles(),
    content: @Composable () -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .border(
                width = 1.dp,
                color = styles.accentColor.copy(alpha = 0.2f),
                shape = RoundedCornerShape(styles.cardCornerRadius)
            )
            .clip(RoundedCornerShape(styles.cardCornerRadius))
            .background(styles.cardBackgroundColor)
            .padding(contentPadding),
        verticalAlignment = Alignment.CenterVertically
    ) {
        icon?.let {
            Box(
                modifier = Modifier
                    .size(36.dp)
                    .clip(RoundedCornerShape(8.dp))
                    .background(styles.accentColor.copy(alpha = 0.15f))
                    .padding(6.dp),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = it,
                    contentDescription = title,
                    tint = styles.accentColor,
                    modifier = Modifier.size(20.dp)
                )
            }
            Spacer(modifier = Modifier.width(12.dp))
        }

        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = title,
                fontSize = styles.titleFontSize,
                fontWeight = FontWeight.Bold,
                color = styles.titleTextColor
            )
            Spacer(modifier = Modifier.height(4.dp))
            content()
        }
    }
}

@Composable
fun RamInfoBlock(data: RamData, styles: InfoCardStyles = infoCardStyles()) {
    InfoBlock(title = stringResource(R.string.block_ram), icon = null, contentPadding = styles.cardPadding, styles = styles) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.Top
        ) {
            Text(
                text = stringResource(R.string.block_ram_total, data.totalMb),
                fontSize = styles.rowFontSize,
                fontWeight = FontWeight.Bold,
                color = styles.titleTextColor
            )
            Text(
                text = stringResource(R.string.block_ram_used, data.usedMb, data.usedPercent),
                fontSize = styles.rowFontSize,
                color = styles.valueTextColor
            )
        }
        Spacer(modifier = Modifier.height(8.dp))
        Column(modifier = Modifier.fillMaxWidth()) {
            RamGraphCompose(
                history = data.history,
                styles = styles,
                modifier = Modifier
                    .fillMaxWidth()
                    .height(80.dp)
            )
            Spacer(modifier = Modifier.height(4.dp))
            Text(
                text = stringResource(R.string.block_ram_free, data.freeMb),
                fontSize = styles.rowFontSize,
                color = styles.labelTextColor,
                modifier = Modifier.align(Alignment.End)
            )
        }
    }
}

@Composable
fun StorageInfoBlock(data: StorageData, styles: InfoCardStyles = infoCardStyles()) {
    val progress = if (data.totalGb > 0) data.usedPercent / 100f else 0f
    InfoBlock(title = stringResource(R.string.block_storage), icon = Icons.Default.Storage, styles = styles) {
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
            InfoProgressBar(progress = progress, styles = styles, modifier = Modifier.weight(1f))
            Spacer(modifier = Modifier.width(6.dp))
            Text(
                text = "${data.usedPercent}%",
                fontSize = styles.titleFontSize,
                fontWeight = FontWeight.Bold,
                color = styles.valueTextColor
            )
        }
        Spacer(modifier = Modifier.height(2.dp))
        Text(
            text = stringResource(R.string.block_storage_free, data.freeGb, data.totalGb),
            fontSize = styles.rowFontSize,
            color = styles.labelTextColor
        )
    }
}

@Composable
fun BatteryInfoBlock(data: BatteryData, styles: InfoCardStyles = infoCardStyles()) {
    val progress = (data.levelPercent ?: 0) / 100f
    InfoBlock(title = stringResource(R.string.detail_tab_battery), icon = Icons.Default.BatteryChargingFull, styles = styles) {
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
            InfoProgressBar(progress = progress, styles = styles, modifier = Modifier.weight(1f))
            Spacer(modifier = Modifier.width(6.dp))
            Text(
                text = data.levelPercent?.let { "$it%" } ?: "—",
                fontSize = styles.titleFontSize,
                fontWeight = FontWeight.Bold,
                color = styles.valueTextColor
            )
        }
        Spacer(modifier = Modifier.height(2.dp))
        val details = buildList {
            if (data.voltageMv > 0) add(stringResource(R.string.block_battery_voltage, data.voltageMv))
            data.temperature?.let { add(stringResource(R.string.block_battery_temp, it)) }
            if (data.isCharging && data.batteryChargePower > 0.0) {
                add(stringResource(R.string.block_battery_charging, data.batteryChargePower))
            }
        }
        Text(text = details.joinToString(" / "), fontSize = styles.rowFontSize, color = styles.labelTextColor)
    }
}

@Composable
fun HeadBlock(
    title: String,
    items: List<DeviceInfoItem>,
    styles: InfoCardStyles = infoCardStyles(),
    modifier: Modifier = Modifier
) {
    Card(
        modifier = modifier
            .fillMaxWidth()
            .border(
                width = 1.dp,
                color = styles.accentColor.copy(alpha = 0.2f),
                shape = RoundedCornerShape(styles.cardCornerRadius)
            ),
        shape = RoundedCornerShape(styles.cardCornerRadius),
        colors = CardDefaults.cardColors(containerColor = styles.cardBackgroundColor)
    ) {
        Column(
            modifier = Modifier.padding(styles.cardPadding),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Text(
                text = title,
                color = styles.titleTextColor,
                fontSize = styles.titleFontSize,
                fontWeight = FontWeight.Bold
            )
            Spacer(modifier = Modifier.height(styles.titleSpacerHeight))
            items.forEach { item ->
                InfoRowStyled(
                    label = item.label,
                    value = item.value,
                    labelColor = styles.labelTextColor,
                    valueColor = styles.valueTextColor,
                    fontSize = styles.rowFontSize
                )
            }
        }
    }
}

@Composable
fun DeviceInfoRow(
    item: DeviceInfoItem,
    styles: InfoCardStyles = infoCardStyles(),
    showDivider: Boolean = true
) {
    val valueColor = when {
        item.isError -> MaterialTheme.colorScheme.error
        item.value == stringResource(R.string.permission_missing) -> Color(0xFFFFC285)
        else -> styles.valueTextColor
    }

    Column(modifier = Modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 12.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalAlignment = Alignment.Top
        ) {
            Column(modifier = Modifier.weight(0.42f)) {
                Text(
                    text = item.label,
                    color = styles.labelTextColor,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Medium,
                    lineHeight = 16.sp
                )
            }
            Column(
                modifier = Modifier.weight(0.58f),
                horizontalAlignment = Alignment.End
            ) {
                Text(
                    text = item.value,
                    color = valueColor,
                    fontSize = 14.sp,
                    fontWeight = FontWeight.SemiBold,
                    lineHeight = 19.sp
                )
            }
        }
        if (showDivider) {
            Spacer(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp)
                    .height(1.dp)
                    .background(styles.accentColor.copy(alpha = 0.08f))
            )
        }
    }
}