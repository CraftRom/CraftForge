package com.craftforge.app.data

import androidx.compose.runtime.Immutable

/** Один рядок інформації про пристрій. */
@Immutable
data class DeviceInfoItem(val label: String, val value: String)

/** Незмінна: картка, у якій нічого не змінилося, не перемальовується з кожним виміром. */
@Immutable
data class DeviceInfoSection(val title: String, val items: List<DeviceInfoItem>)
