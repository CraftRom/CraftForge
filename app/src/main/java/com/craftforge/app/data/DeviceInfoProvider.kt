package com.craftforge.app.data

import android.app.ActivityManager
import android.app.usage.StorageStatsManager
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothStatusCodes
import android.content.Context
import android.content.pm.PackageManager
import android.hardware.Sensor
import android.hardware.SensorManager
import android.hardware.display.DisplayManager
import android.media.MediaDrm
import android.os.Build
import android.os.SystemClock
import android.os.storage.StorageManager
import android.provider.Settings
import android.telephony.TelephonyManager
import android.view.Display
import android.view.WindowManager
import com.craftforge.app.R
import com.craftforge.app.data.models.BatteryData
import com.craftforge.app.util.DataDisk
import com.craftforge.app.util.GpuController
import com.craftforge.app.util.RootManager
import java.util.Locale
import java.util.TimeZone
import kotlin.math.roundToInt

/** Збирає дані про пристрій для екранів; самі дані читають окремі [InfoReader]. */
class DeviceInfoProvider(context: Context, mobileNetwork: MobileNetworkMonitor? = null) : InfoReader(context) {

    /**
     * Стан root на момент створення. Запит менеджера може чекати на користувача пів хвилини, тож тут ми
     * його не викликаємо; коли відповідь з'явиться, екран створить новий екземпляр.
     */
    val rootState: Boolean? = RootManager.rootState
    private val isDeviceRooted: Boolean get() = rootState == true

    private val battery = BatteryReader(appContext, isDeviceRooted)
    private val cpu = CpuReader(appContext, isDeviceRooted)
    private val network = NetworkReader(appContext, mobileNetwork)
    private val platform = PlatformReader(appContext)
    private val gpuDevice by lazy { if (isDeviceRooted) GpuController.default.detect() else null }

    private val activityManager by lazy(LazyThreadSafetyMode.NONE) {
        appContext.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager
    }
    private val packageManager by lazy(LazyThreadSafetyMode.NONE) { appContext.packageManager }
    private val telephonyManager by lazy(LazyThreadSafetyMode.NONE) {
        appContext.getSystemService(Context.TELEPHONY_SERVICE) as TelephonyManager
    }

    @Volatile
    private var cachedDisplayRefreshRate: Int? = null
    @Volatile
    private var cachedDisplayRefreshRateAtMs: Long = 0L

    fun getBatteryDashboardData(): BatteryData = battery.dashboardData()

    fun getStaticDeviceInfo(): StaticDeviceInfo {

        val gpu = getGpuInfo()
        val displayInfo = getDisplayDetails()
        val romInfo = platform.detectRomInfo()
        val widevineInfo = readWidevineInfo()
        val cameras = CameraReader(appContext).read()
        val name = getDeviceName()
        val gsiInfo = platform.analyzeGsiInfo()
        val gkiInfo = platform.analyzeGkiInfo()

        return StaticDeviceInfo(
            deviceName = name,
            customName = getCustomName().takeIf { it != name }.orEmpty(),
            model = Build.MODEL.orUnknown(),
            manufacturer = Build.MANUFACTURER.orUnknown(),
            brand = Build.BRAND.orUnknown(),
            deviceCodename = Build.DEVICE.orUnknown(),
            androidVersion = Build.VERSION.RELEASE.orUnknown(),
            apiLevel = Build.VERSION.SDK_INT,
            securityPatch = Build.VERSION.SECURITY_PATCH.orUnknown(),
            buildFingerprint = Build.FINGERPRINT.orUnknown(),
            buildId = Build.ID.orUnknown(),
            buildType = Build.TYPE.orUnknown(),
            socManufacturer = getSocManufacturerCompat(),
            socModel = getSocModelCompat(),
            hardwareSku = getHardwareSkuCompat(),
            odmSku = getOdmSkuCompat(),
            board = Build.BOARD,
            hardware = Build.HARDWARE,
            cpuArchitecture = Build.SUPPORTED_ABIS.firstOrNull().orUnknown(System.getProperty("os.arch")),
            cpuCoreCount = Runtime.getRuntime().availableProcessors(),
            cpuCores = cpu.coreNames(),
            cpuMaxFrequencies = cpu.maxFrequencies(),
            supportedAbis = Build.SUPPORTED_ABIS.toList(),
            ramTotalMb = getTotalRamMb(),
            ramInstalled = getInstalledRam(),
            isLowRamDevice = activityManager.isLowRamDevice,
            internalTotalGb = getInternalTotalGb(),
            storageType = getStorageType(),
            simSupported = isSimSupported(),
            activeSimCount = getActiveSimCountCompat(telephonyManager),
            isEsimSupported = packageManager.hasSystemFeature(PackageManager.FEATURE_TELEPHONY_EUICC),
            displayResolution = getDisplayResolution(),
            displayDensityDpi = getDisplayDensityDpi(),
            isHdrSupported = displayInfo.first,
            isWideColorGamutSupported = displayInfo.second,
            displayMultitouch = getMultitouchDetails(),
            gpuRenderer = gpu.first,
            gpuVendor = gpu.second,
            gpuOpenGlVersion = gpu.third,
            gpuVulkanVersion = getVulkanVersion(),
            cameraHardwareLevel = cameras.hardwareLevel,
            isConcurrentCameraSupported = hasFeatureCompat(PackageManager.FEATURE_CAMERA_CONCURRENT, Build.VERSION_CODES.R),
            rearCameraMegapixels = cameras.rearMegapixels,
            frontCameraMegapixels = cameras.frontMegapixels,
            cameras = cameras.lenses,
            widevineVendor = widevineInfo.vendor,
            widevineVersion = widevineInfo.version,
            widevineDescription = widevineInfo.description,
            widevineAlgorithms = widevineInfo.algorithms,
            widevineSecurityLevel = widevineInfo.securityLevel,
            widevineMaxHdcp = widevineInfo.maxHdcp,
            dalvikHeapSizeMb = activityManager.memoryClass,
            bluetoothVersion = getBluetoothVersion(),
            timezone = TimeZone.getDefault().id,
            language = Locale.getDefault().toLanguageTag(),
            isNfcSupported = packageManager.hasSystemFeature(PackageManager.FEATURE_NFC),
            isWifiSupported = packageManager.hasSystemFeature(PackageManager.FEATURE_WIFI),
            isBluetoothSupported = packageManager.hasSystemFeature(PackageManager.FEATURE_BLUETOOTH),
            isUwbSupported = hasFeatureCompat(PackageManager.FEATURE_UWB, Build.VERSION_CODES.S),
            hasFingerprintSensor = packageManager.hasSystemFeature(PackageManager.FEATURE_FINGERPRINT),
            sensors = getSensors(),
            batteryDesignMah = battery.designCapacityMah,
            kernelVersion = platform.kernelVersion,
            miuiVersion = romInfo.displayName,
            romFamily = romInfo.family,
            romVersion = romInfo.version,
            romType = romInfo.type,
            isRooted = rootState,
            rootStatus = platform.detectRootManagerName(rootState),
            isTrebleSupported = prop("ro.treble.enabled", "false") == "true",
            isSeamlessUpdateSupported = platform.checkIsSeamlessUpdateSupported(),
            isDynamicPartitions = platform.checkIsDynamicPartitions(),
            isRetrofitDynamicPartitions = prop("ro.boot.dynamic_partitions_retrofit") == "true",
            virtualAbStatus = platform.getVirtualAbStatus(),
            isSystemAsRoot = platform.checkIsSystemAsRoot(),
            gsiStatus = gsiInfo.status,
            gsiEvidence = gsiInfo.evidence,
            gkiStatus = gkiInfo.status,
            gkiEvidence = gkiInfo.evidence,
            isGsiDevice = gsiInfo.detected,
            isGkiDevice = gkiInfo.detected
        )
    }

    fun getDynamicDeviceInfo(): DynamicDeviceInfo {
        val battery = battery.snapshot()
        val connectivity = network.snapshot()
        val cpuRuntime = cpu.snapshot()

        return DynamicDeviceInfo(
            ramUsedMb = getUsedRamMb(),
            ramFreeMb = getFreeRamMb(),
            internalFreeGb = getInternalFreeGb(),
            batteryPercent = battery.percent,
            batteryStatus = battery.status,
            batteryHealth = battery.health,
            batteryTechnology = battery.technology,
            batteryTemperatureC = battery.temperatureC,
            batteryVoltageMv = battery.voltageMv,
            batteryCurrentMa = battery.currentMa,
            batteryPowerWatts = battery.powerWatts,
            chargingSource = battery.chargingSource,
            isCharging = battery.isCharging,
            isFastCharging = battery.isFastCharging,
            batteryCycleCount = battery.cycleCount,
            batteryFullMah = battery.fullMah,
            chargeTimeRemainingMs = battery.chargeTimeRemainingMs,
            networkOperator = connectivity.networkOperator,
            networkType = connectivity.networkType,
            ipv4Address = connectivity.ipv4Address,
            ipv6Address = connectivity.ipv6Address,
            displayRefreshRate = getDisplayRefreshRateCached(),
            wifiLinkSpeedMbps = connectivity.wifiLinkSpeedMbps,
            wifiStandard = connectivity.wifiStandard,
            cpuFrequencies = cpuRuntime.frequencies,
            cpuGovernor = cpuRuntime.governor,
            cpuTemperatureC = cpuRuntime.temperatureC,
            gpuLoad = gpuDevice?.let(GpuController.default::readLoad),
            thermalThrottlingStatus = cpuRuntime.thermalStatus,
            systemUptimeMs = SystemClock.elapsedRealtime()
        )
    }

    /** Торгова назва від виробника; ім'я, яке дав користувач, показуємо окремо. */
    private fun getDeviceName(): String {
        val marketName = listOf(
            "ro.product.marketname",
            "ro.product.odm.marketname",
            "ro.config.marketing_name",
            "ro.vendor.oplus.market.name",
            "ro.vivo.market.name"
        ).firstNotNullOfOrNull { key -> prop(key).takeIf { it.isNotBlank() } }
        if (marketName != null) return marketName

        val manufacturer = Build.MANUFACTURER.orEmpty().replaceFirstChar { it.uppercase() }
        val model = Build.MODEL.orUnknown()
        return if (model.startsWith(manufacturer, ignoreCase = true)) model else "$manufacturer $model"
    }

    private fun getCustomName(): String = runCatching {
        Settings.Global.getString(appContext.contentResolver, Settings.Global.DEVICE_NAME)
    }.getOrNull().orEmpty().trim()

    /**
     * `totalMem` не містить пам'яті, яку забрали ядро й модем, тож він завжди менший за встановлену.
     * `advertisedMem` не беремо: без властивості від виробника Android округлює 12 ГБ до 16.
     */
    private fun getInstalledRam(): String {
        val memoryInfo = ActivityManager.MemoryInfo()
        activityManager.getMemoryInfo(memoryInfo)
        return DeviceFacts.installedRamGb(memoryInfo.totalMem)?.let { "≈ $it GB" } ?: unknown
    }

    private fun getStorageType(): String {
        val disk = if (isDeviceRooted) DataDisk.detect() else null
        if (disk != null) {
            val model = RootManager.readNode("/sys/block/${disk.name}/device/model") ?: RootManager.readNode("/sys/block/${disk.name}/device/name")
            return listOfNotNull(disk.type, model?.trim(), disk.name).joinToString(" · ")
        }
        return DeviceFacts.storageType(listOf("ro.boot.bootdevice", "ro.boot.boot_devices").joinToString(" ") { prop(it) }) ?: unknown
    }

    private fun getSensors(): List<SensorInfo> =
        (appContext.getSystemService(Context.SENSOR_SERVICE) as SensorManager).getSensorList(Sensor.TYPE_ALL)
            .map { SensorInfo(DeviceFacts.sensorType(it.stringType.orEmpty()), it.name.orEmpty().trim()) }
            .distinct()

    fun isLowRamDeviceFast(): Boolean = activityManager.isLowRamDevice

    private fun getDisplayRefreshRateCached(maxAgeMs: Long = 3_000L): Int {
        val now = SystemClock.elapsedRealtime()
        cachedDisplayRefreshRate?.let { if (now - cachedDisplayRefreshRateAtMs <= maxAgeMs) return it }
        return getDisplayRefreshRate().also {
            cachedDisplayRefreshRate = it
            cachedDisplayRefreshRateAtMs = now
        }
    }

    private fun getSocManufacturerCompat(): String =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) Build.SOC_MANUFACTURER.orUnknown() else unknown

    private fun getSocModelCompat(): String =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) Build.SOC_MODEL.orUnknown() else unknown

    private fun getHardwareSkuCompat(): String =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) Build.SKU.orUnknown() else unknown

    private fun getOdmSkuCompat(): String =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) Build.ODM_SKU.orUnknown() else unknown

    private fun getActiveSimCountCompat(tm: TelephonyManager): Int =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) tm.activeModemCount else if (isSimSupported()) 1 else 0

    private fun hasFeatureCompat(feature: String, minApi: Int): Boolean =
        Build.VERSION.SDK_INT >= minApi && packageManager.hasSystemFeature(feature)

    private fun readWidevineInfo(): WidevineInfo {
        var mediaDrm: MediaDrm? = null

        return try {
            mediaDrm = MediaDrm(WIDEVINE_UUID)
            WidevineInfo(
                vendor = safeDrmString(mediaDrm, MediaDrm.PROPERTY_VENDOR),
                version = safeDrmString(mediaDrm, MediaDrm.PROPERTY_VERSION),
                description = safeDrmString(mediaDrm, MediaDrm.PROPERTY_DESCRIPTION),
                algorithms = safeDrmString(mediaDrm, MediaDrm.PROPERTY_ALGORITHMS),
                securityLevel = safeDrmString(mediaDrm, "securityLevel"),
                maxHdcp = safeDrmString(mediaDrm, "maxHdcpLevel")
            )
        } catch (_: Exception) {
            WidevineInfo(
                vendor = str(R.string.common_not_supported),
                version = str(R.string.common_not_supported),
                description = str(R.string.common_not_supported),
                algorithms = str(R.string.common_not_supported),
                securityLevel = str(R.string.common_not_supported),
                maxHdcp = str(R.string.common_not_supported)
            )
        } finally {
            runCatching { mediaDrm?.release() }
        }
    }

    private fun safeDrmString(mediaDrm: MediaDrm, key: String): String =
        runCatching { mediaDrm.getPropertyString(key) }
            .getOrNull()
            .orUnknown()

    private fun getDisplayDetails(): Pair<Boolean, Boolean> {
        val displayManager = appContext.getSystemService(Context.DISPLAY_SERVICE) as DisplayManager
        val display = displayManager.getDisplay(Display.DEFAULT_DISPLAY) ?: return false to false
        val isHdr = runCatching {
            @Suppress("DEPRECATION")
            display.hdrCapabilities?.supportedHdrTypes?.isNotEmpty() == true
        }.getOrDefault(false)
        val isWcg = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            runCatching { display.isWideColorGamut }.getOrDefault(false)
        } else {
            false
        }
        return isHdr to isWcg
    }

    private fun getDisplayRefreshRate(): Int {
        val displayManager = appContext.getSystemService(Context.DISPLAY_SERVICE) as DisplayManager
        val display = displayManager.getDisplay(Display.DEFAULT_DISPLAY) ?: return 0
        val refreshRate = runCatching { display.mode.refreshRate }
            .getOrNull()
            ?.takeIf { it > 0f }
            ?: runCatching {
                @Suppress("DEPRECATION")
                display.refreshRate
            }.getOrDefault(0f)
        return refreshRate.roundToInt()
    }

    private fun getMultitouchDetails(): String = when {
        packageManager.hasSystemFeature(PackageManager.FEATURE_TOUCHSCREEN_MULTITOUCH_JAZZHAND) -> str(R.string.value_touch_5)
        packageManager.hasSystemFeature(PackageManager.FEATURE_TOUCHSCREEN_MULTITOUCH_DISTINCT) -> str(R.string.value_touch_2)
        packageManager.hasSystemFeature(PackageManager.FEATURE_TOUCHSCREEN_MULTITOUCH) -> str(R.string.value_touch_basic)
        packageManager.hasSystemFeature(PackageManager.FEATURE_TOUCHSCREEN) -> str(R.string.value_touch_single)
        else -> str(R.string.common_not_supported)
    }

    private fun getUsedRamMb(): Long {
        val memoryInfo = ActivityManager.MemoryInfo()
        activityManager.getMemoryInfo(memoryInfo)
        return (memoryInfo.totalMem - memoryInfo.availMem) / (1024 * 1024)
    }

    private fun getFreeRamMb(): Long {
        val memoryInfo = ActivityManager.MemoryInfo()
        activityManager.getMemoryInfo(memoryInfo)
        return memoryInfo.availMem / (1024 * 1024)
    }

    private fun getInternalFreeGb(): Long = getStorageBytes().second / BYTES_IN_GB

    /**
     * Повний і вільний обсяг накопичувача. Розділ /data менший за саму пам'ять, тож увесь обсяг,
     * як у системних налаштуваннях, знає лише ця служба.
     */
    fun getStorageBytes(): Pair<Long, Long> = runCatching {
        val stats = appContext.getSystemService(Context.STORAGE_STATS_SERVICE) as StorageStatsManager
        stats.getTotalBytes(StorageManager.UUID_DEFAULT) to stats.getFreeBytes(StorageManager.UUID_DEFAULT)
    }.getOrElse { appContext.filesDir.totalSpace to appContext.filesDir.freeSpace }

    private fun getGpuInfo(): Triple<String, String, String> {
        val driver = runCatching { GlInfoReader.read() }.getOrNull()
        if (driver != null) {
            return Triple(
                driver.renderer,
                DeviceFacts.gpuVendor("${driver.renderer} ${driver.vendor}") ?: driver.vendor.orUnknown(),
                driver.version.orUnknown()
            )
        }
        val names = listOf("ro.hardware.egl", "ro.hardware.vulkan", "ro.board.platform").map { prop(it) }
        return Triple(
            names.firstOrNull { it.isNotBlank() }.orUnknown(),
            DeviceFacts.gpuVendor(names.joinToString(" ")) ?: unknown,
            runCatching { activityManager.deviceConfigurationInfo?.glEsVersion }.getOrNull().orUnknown()
        )
    }

    private fun getVulkanVersion(): String? = runCatching {
        packageManager.systemAvailableFeatures
            .firstOrNull { it.name == PackageManager.FEATURE_VULKAN_HARDWARE_VERSION }
            ?.version
            ?.let { "${it shr 22}.${(it shr 12) and 0x3FF}" }
    }.getOrNull()

    private fun getDisplayResolution(): String {
        val displayManager = appContext.getSystemService(Context.DISPLAY_SERVICE) as DisplayManager
        val display = displayManager.getDisplay(Display.DEFAULT_DISPLAY)
        val physical = runCatching {
            display?.mode?.let { mode ->
                val width = mode.physicalWidth
                val height = mode.physicalHeight
                if (width > 0 && height > 0) "${width}x${height}" else null
            }
        }.getOrNull()
        if (!physical.isNullOrBlank()) return physical

        return runCatching {
            val windowManager = appContext.getSystemService(Context.WINDOW_SERVICE) as WindowManager
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                val bounds = windowManager.currentWindowMetrics.bounds
                "${bounds.width()}x${bounds.height()}"
            } else {
                @Suppress("DEPRECATION")
                windowManager.defaultDisplay?.let { "${it.width}x${it.height}" } ?: unknown
            }
        }.getOrDefault(unknown)
    }

    private fun getDisplayDensityDpi(): Int = appContext.resources.displayMetrics.densityDpi

    private fun getInternalTotalGb(): Long = getStorageBytes().first / BYTES_IN_GB

    private fun isSimSupported(): Boolean = runCatching {
        telephonyManager.phoneType != TelephonyManager.PHONE_TYPE_NONE ||
            packageManager.hasSystemFeature(PackageManager.FEATURE_TELEPHONY)
    }.getOrDefault(false)

    private fun getBluetoothVersion(): String? = runCatching {
        val bluetoothManager = appContext.getSystemService(Context.BLUETOOTH_SERVICE) as BluetoothManager
        when {
            bluetoothManager.adapter == null -> str(R.string.common_not_supported)
            // Точної версії Android не повідомляє, але можливості контролера задають її нижню межу.
            // Вимкнений адаптер можливостей не розкриває, тоді лишається загальна відповідь.
            Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
                bluetoothManager.adapter.isLeAudioSupported == BluetoothStatusCodes.FEATURE_SUPPORTED -> "5.2+ (LE Audio)"
            bluetoothManager.adapter.isLe2MPhySupported -> "5.0+"
            packageManager.hasSystemFeature(PackageManager.FEATURE_BLUETOOTH_LE) -> "BLE / 4.0+"
            packageManager.hasSystemFeature(PackageManager.FEATURE_BLUETOOTH) -> "Classic"
            else -> unknown
        }
    }.getOrNull() ?: unknown

    private fun getTotalRamMb(): Long {
        val memoryInfo = ActivityManager.MemoryInfo()
        activityManager.getMemoryInfo(memoryInfo)
        return memoryInfo.totalMem / (1024 * 1024)
    }
}
