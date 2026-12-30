package com.craftforge.app.ui.viewmodel

import android.content.Context
import android.os.SystemClock
import android.util.Log
import androidx.annotation.StringRes
import androidx.compose.runtime.mutableStateOf
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.craftforge.app.R
import com.craftforge.app.data.CameraLens
import com.craftforge.app.data.DeviceInfoItem
import com.craftforge.app.data.DeviceInfoProvider
import com.craftforge.app.data.DeviceInfoSection
import com.craftforge.app.data.DynamicDeviceInfo
import com.craftforge.app.data.LivePart
import com.craftforge.app.data.LiveStats
import com.craftforge.app.data.NetworkMonitor
import com.craftforge.app.data.StaticDeviceInfo
import com.craftforge.app.util.RootManager
import java.text.DateFormat
import java.util.Date
import java.util.TimeZone
import java.util.concurrent.TimeUnit
import kotlin.math.roundToInt
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

class DeviceDetailViewModel(context: Context) : ViewModel() {

    private val appContext = context.applicationContext
    private val networkMonitor = NetworkMonitor(appContext)
    private var provider = DeviceInfoProvider(appContext, networkMonitor)
    private var loadedLocale = currentLocale()

    /** Змінюють лише тести. */
    @Volatile
    internal var refreshIntervalMs = if (provider.isLowRamDeviceFast()) 1_200L else 1_000L

    val live = mutableStateOf(LiveStats())
    val overviewData = mutableStateOf<List<DeviceInfoSection>>(emptyList())
    val systemData = mutableStateOf<List<DeviceInfoSection>>(emptyList())
    val cpuGpuData = mutableStateOf<List<DeviceInfoSection>>(emptyList())
    val memoryData = mutableStateOf<List<DeviceInfoSection>>(emptyList())
    val batteryDetailsData = mutableStateOf<List<DeviceInfoSection>>(emptyList())
    val displayCameraData = mutableStateOf<List<DeviceInfoSection>>(emptyList())
    val connectivityData = mutableStateOf<List<DeviceInfoSection>>(emptyList())

    private var staticInfoCache: StaticDeviceInfo? = null

    private val shown = MutableStateFlow(ALL_PARTS)

    internal val visibleParts: Set<LivePart> get() = shown.value

    /** Екран повідомляє, які показники на ньому видно; решту не опитуємо. */
    fun show(parts: Set<LivePart>) { shown.value = parts }

    /** Попередній екран має зупинити спостереження, перш ніж його почне наступний. */
    private val watching = Mutex()

    /**
     * Оновлює дані, лише поки корутина активна (екран видно). Підписи беруться з ресурсів, тому
     * після зміни мови застосунку чи часового поясу статична частина збирається наново.
     *
     * @param detailed false — лише живі показники, без повільного збирання відомостей про пристрій.
     */
    suspend fun observe(detailed: Boolean = true) = watching.withLock { withContext(Dispatchers.IO) { watch(detailed) } }

    private suspend fun watch(detailed: Boolean) = coroutineScope {
        if (detailed) networkMonitor.start()
        try {
            var nextAt = 0L
            var isScheduled = true
            var measured = emptySet<LivePart>()
            while (isActive) {
                val startedAt = SystemClock.elapsedRealtime()
                if (isScheduled) measured = emptySet()
                runCatching {
                    refreshProviderIfNeeded()
                    if (!detailed) {
                        live.value = provider.homeStats(live.value)
                        return@runCatching
                    }
                    // Спершу заповнюємо всі вкладки: під час гортання сусідня має вже щось показувати.
                    val parts = if (staticInfoCache == null) ALL_PARTS else shown.value - measured
                    measured = measured + parts
                    val storage = provider.getStorageBytes(isShown = LivePart.MEMORY in parts)
                    val dynamic = provider.getDynamicDeviceInfo(storage, parts)
                    // Графіки не чекають на незмінні дані: перше їх збирання триває помітно довше.
                    live.value = live.value.next(dynamic, storage, staticInfoCache?.cpuMaxFrequencies.orEmpty(), parts, startedAt)
                    refreshStaticInfoIfNeeded(storage)
                    staticInfoCache?.let { updateDynamicData(it, dynamic, parts) }
                }.onFailure { Log.w(TAG, "Unable to refresh device info", it) }
                val now = SystemClock.elapsedRealtime()
                if (isScheduled) nextAt = maxOf(startedAt + refreshIntervalMs, now + 400L)
                // Щойно відкрита вкладка не чекає своєї черги, а решта лишається у своєму ритмі.
                isScheduled = withTimeoutOrNull(nextAt - now) {
                    if (detailed) shown.first { !measured.containsAll(it) } else awaitCancellation()
                } == null
            }
        } finally {
            if (detailed) networkMonitor.stop()
        }
    }

    /** Часовий пояс теж показуємо серед незмінного, а в дорозі він інший. */
    private fun currentLocale() = appContext.resources.configuration.locales.toLanguageTags() + " " + TimeZone.getDefault().id

    private fun refreshProviderIfNeeded() {
        val locale = currentLocale()
        if (locale != loadedLocale || provider.rootState != RootManager.rootState) {
            provider = DeviceInfoProvider(appContext, networkMonitor)
            loadedLocale = locale
            staticInfoCache = null
        }
    }

    private fun refreshStaticInfoIfNeeded(storage: Pair<Long, Long>) {
        if (staticInfoCache != null) return
        val info = provider.getStaticDeviceInfo(storage)
        initializeStaticData(info)
        staticInfoCache = info
    }

    private fun initializeStaticData(info: StaticDeviceInfo) {
        overviewData.value = listOf(section(R.string.info_device, *listOfNotNull(
            item(R.string.info_device, info.deviceName),
            info.customName.takeIf { it.isNotEmpty() }?.let { item(R.string.info_custom_name, it) },
            item(R.string.info_model, info.model),
            item(R.string.info_manufacturer, info.manufacturer),
            item(R.string.info_brand, info.brand),
            item(R.string.info_codename, info.deviceCodename),
            item(R.string.info_soc_model, info.socModel),
            item(R.string.info_android_version, "${info.androidVersion} (API ${info.apiLevel})"),
            item(R.string.info_rom, info.miuiVersion)
        ).toTypedArray()))

        systemData.value = listOf(
            section(
                R.string.info_sec_rom,
                item(R.string.info_android_version, info.androidVersion),
                item(R.string.info_api_level, info.apiLevel.toString()),
                info.firstApi?.let { item(R.string.hw_first_api, it.toString()) },
                info.mediaClass?.let { item(R.string.hw_media_class, it.toString()) },
                item(R.string.info_rom, info.miuiVersion),
                item(R.string.info_rom_family, info.romFamily),
                item(R.string.info_rom_version, info.romVersion),
                item(R.string.info_rom_type, info.romType),
                item(R.string.info_security_patch, info.securityPatch),
                info.firmwareChannel?.let { item(R.string.hw_channel, it) },
                info.vendorPatch?.let { item(R.string.hw_vendor_patch, it) },
                info.buildNumber?.let { item(R.string.hw_build_number, it) },
                item(R.string.info_language, info.language),
                item(R.string.info_timezone, info.timezone)
            ),
            section(
                R.string.info_sec_build,
                item(R.string.info_build_id, info.buildId),
                info.vendorModel?.let { item(R.string.hw_vendor_model, it) },
                info.vendorDevice?.let { item(R.string.hw_vendor_device, it) },
                item(R.string.info_build_type, info.buildType),
                item(R.string.info_build_fingerprint, info.buildFingerprint),
                item(R.string.info_abis, info.supportedAbis.joinToString(", ").ifEmpty { str(R.string.common_unknown) })
            ),
            section(
                R.string.info_sec_kernel,
                item(R.string.info_kernel_version, info.kernelVersion ?: str(R.string.common_unknown)),
                item(R.string.info_gki, info.gkiStatus),
                item(R.string.info_gki_evidence, info.gkiEvidence),
                item(R.string.info_gsi, info.gsiStatus),
                item(R.string.info_gsi_evidence, info.gsiEvidence),
                item(R.string.info_treble, yesNo(info.isTrebleSupported, R.string.common_supported, R.string.common_not_supported)),
                item(R.string.info_sar, yesNo(info.isSystemAsRoot)),
                item(
                    R.string.info_dynamic_partitions,
                    when {
                        info.isRetrofitDynamicPartitions -> str(R.string.value_partitions_retrofit)
                        info.isDynamicPartitions -> str(R.string.value_partitions_native)
                        else -> str(R.string.value_partitions_legacy)
                    }
                ),
                item(R.string.info_seamless, yesNo(info.isSeamlessUpdateSupported, R.string.common_supported, R.string.common_not_supported)),
                item(R.string.info_virtual_ab, info.virtualAbStatus)
            ),
            section(
                R.string.info_sec_security,
                item(R.string.info_root_access, info.isRooted?.let { yesNo(it, R.string.value_root_granted, R.string.common_none) } ?: str(R.string.value_root_checking)),
                item(R.string.info_root_manager, info.rootStatus),
                item(R.string.info_widevine_vendor, info.widevineVendor),
                item(R.string.info_widevine_version, info.widevineVersion),
                item(R.string.info_widevine_level, info.widevineSecurityLevel),
                item(R.string.info_max_hdcp, info.widevineMaxHdcp),
                item(R.string.info_drm_description, info.widevineDescription),
                item(R.string.info_drm_algorithms, info.widevineAlgorithms)
            )
        )
    }

    internal fun updateDynamicData(static: StaticDeviceInfo, dynamic: DynamicDeviceInfo, parts: Set<LivePart>) {
        if (LivePart.CPU in parts) updateCpu(static, dynamic)
        if (LivePart.MEMORY in parts) updateMemory(static, dynamic)
        if (LivePart.DISPLAY in parts) updateDisplay(static, dynamic)
        if (LivePart.NETWORK in parts) updateConnectivity(static, dynamic)
        if (LivePart.BATTERY in parts) updateBattery(static, dynamic)
    }

    /** Чому показника немає: порожнє місце чи нуль схожі на справжнє значення. */
    private fun missing(dynamic: DynamicDeviceInfo) = str(if (dynamic.isRooted) R.string.reading_no_driver else R.string.reading_no_root)

    /** Вкладку оновлюємо лише разом із виміром, тож це і є його час. */
    private fun measuredNow() = item(R.string.reading_time, DateFormat.getTimeInstance(DateFormat.MEDIUM, appContext.resources.configuration.locales[0]).format(Date()))

    private fun updateCpu(static: StaticDeviceInfo, dynamic: DynamicDeviceInfo) {
        val isClockKnown = dynamic.cpuFrequencies.any { it > 0 }
        cpuGpuData.value = listOf(
            section(
                R.string.info_sec_live_cpu,
                item(R.string.cpu_total_usage, dynamic.cpuUsagePercent?.let { "$it%" } ?: if (dynamic.isCpuUsagePending) str(R.string.reading_pending) else missing(dynamic)),
                dynamic.suspendMs?.let { item(R.string.cpu_sleep_since_boot, formatDuration(it)) },
                item(R.string.info_cpu_governor, dynamic.cpuGovernor ?: missing(dynamic)),
                item(R.string.info_current_freqs, if (isClockKnown) dynamic.cpuFrequencies.joinToString(", ") { if (it > 0) "$it MHz" else "—" } else missing(dynamic)),
                if (isClockKnown) item(R.string.reading_clock_source, str(R.string.reading_clock_meaning)) else null,
                item(R.string.info_cpu_temp, dynamic.cpuTemperatureC?.let { "${"%.1f".format(it)}°C" } ?: missing(dynamic)),
                dynamic.cpuSensor?.let { item(R.string.cpu_sensor_name, it) },
                dynamic.gpuTemperatureC?.let { item(R.string.info_gpu_temp, "${"%.1f".format(it)}°C") },
                dynamic.skinTemperatureC?.let { item(R.string.info_skin_temp, "${"%.1f".format(it)}°C") },
                item(R.string.info_thermal_status, dynamic.thermalThrottlingStatus),
                measuredNow()
            ),
            section(
                R.string.info_sec_cpu,
                item(R.string.info_soc_manufacturer, static.socManufacturer),
                item(R.string.info_soc_model, static.socModel),
                item(R.string.info_hardware_sku, static.hardwareSku),
                item(R.string.info_odm_sku, static.odmSku),
                item(R.string.info_board, static.board ?: str(R.string.common_unknown)),
                static.platform?.let { item(R.string.hw_platform, it) },
                item(R.string.info_hardware, static.hardware ?: str(R.string.common_unknown)),
                item(R.string.info_cpu_arch, static.cpuArchitecture),
                item(R.string.info_cpu_cores, static.cpuCoreCount.toString()),
                static.sharedFrequencyGroups?.let { item(R.string.cpu_shared_groups, it) },
                item(R.string.info_core_models, static.cpuCores),
                static.instructions?.let { item(R.string.hw_instructions, it) },
                item(R.string.info_max_freqs, static.cpuMaxFrequencies.joinToString(", ") { if (it > 0) "$it MHz" else "—" }.ifEmpty { str(R.string.common_unknown) })
            ),
            section(
                R.string.info_sec_gpu,
                item(R.string.info_gpu_renderer, static.gpuRenderer),
                item(R.string.info_gpu_vendor, static.gpuVendor),
                item(R.string.info_opengl, static.gpuOpenGlVersion),
                static.glInfo?.shading?.let { item(R.string.hw_shading, it) },
                static.glInfo?.maxTexture?.let { item(R.string.hw_texture, "$it × $it px") },
                static.glInfo?.compression?.let { item(R.string.hw_compression, it) },
                item(R.string.info_vulkan, static.gpuVulkanVersion ?: str(R.string.common_unknown_or_unsupported)),
                item(R.string.info_gpu_clock, dynamic.gpuLoad?.mhz?.let { "$it MHz" } ?: missing(dynamic)),
                item(R.string.info_gpu_load, dynamic.gpuLoad?.percent?.let { "$it%" } ?: missing(dynamic)),
                dynamic.gpuSource?.let { item(R.string.reading_gpu_source, it) }
            )
        )
    }

    private fun updateMemory(static: StaticDeviceInfo, dynamic: DynamicDeviceInfo) {
        val ramUsedPercent = percent(dynamic.ramUsedMb, static.ramTotalMb)
        val storageUsedGb = (static.internalTotalGb - dynamic.internalFreeGb).coerceAtLeast(0)
        val storageUsedPercent = percent(storageUsedGb, static.internalTotalGb)

        memoryData.value = listOf(
            section(
                R.string.info_sec_ram,
                item(R.string.info_ram_installed, static.ramInstalled),
                static.ramType?.let { item(R.string.hw_ram_type, it) },
                dynamic.swapMiB?.let { item(R.string.hw_swap, "$it MiB") },
                item(R.string.info_ram_total, formatMb(static.ramTotalMb)),
                item(R.string.info_ram_used, formatMb(dynamic.ramUsedMb)),
                item(R.string.info_ram_free, formatMb(dynamic.ramFreeMb)),
                item(R.string.info_ram_usage, "$ramUsedPercent%"),
                item(R.string.info_java_heap, "${static.dalvikHeapSizeMb} MB"),
                item(R.string.info_low_ram, yesNo(static.isLowRamDevice))
            ),
            section(
                R.string.info_sec_storage,
                item(R.string.info_storage_type, static.storageType),
                static.dataFs?.let { item(R.string.hw_filesystem, it) },
                static.dataSize?.let { item(R.string.hw_data_size, "%.1f GB".format(it / 1e9)) },
                item(R.string.info_storage_total, "${static.internalTotalGb} GB"),
                item(R.string.info_storage_used, "$storageUsedGb GB"),
                item(R.string.info_storage_free, "${dynamic.internalFreeGb} GB"),
                item(R.string.info_storage_usage, "$storageUsedPercent%")
            )
        )
    }

    private fun updateDisplay(static: StaticDeviceInfo, dynamic: DynamicDeviceInfo) {
        displayCameraData.value = listOfNotNull(
            section(
                R.string.info_sec_display,
                item(R.string.info_resolution, dynamic.displayResolution),
                static.modes?.takeIf { it.isNotBlank() }?.let { item(R.string.hw_modes, it) },
                static.hdrFormats?.let { item(R.string.hw_hdr_formats, it) },
                item(R.string.info_refresh_rate, dynamic.displayRefreshRate.takeIf { it > 0 }?.let { "$it Hz" } ?: str(R.string.common_unknown)),
                item(R.string.info_density, "${dynamic.displayDensityDpi} DPI"),
                item(R.string.info_hdr, yesNo(static.isHdrSupported)),
                item(R.string.info_wcg, yesNo(static.isWideColorGamutSupported, R.string.common_supported, R.string.value_wcg_standard)),
                item(R.string.info_multitouch, static.displayMultitouch)
            ),
            section(
                R.string.info_sec_camera,
                item(R.string.info_rear_camera, static.rearCameraMegapixels),
                item(R.string.info_front_camera, static.frontCameraMegapixels),
                item(R.string.info_camera_level, static.cameraHardwareLevel),
                item(R.string.info_concurrent_cameras, yesNo(static.isConcurrentCameraSupported, R.string.common_supported, R.string.common_not_supported))
            ),
            *static.cameras.map(::lensSection).toTypedArray()
        )
    }

    private fun updateConnectivity(static: StaticDeviceInfo, dynamic: DynamicDeviceInfo) {
        connectivityData.value = listOfNotNull(
            section(
                R.string.info_sec_telephony,
                item(R.string.info_sim, yesNo(static.simSupported)),
                item(R.string.info_sim_slots, static.activeModemCount?.toString() ?: str(R.string.common_unknown)),
                static.modemCapacity?.let { item(R.string.hw_modem_capacity, it.toString()) },
                item(R.string.info_esim, yesNo(static.isEsimSupported)),
                item(R.string.info_operator, dynamic.networkOperator ?: str(R.string.common_none)),
                item(R.string.info_data_network, dynamic.networkType ?: str(R.string.common_unknown))
            ),
            section(
                R.string.info_sec_network,
                item(R.string.info_ipv4, dynamic.ipv4Address),
                item(R.string.info_ipv6, dynamic.ipv6Address),
                item(R.string.info_wifi, yesNo(static.isWifiSupported)),
                static.wifiCapabilities?.let { item(R.string.hw_wifi_capabilities, it) },
                item(R.string.info_wifi_standard, dynamic.wifiStandard ?: str(R.string.common_unknown)),
                dynamic.wifiFrequency?.let { item(R.string.hw_wifi_frequency, "$it MHz") },
                dynamic.wifiRssi?.let { item(R.string.hw_wifi_rssi, "$it dBm") },
                item(R.string.info_wifi_speed, dynamic.wifiLinkSpeedMbps?.let { "$it Mbps" } ?: str(R.string.common_unknown))
            ),
            section(
                R.string.info_sec_wireless,
                item(R.string.info_bluetooth, yesNo(static.isBluetoothSupported)),
                item(R.string.info_bluetooth_version, static.bluetoothVersion ?: str(R.string.common_unknown)),
                item(R.string.info_nfc, yesNo(static.isNfcSupported)),
                item(R.string.info_uwb, yesNo(static.isUwbSupported)),
                static.features?.let { item(R.string.hw_features, it) },
                item(R.string.info_fingerprint, yesNo(static.hasFingerprintSensor, R.string.value_present, R.string.value_absent)),
                item(R.string.info_sensors, static.sensors.size.toString())
            ),
            static.sensors.takeIf { it.isNotEmpty() }?.let { sensors ->
                DeviceInfoSection(str(R.string.info_sec_sensors), sensors.map { DeviceInfoItem(it.type, it.name.ifBlank { "—" }) })
            }
        )
    }

    private fun updateBattery(static: StaticDeviceInfo, dynamic: DynamicDeviceInfo) {
        val chargePowerText = when {
            !dynamic.isCharging -> str(R.string.value_battery_not_charging)
            dynamic.batteryPowerWatts > 0.0 -> "${"%.1f".format(dynamic.batteryPowerWatts)} W"
            else -> str(R.string.common_unknown)
        }
        val cycleText = dynamic.batteryCycleCount.takeIf { it >= 0 }?.toString() ?: str(R.string.common_unknown_or_unsupported)
        val timeRemainingText = formatChargeTime(dynamic.chargeTimeRemainingMs)
        val uptimeFormat = formatDuration(dynamic.systemUptimeMs)

        batteryDetailsData.value = listOf(
            section(
                R.string.info_sec_battery_state,
                item(R.string.info_battery_level, dynamic.batteryPercent?.let { "$it%" } ?: str(R.string.common_unknown)),
                dynamic.remainingMah?.let { item(R.string.hw_charge, "$it mAh") },
                dynamic.remainingMwh?.let { item(R.string.hw_energy, "$it mWh") },
                item(R.string.info_battery_status, dynamic.batteryStatus),
                item(R.string.info_power_source, dynamic.chargingSource),
                if (dynamic.isCharging && dynamic.batteryPowerWatts > 0) item(R.string.hw_power_threshold, yesNo(dynamic.isFastCharging)) else null,
                item(R.string.info_time_to_full, timeRemainingText)
            ),
            section(
                R.string.info_sec_battery_health,
                item(R.string.info_health, dynamic.batteryHealth),
                dynamic.batteryHealthPercent?.let { item(R.string.info_health_percent, "$it%") },
                item(R.string.info_technology, dynamic.batteryTechnology),
                item(R.string.info_temperature, dynamic.batteryTemperatureC?.let { "${"%.1f".format(it)}°C" } ?: str(R.string.reading_no_system)),
                item(R.string.reading_battery_source, str(R.string.reading_battery_system)),
                measuredNow(),
                item(R.string.info_voltage, if (dynamic.batteryVoltageMv > 0) "${dynamic.batteryVoltageMv} mV" else str(R.string.common_unknown)),
                item(R.string.info_current, if (dynamic.batteryCurrentMa > 0) "${dynamic.batteryCurrentMa} mA" else str(R.string.common_unknown)),
                item(R.string.info_charging_power, chargePowerText),
                item(R.string.info_cycles, cycleText),
                item(R.string.info_battery_design, static.batteryDesignMah?.let { "$it mAh" } ?: str(R.string.common_unknown)),
                item(R.string.info_battery_full, fullCapacityText(dynamic.batteryFullMah, static.batteryDesignMah))
            ),
            section(
                R.string.info_sec_runtime,
                item(R.string.info_uptime, uptimeFormat)
            )
        )
    }

    private fun str(@StringRes id: Int, vararg args: Any): String = appContext.getString(id, *args)

    private fun section(@StringRes title: Int, vararg items: DeviceInfoItem?) =
        DeviceInfoSection(title = str(title), items = items.filterNotNull().filter { it.value.isNotBlank() })

    private fun item(@StringRes label: Int, value: String) =
        DeviceInfoItem(str(label), value.ifBlank { str(R.string.common_unknown) })

    private fun yesNo(value: Boolean, @StringRes yes: Int = R.string.common_yes, @StringRes no: Int = R.string.common_no) =
        str(if (value) yes else no)

    private fun lensSection(lens: CameraLens): DeviceInfoSection {
        val name = str(if (lens.isFront) R.string.info_front_camera else R.string.info_rear_camera)
        val optics = listOfNotNull(
            lens.megapixels.takeIf { it > 0 }?.let { "$it MP" },
            lens.aperture?.let { "f/$it" },
            lens.equivalentFocalMm?.let { "$it mm" },
            lens.sensitivity
        )
        return DeviceInfoSection("$name · ID ${lens.id}", listOfNotNull(
            item(R.string.info_sec_lenses, optics.joinToString(" · ")),
            lens.resolution?.let { item(R.string.hw_sensor_size, it) },
            lens.capabilities.takeIf { it.isNotEmpty() }?.let { item(R.string.hw_camera_features, it.joinToString(" · ")) }
        ))
    }

    private fun fullCapacityText(fullMah: Int?, designMah: Int?): String = when {
        fullMah == null -> str(R.string.common_unknown)
        designMah == null -> "≈ $fullMah mAh"
        else -> "≈ $fullMah mAh (${percent(fullMah.toLong(), designMah.toLong())}%)"
    }

    private fun formatMb(value: Long): String = "${value} MB"

    private fun percent(used: Long, total: Long): Int =
        if (total > 0) ((used.toDouble() / total.toDouble()) * 100.0).roundToInt() else 0

    private fun formatChargeTime(valueMs: Long): String {
        if (valueMs <= 0L) return str(R.string.common_unknown)
        val totalMinutes = TimeUnit.MILLISECONDS.toMinutes(valueMs)
        val hours = totalMinutes / 60
        val minutes = totalMinutes % 60
        return if (hours > 0) str(R.string.value_duration_hours, hours, minutes) else str(R.string.value_duration_minutes, minutes)
    }

    private fun formatDuration(valueMs: Long): String {
        val hours = TimeUnit.MILLISECONDS.toHours(valueMs)
        val minutes = TimeUnit.MILLISECONDS.toMinutes(valueMs) % 60
        val seconds = TimeUnit.MILLISECONDS.toSeconds(valueMs) % 60
        return str(R.string.value_uptime, hours, minutes, seconds)
    }

    companion object {
        private const val TAG = "DeviceDetailViewModel"
        private val ALL_PARTS = LivePart.entries.toSet()

        fun provideFactory(context: Context): ViewModelProvider.Factory =
            object : ViewModelProvider.Factory {
                @Suppress("UNCHECKED_CAST")
                override fun <T : ViewModel> create(modelClass: Class<T>): T {
                    return DeviceDetailViewModel(context.applicationContext) as T
                }
            }
    }
}
