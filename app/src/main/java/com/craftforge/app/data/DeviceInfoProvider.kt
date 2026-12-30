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
import com.craftforge.app.util.DataDisk
import com.craftforge.app.util.GpuController
import com.craftforge.app.util.GpuLoad
import com.craftforge.app.util.RootManager
import java.io.File
import java.util.Locale
import java.util.TimeZone
import kotlin.math.roundToInt

/** Збирає дані про пристрій для екранів; самі дані читають окремі [InfoReader]. */
class DeviceInfoProvider(context: Context, networkMonitor: NetworkMonitor? = null) : InfoReader(context) {

    /**
     * Стан root на момент створення. Запит менеджера може чекати на користувача пів хвилини, тож тут ми
     * його не викликаємо; коли відповідь з'явиться, екран створить новий екземпляр.
     */
    val rootState: Boolean? = RootManager.rootState
    private val isDeviceRooted: Boolean get() = rootState == true

    private val battery = BatteryReader(appContext, isDeviceRooted)
    private val cpu = CpuReader(appContext, isDeviceRooted)
    private val network = NetworkReader(appContext, networkMonitor)
    private val platform = PlatformReader(appContext)
    private val publicClock = PublicGpuClock(read = ::readFirstLine)
    private val gpuDevice by lazy { if (isDeviceRooted) GpuController.default.detect() else null }

    private var gpuLoad: GpuLoad? = null
    private var isGpuRead = false

    private val activityManager by lazy(LazyThreadSafetyMode.NONE) {
        appContext.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager
    }
    private val packageManager by lazy(LazyThreadSafetyMode.NONE) { appContext.packageManager }
    private val telephonyManager by lazy(LazyThreadSafetyMode.NONE) {
        appContext.getSystemService(Context.TELEPHONY_SERVICE) as TelephonyManager
    }

    @Volatile
    private var cachedDisplayMode: DisplayMode? = null
    @Volatile
    private var cachedDisplayModeAtMs: Long = 0L

    fun getStaticDeviceInfo(storage: Pair<Long, Long> = getStorageBytes()): StaticDeviceInfo {
        val memory = memoryInfo()

        val driver = runCatching { GlInfoReader.read() }.getOrNull()
        val gpu = getGpuInfo(driver)
        val chip = HardwareFacts.model(Build.SOC_MODEL, prop("ro.vendor.soc.model"), prop("ro.board.platform"))
        val maker = HardwareFacts.valid(Build.SOC_MANUFACTURER) ?: HardwareFacts.valid(prop("ro.vendor.soc.manufacturer"))
        val family = DeviceFacts.socFamily(maker.orEmpty(), Build.HARDWARE.orEmpty(), chip.orEmpty() + " " + Build.BOARD)
        val display = defaultDisplay()
        val advertised = if (Build.VERSION.SDK_INT >= 34) memory.advertisedMem.takeIf { it > 0 } else null
        val displayInfo = getDisplayDetails()
        val romInfo = platform.detectRomInfo()
        val widevineInfo = readWidevineInfo()
        val cameras = CameraReader(appContext).read()
        val identity = DeviceIdentity.read(Build.MODEL, Build.MANUFACTURER, Build.BRAND) { prop(it) }
        val name = identity.name.orUnknown()
        val gsiInfo = platform.analyzeGsiInfo()
        val gkiInfo = platform.analyzeGkiInfo()

        return StaticDeviceInfo(
            deviceName = name,
            customName = getCustomName().takeIf { it != name }.orEmpty(),
            model = identity.model.orUnknown(),
            manufacturer = identity.maker.orUnknown(),
            brand = identity.brand.orUnknown(),
            deviceCodename = Build.DEVICE.orUnknown(),
            androidVersion = Build.VERSION.RELEASE.orUnknown(),
            apiLevel = Build.VERSION.SDK_INT,
            securityPatch = Build.VERSION.SECURITY_PATCH.orUnknown(),
            buildFingerprint = Build.FINGERPRINT.orUnknown(),
            buildId = Build.ID.orUnknown(),
            buildType = Build.TYPE.orUnknown(),
            socManufacturer = maker ?: family.takeUnless { it == "Generic" }.orUnknown(),
            socModel = chip.orUnknown(),
            hardwareSku = (HardwareFacts.valid(Build.SKU) ?: HardwareFacts.valid(prop("ro.boot.hardware.sku"))).orUnknown(),
            odmSku = HardwareFacts.valid(Build.ODM_SKU).orUnknown(),
            board = Build.BOARD,
            hardware = Build.HARDWARE,
            cpuArchitecture = Build.SUPPORTED_ABIS.firstOrNull().orUnknown(System.getProperty("os.arch").orUnknown()),
            cpuCoreCount = cpu.coreCount,
            cpuCores = cpu.coreNames(),
            cpuMaxFrequencies = cpu.maxFrequencies(),
            sharedFrequencyGroups = cpu.sharedFrequencyGroups(),
            supportedAbis = Build.SUPPORTED_ABIS.toList(),
            ramTotalMb = memory.totalMem / MIB,
            ramInstalled = advertised?.let { "%.1f GiB".format(it / 1073741824.0) }
                ?: DeviceFacts.installedRamGb(memory.totalMem)?.let { "≈ $it GiB" } ?: unknown,
            isLowRamDevice = activityManager.isLowRamDevice,
            internalTotalGb = storage.first / BYTES_IN_GB,
            storageType = getStorageType(),
            simSupported = isSimSupported(),
            activeModemCount = runCatching { telephonyManager.activeModemCount }.getOrNull(),
            isEsimSupported = packageManager.hasSystemFeature(PackageManager.FEATURE_TELEPHONY_EUICC),
            isHdrSupported = displayInfo.first,
            isWideColorGamutSupported = displayInfo.second,
            displayMultitouch = getMultitouchDetails(),
            gpuRenderer = gpu.first,
            gpuVendor = gpu.second,
            gpuOpenGlVersion = gpu.third,
            gpuVulkanVersion = getVulkanVersion(),
            cameraHardwareLevel = cameras.hardwareLevel,
            isConcurrentCameraSupported = packageManager.hasSystemFeature(PackageManager.FEATURE_CAMERA_CONCURRENT),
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
            // Ім’я функції доступне на Android 12+, константу SDK додано лише в API 34.
            isUwbSupported = packageManager.hasSystemFeature("android.hardware.uwb"),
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
            isGkiDevice = gkiInfo.detected,
            firmwareChannel = identity.firmwareChannel,
            vendorModel = identity.vendorModel,
            vendorDevice = identity.vendorDevice?.takeUnless { it.equals(Build.DEVICE, true) },
            vendorPatch = HardwareFacts.valid(prop("ro.vendor.build.security_patch")),
            platform = HardwareFacts.valid(prop("ro.board.platform")),
            buildNumber = HardwareFacts.valid(Build.VERSION.INCREMENTAL),
            modemCapacity = runCatching { telephonyManager.supportedModemCount }.getOrNull()?.takeIf { it > 0 },
            wifiCapabilities = network.capabilities(),
            firstApi = prop("ro.product.first_api_level").toIntOrNull()?.takeIf { it in 1..Build.VERSION.SDK_INT },
            mediaClass = Build.VERSION.MEDIA_PERFORMANCE_CLASS.takeIf { it > 0 },
            instructions = cpu.instructions(),
            glInfo = driver,
            ramType = listOf("ro.boot.ddr_type", "ro.vendor.ddr.type", "ro.boot.ddr").firstNotNullOfOrNull {
                Regex("LPDDR[3-6]X?").find(prop(it).uppercase())?.value
            },
            dataFs = runCatching { File("/proc/self/mounts").useLines { HardwareFacts.dataFs(it) } }.getOrNull(),
            dataSize = runCatching { appContext.filesDir.totalSpace }.getOrNull()?.takeIf { it > 0 },
            modes = runCatching {
                display?.supportedModes?.groupBy { "${it.physicalWidth}×${it.physicalHeight}" }?.entries
                    ?.joinToString("\n") { (size, modes) ->
                        val rates = modes.map { it.refreshRate }.filter { it.isFinite() && it > 0 }.sorted()
                            .map { "%.2f".format(Locale.ROOT, it).trimEnd('0').trimEnd('.') }.distinct()
                        "$size · ${rates.joinToString(", ")} Hz"
                    }
            }.getOrNull(),
            hdrFormats = runCatching {
                @Suppress("DEPRECATION")
                display?.hdrCapabilities?.supportedHdrTypes?.let(HardwareFacts::hdr)
            }.getOrNull(),
            features = listOf(
                PackageManager.FEATURE_USB_HOST to "USB Host (OTG)",
                PackageManager.FEATURE_USB_ACCESSORY to "USB Accessory",
                PackageManager.FEATURE_WIFI_DIRECT to "Wi-Fi Direct",
                PackageManager.FEATURE_WIFI_AWARE to "Wi-Fi Aware",
                PackageManager.FEATURE_WIFI_RTT to "Wi-Fi RTT",
                PackageManager.FEATURE_BLUETOOTH_LE to "Bluetooth LE",
                PackageManager.FEATURE_LOCATION_GPS to "GPS",
                PackageManager.FEATURE_CONSUMER_IR to "IR",
                PackageManager.FEATURE_NFC_HOST_CARD_EMULATION to "NFC HCE",
                PackageManager.FEATURE_STRONGBOX_KEYSTORE to "StrongBox"
            ).filter { runCatching { packageManager.hasSystemFeature(it.first) }.getOrDefault(false) }
                .joinToString(" · ") { it.second }.ifEmpty { null }
        )
    }

    /** На головній сторінці не опитуємо мережу, дисплей, GPU та частоти ядер. */
    fun homeStats(previous: LiveStats): LiveStats {
        val memory = memoryInfo()
        val storage = getStorageBytes()
        val battery = battery.summary()
        return previous.nextSummary(
            memory.usedMb, memory.totalMem / MIB, storage,
            battery.percent, battery.isCharging, battery.temperatureC, cpu.getCpuTemperature(), SystemClock.elapsedRealtime()
        )
    }

    /** @param parts що виміряти зараз. Для решти беремо попередні значення; якщо їх ще немає, читаємо один раз. */
    fun getDynamicDeviceInfo(
        storage: Pair<Long, Long> = getStorageBytes(), parts: Set<LivePart> = LivePart.entries.toSet()
    ): DynamicDeviceInfo {
        val memory = memoryInfo()
        val battery = if (LivePart.BATTERY in parts) battery.snapshot() else battery.snapshot(ANY_AGE)
        val connectivity = if (LivePart.NETWORK in parts) network.snapshot() else network.snapshot(ANY_AGE)
        val cpuRuntime = cpu.snapshot(if (LivePart.CPU in parts) 0 else ANY_AGE)
        if (LivePart.CPU in parts || !isGpuRead) {
            gpuLoad = gpuDevice?.let(GpuController.default::readLoad) ?: publicClock.mhz()?.let { GpuLoad(it, null) }
            isGpuRead = true
        }
        val displayMode = if (LivePart.DISPLAY in parts) displayMode() else displayMode(ANY_AGE)
        val elapsed = SystemClock.elapsedRealtime()
        val awake = SystemClock.uptimeMillis()

        return DynamicDeviceInfo(
            ramUsedMb = memory.usedMb,
            ramFreeMb = memory.totalMem / MIB - memory.usedMb,
            internalFreeGb = storage.second / BYTES_IN_GB,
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
            batteryHealthPercent = battery.healthPercent,
            chargeTimeRemainingMs = battery.chargeTimeRemainingMs,
            remainingMah = battery.remainingMah,
            remainingMwh = battery.remainingMwh,
            networkOperator = connectivity.networkOperator,
            networkType = connectivity.networkType,
            ipv4Address = connectivity.ipv4Address,
            ipv6Address = connectivity.ipv6Address,
            displayRefreshRate = displayMode.refreshRate,
            displayResolution = displayMode.resolution,
            displayDensityDpi = getDisplayDensityDpi(),
            swapMiB = if (LivePart.MEMORY in parts) readSwapMiB() else null,
            wifiLinkSpeedMbps = connectivity.wifiLinkSpeedMbps,
            wifiStandard = connectivity.wifiStandard,
            wifiFrequency = connectivity.wifiFrequency,
            wifiRssi = connectivity.wifiRssi,
            cpuFrequencies = cpuRuntime.frequencies,
            cpuGovernor = cpuRuntime.governor,
            cpuTemperatureC = cpuRuntime.temperatureC,
            gpuLoad = gpuLoad,
            thermalThrottlingStatus = cpuRuntime.thermalStatus,
            systemUptimeMs = elapsed,
            suspendMs = suspendedMs(elapsed, awake),
            cpuSensor = cpuRuntime.sensor,
            cpuUsagePercent = cpuRuntime.usagePercent,
            isCpuUsagePending = cpuRuntime.isUsagePending,
            gpuTemperatureC = cpuRuntime.gpuTemperatureC,
            skinTemperatureC = cpuRuntime.skinTemperatureC,
            gpuSource = gpuLoad?.takeIf { it.mhz != null || it.percent != null }?.let { gpuDevice?.run { loadPath ?: clockPath } ?: publicClock.path },
            isRooted = isDeviceRooted
        )
    }

    /** Торгова назва від виробника; ім'я, яке дав користувач, показуємо окремо. */
    private fun getCustomName(): String = runCatching {
        Settings.Global.getString(appContext.contentResolver, Settings.Global.DEVICE_NAME)
    }.getOrNull().orEmpty().trim()

    private fun getStorageType(): String {
        val disk = if (isDeviceRooted) DataDisk.detect() else null
        if (disk != null) {
            val model = RootManager.readNode("/sys/block/${disk.name}/device/model") ?: RootManager.readNode("/sys/block/${disk.name}/device/name")
            return listOfNotNull(disk.type, model?.trim(), disk.name).joinToString(" · ")
        }
        return DeviceFacts.storageType(listOf("ro.boot.bootdevice", "ro.boot.boot_devices").joinToString(" ") { prop(it) }) ?: unknown
    }

    private fun getSensors(): List<SensorInfo> = runCatching {
        (appContext.getSystemService(Context.SENSOR_SERVICE) as SensorManager).getSensorList(Sensor.TYPE_ALL)
            .map { SensorInfo(DeviceFacts.sensorType(it.stringType.orEmpty()), it.name.orEmpty().trim()) }
            .distinct()
    }.getOrDefault(emptyList())

    fun isLowRamDeviceFast(): Boolean = activityManager.isLowRamDevice

    private class DisplayMode(val refreshRate: Int, val resolution: String)

    /** Частота й роздільність — з одного звернення до системи. */
    private fun displayMode(maxAgeMs: Long = 3_000L): DisplayMode {
        val now = SystemClock.elapsedRealtime()
        cachedDisplayMode?.let { if (now - cachedDisplayModeAtMs <= maxAgeMs) return it }
        val display = defaultDisplay()
        return DisplayMode(getDisplayRefreshRate(display), getDisplayResolution(display)).also {
            cachedDisplayMode = it
            cachedDisplayModeAtMs = now
        }
    }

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
            runCatching { mediaDrm?.close() }
        }
    }

    private fun safeDrmString(mediaDrm: MediaDrm, key: String): String =
        runCatching { mediaDrm.getPropertyString(key) }
            .getOrNull()
            .orUnknown()

    private fun defaultDisplay(): Display? = runCatching {
        appContext.getSystemService(DisplayManager::class.java).getDisplay(Display.DEFAULT_DISPLAY)
    }.getOrNull()

    private fun getDisplayDetails(): Pair<Boolean, Boolean> {
        val display = defaultDisplay() ?: return false to false
        val isHdr = runCatching { display.isHdr }.getOrDefault(false)
        val isWcg = runCatching { display.isWideColorGamut }.getOrDefault(false)
        return isHdr to isWcg
    }

    private fun getDisplayRefreshRate(display: Display?): Int {
        if (display == null) return 0
        val refreshRate = runCatching { display.mode.refreshRate }
            .getOrNull()
            ?.takeIf { it > 0f }
            ?: runCatching { display.refreshRate }.getOrDefault(0f)
        return refreshRate.takeIf { it.isFinite() && it > 0f }?.roundToInt() ?: 0
    }

    private fun getMultitouchDetails(): String = when {
        packageManager.hasSystemFeature(PackageManager.FEATURE_TOUCHSCREEN_MULTITOUCH_JAZZHAND) -> str(R.string.value_touch_5)
        packageManager.hasSystemFeature(PackageManager.FEATURE_TOUCHSCREEN_MULTITOUCH_DISTINCT) -> str(R.string.value_touch_2)
        packageManager.hasSystemFeature(PackageManager.FEATURE_TOUCHSCREEN_MULTITOUCH) -> str(R.string.value_touch_basic)
        packageManager.hasSystemFeature(PackageManager.FEATURE_TOUCHSCREEN) -> str(R.string.value_touch_single)
        else -> str(R.string.common_not_supported)
    }

    private fun memoryInfo() = ActivityManager.MemoryInfo().also(activityManager::getMemoryInfo)

    private val ActivityManager.MemoryInfo.usedMb: Long
        get() = (totalMem - availMem).coerceIn(0L, totalMem) / MIB

    /**
     * Повний і вільний обсяг накопичувача. Розділ /data менший за саму пам'ять, тож увесь обсяг,
     * як у системних налаштуваннях, знає лише ця служба.
     */
    private var cachedStorage: Pair<Long, Long>? = null
    private var storageReadAt = 0L

    // Binder queries for storage are much slower than sampling the CPU.
    fun getStorageBytes(isShown: Boolean = true): Pair<Long, Long> {
        val now = SystemClock.elapsedRealtime()
        cachedStorage?.let { if (!isShown || now - storageReadAt < 15_000L) return it }
        return readStorageBytes().also {
            cachedStorage = it
            storageReadAt = now
        }
    }

    private fun readStorageBytes(): Pair<Long, Long> = runCatching {
        val stats = appContext.getSystemService(Context.STORAGE_STATS_SERVICE) as StorageStatsManager
        stats.getTotalBytes(StorageManager.UUID_DEFAULT) to stats.getFreeBytes(StorageManager.UUID_DEFAULT)
    }.getOrElse { appContext.filesDir.totalSpace to appContext.filesDir.freeSpace }

    private fun getGpuInfo(driver: GlInfo?): Triple<String, String, String> {
        if (driver != null) {
            return Triple(
                driver.renderer,
                DeviceFacts.gpuVendor("${driver.renderer} ${driver.vendor}") ?: driver.vendor.orUnknown(),
                driver.version.orUnknown()
            )
        }
        val names = listOf("ro.hardware.egl", "ro.hardware.vulkan").mapNotNull { HardwareFacts.valid(prop(it)) }
        return Triple(
            unknown,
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

    private fun getDisplayResolution(display: Display?): String {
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
            val bounds = windowManager.currentWindowMetrics.bounds
            "${bounds.width()}x${bounds.height()}"
        }.getOrDefault(unknown)
    }

    private fun readSwapMiB(): Long? = runCatching { File("/proc/meminfo").useLines { HardwareFacts.swapMiB(it) } }.getOrNull()

    private fun getDisplayDensityDpi(): Int = appContext.resources.displayMetrics.densityDpi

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

    private companion object {
        const val MIB = 1024L * 1024L

        /** Узяти попереднє значення, хоч яке воно давнє. */
        const val ANY_AGE = Long.MAX_VALUE
    }
}
