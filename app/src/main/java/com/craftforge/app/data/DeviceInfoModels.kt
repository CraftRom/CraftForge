package com.craftforge.app.data

import com.craftforge.app.util.GpuLoad
import java.util.UUID

data class StaticDeviceInfo(
    val deviceName: String,
    /** Назва, яку пристрою дав користувач; порожня, якщо не відрізняється. */
    val customName: String,
    val model: String,
    val manufacturer: String,
    val brand: String,
    val deviceCodename: String,
    val androidVersion: String,
    val apiLevel: Int,
    val securityPatch: String,
    val buildFingerprint: String,
    val buildId: String,
    val buildType: String,
    val socManufacturer: String,
    val socModel: String,
    val hardwareSku: String,
    val odmSku: String,
    val board: String?,
    val hardware: String?,
    val cpuArchitecture: String,
    val cpuCoreCount: Int,
    val cpuCores: String,
    val cpuMaxFrequencies: List<Int>,
    val sharedFrequencyGroups: String? = null,
    val supportedAbis: List<String>,
    val ramTotalMb: Long,
    val ramInstalled: String,
    val isLowRamDevice: Boolean,
    val internalTotalGb: Long,
    val storageType: String,
    val simSupported: Boolean,
    val activeModemCount: Int?,
    val isEsimSupported: Boolean,
    val isHdrSupported: Boolean,
    val isWideColorGamutSupported: Boolean,
    val displayMultitouch: String,
    val gpuRenderer: String,
    val gpuVendor: String,
    val gpuOpenGlVersion: String,
    val gpuVulkanVersion: String?,
    val cameraHardwareLevel: String,
    val isConcurrentCameraSupported: Boolean,
    val rearCameraMegapixels: String,
    val frontCameraMegapixels: String,
    val cameras: List<CameraLens>,
    val widevineVendor: String,
    val widevineVersion: String,
    val widevineDescription: String,
    val widevineAlgorithms: String,
    val widevineSecurityLevel: String,
    val widevineMaxHdcp: String,
    val dalvikHeapSizeMb: Int,
    val bluetoothVersion: String?,
    val timezone: String,
    val language: String,
    val isNfcSupported: Boolean,
    val isWifiSupported: Boolean,
    val isBluetoothSupported: Boolean,
    val isUwbSupported: Boolean,
    val hasFingerprintSensor: Boolean,
    val sensors: List<SensorInfo>,
    val batteryDesignMah: Int?,
    val kernelVersion: String?,
    val miuiVersion: String,
    val romFamily: String,
    val romVersion: String,
    val romType: String,
    /** null, доки користувач не відповів на запит root-менеджера. */
    val isRooted: Boolean?,
    val rootStatus: String,
    val isTrebleSupported: Boolean,
    val isSeamlessUpdateSupported: Boolean,
    val isDynamicPartitions: Boolean,
    val isRetrofitDynamicPartitions: Boolean,
    val virtualAbStatus: String,
    val isSystemAsRoot: Boolean,
    val gsiStatus: String,
    val gsiEvidence: String,
    val gkiStatus: String,
    val gkiEvidence: String,
    val isGsiDevice: Boolean,
    val isGkiDevice: Boolean,
    val firmwareChannel: String? = null,
    val vendorModel: String? = null,
    val vendorDevice: String? = null,
    val vendorPatch: String? = null,
    val platform: String? = null,
    val buildNumber: String? = null,
    val modemCapacity: Int? = null,
    val wifiCapabilities: String? = null,
    val firstApi: Int? = null,
    val mediaClass: Int? = null,
    val instructions: String? = null,
    val glInfo: GlInfo? = null,
    val ramType: String? = null,
    val dataFs: String? = null,
    val dataSize: Long? = null,
    val modes: String? = null,
    val hdrFormats: String? = null,
    val features: String? = null
)

data class DynamicDeviceInfo(
    val ramUsedMb: Long,
    val ramFreeMb: Long,
    val internalFreeGb: Long,
    val batteryPercent: Int?,
    val batteryStatus: String,
    val batteryHealth: String,
    val batteryTechnology: String,
    val batteryTemperatureC: Float?,
    val batteryVoltageMv: Int,
    val batteryCurrentMa: Int,
    val batteryPowerWatts: Double,
    val chargingSource: String,
    val isCharging: Boolean,
    val isFastCharging: Boolean,
    val batteryCycleCount: Int,
    val batteryFullMah: Int?,
    val chargeTimeRemainingMs: Long,
    val remainingMah: Int? = null,
    val remainingMwh: Long? = null,
    val networkOperator: String?,
    val networkType: String?,
    val ipv4Address: String,
    val ipv6Address: String,
    val displayRefreshRate: Int,
    /** Роздільність, щільність і підкачку змінюють і на ходу, зокрема із самого застосунку. */
    val displayResolution: String,
    val displayDensityDpi: Int,
    val swapMiB: Long? = null,
    val wifiLinkSpeedMbps: Int?,
    val wifiStandard: String?,
    val cpuFrequencies: List<Int>,
    val cpuGovernor: String?,
    val cpuTemperatureC: Float?,
    val gpuLoad: GpuLoad?,
    val thermalThrottlingStatus: String,
    val systemUptimeMs: Long,
    val suspendMs: Long? = null,
    val cpuSensor: String? = null,
    val cpuUsagePercent: Int? = null,
    val isCpuUsagePending: Boolean = false,
    /** Вузол, з якого прочитано частоту чи навантаження GPU. */
    val gpuSource: String? = null,
    /** Від цього залежить, чому показника немає. */
    val isRooted: Boolean = false,
    val wifiFrequency: Int? = null,
    val wifiRssi: Int? = null,
    /** Скільки лишилося від початкової ємності, за оцінкою системи. */
    val batteryHealthPercent: Int? = null,
    val gpuTemperatureC: Float? = null,
    /** Корпус: саме за ним система вирішує, коли сповільнити телефон. */
    val skinTemperatureC: Float? = null
)

data class RomInfo(
    val displayName: String,
    val family: String,
    val version: String,
    val type: String
)

data class WidevineInfo(
    val vendor: String,
    val version: String,
    val description: String,
    val algorithms: String,
    val securityLevel: String,
    val maxHdcp: String
)

data class CameraSummary(
    val hardwareLevel: String,
    val rearMegapixels: String,
    val frontMegapixels: String,
    val lenses: List<CameraLens>
)

data class CameraLens(
    val isFront: Boolean,
    val megapixels: Int,
    val aperture: Float?,
    /** Фокусна відстань у перерахунку на повний кадр. */
    val equivalentFocalMm: Int?,
    val id: String = "",
    val resolution: String? = null,
    val capabilities: List<String> = emptyList(),
    val sensitivity: String? = null
)

data class SensorInfo(val type: String, val name: String)

data class CompatibilityResult(
    val detected: Boolean,
    val status: String,
    val evidence: String
)

data class BatteryRealtimeSnapshot(
    val percent: Int?,
    val status: String,
    val health: String,
    val technology: String,
    val temperatureC: Float?,
    val voltageMv: Int,
    val currentMa: Int,
    val powerWatts: Double,
    val chargingSource: String,
    val isCharging: Boolean,
    val isFastCharging: Boolean,
    val cycleCount: Int,
    val fullMah: Int?,
    val chargeTimeRemainingMs: Long,
    val remainingMah: Int? = null,
    val remainingMwh: Long? = null,
    val healthPercent: Int? = null
)

data class ConnectivitySnapshot(
    val networkOperator: String?,
    val networkType: String?,
    val ipv4Address: String,
    val ipv6Address: String,
    val wifiLinkSpeedMbps: Int?,
    val wifiStandard: String?,
    val wifiFrequency: Int? = null,
    val wifiRssi: Int? = null
)

data class CpuRuntimeSnapshot(
    val frequencies: List<Int>,
    val governor: String?,
    val temperatureC: Float?,
    val thermalStatus: String,
    val sensor: String?,
    val usagePercent: Int?,
    /** Лічильники читаються, але для частки потрібні два виміри. */
    val isUsagePending: Boolean = false,
    val gpuTemperatureC: Float? = null,
    val skinTemperatureC: Float? = null
)

/** Обсяг накопичувача система й виробники рахують десятковими гігабайтами. */
const val BYTES_IN_GB = 1_000_000_000L

/** Ідентифікатор Widevine з реєстру DASH-IF. */
val WIDEVINE_UUID: UUID = UUID.fromString("edef8ba9-79d6-4ace-a3c8-27dcd51d21ed")
