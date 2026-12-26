package com.craftforge.app.data

import android.content.Context
import android.graphics.ImageFormat
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraManager
import android.util.Size
import com.craftforge.app.R
import kotlin.math.roundToInt

class CameraReader(context: Context) : InfoReader(context) {

    fun read(): CameraSummary = runCatching {
        val manager = appContext.getSystemService(Context.CAMERA_SERVICE) as CameraManager
        // Відмова доступу до одного модуля не повинна приховувати решту.
        val listed = readable(manager.cameraIdList.toList(), manager::getCameraCharacteristics)
        val children = listed.mapValues { (_, camera) -> runCatching { camera.physicalCameraIds }.getOrDefault(emptySet()) }
        val ids = children.values.flatten().distinct() - listed.keys
        val cameras = listed + readable(ids, manager::getCameraCharacteristics)
        val all = cameras.mapNotNull { (id, camera) -> runCatching { lens(id, camera) }.getOrNull() }
        // Логічна камера має власні режими, яких немає в окремих фізичних модулів.
        val level = listed.values.mapNotNull { it.optional(CameraCharacteristics.INFO_SUPPORTED_HARDWARE_LEVEL) }
            .maxByOrNull(::hardwareLevelScore)

        fun best(isFront: Boolean) = all.filter { it.isFront == isFront }.maxOfOrNull { it.megapixels }
            ?.takeIf { it > 0 }?.let { "$it MP" } ?: unknown

        CameraSummary(
            hardwareLevel = level?.let(::hardwareLevelLabel) ?: unknown,
            rearMegapixels = best(isFront = false),
            frontMegapixels = best(isFront = true),
            lenses = all.sortedBy { it.isFront }
        )
    }.getOrElse { CameraSummary(unknown, unknown, unknown, emptyList()) }

    private fun <T> CameraCharacteristics.optional(key: CameraCharacteristics.Key<T>): T? = runCatching { get(key) }.getOrNull()

    private fun lens(id: String, characteristics: CameraCharacteristics): CameraLens? {
        val isFront = when (characteristics.optional(CameraCharacteristics.LENS_FACING)) {
            CameraCharacteristics.LENS_FACING_FRONT -> true
            CameraCharacteristics.LENS_FACING_BACK -> false
            else -> return null
        }
        val streams = characteristics.optional(CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP)
        val sizes = listOfNotNull(
            characteristics.optional(CameraCharacteristics.SENSOR_INFO_PIXEL_ARRAY_SIZE_MAXIMUM_RESOLUTION),
            characteristics.optional(CameraCharacteristics.SENSOR_INFO_ACTIVE_ARRAY_SIZE)?.let { Size(it.width(), it.height()) },
            characteristics.optional(CameraCharacteristics.SENSOR_INFO_PIXEL_ARRAY_SIZE)
        ) + runCatching { streams?.getHighResolutionOutputSizes(ImageFormat.JPEG) }.getOrNull().orEmpty() +
            runCatching { streams?.getOutputSizes(ImageFormat.JPEG) }.getOrNull().orEmpty()
        val largest = sizes.filter { it.width > 0 && it.height > 0 }.maxByOrNull { it.width.toLong() * it.height }
        val focal = characteristics.optional(CameraCharacteristics.LENS_INFO_AVAILABLE_FOCAL_LENGTHS)?.firstOrNull()
        val sensor = characteristics.optional(CameraCharacteristics.SENSOR_INFO_PHYSICAL_SIZE)
        val modes = characteristics.optional(CameraCharacteristics.REQUEST_AVAILABLE_CAPABILITIES)?.toSet().orEmpty()
        return CameraLens(
            id = id,
            isFront = isFront,
            resolution = largest?.let { "${it.width}×${it.height}" },
            megapixels = largest?.let { (it.width.toLong() * it.height / 1_000_000.0).roundToInt() } ?: 0,
            aperture = characteristics.optional(CameraCharacteristics.LENS_INFO_AVAILABLE_APERTURES)?.firstOrNull { it.isFinite() && it > 0 },
            equivalentFocalMm = if (focal != null && sensor != null) DeviceFacts.equivalentFocalMm(focal, sensor.width, sensor.height) else null,
            sensitivity = characteristics.optional(CameraCharacteristics.SENSOR_INFO_SENSITIVITY_RANGE)?.let { "ISO ${it.lower}–${it.upper}" },
            capabilities = buildList {
                if (CameraCharacteristics.REQUEST_AVAILABLE_CAPABILITIES_RAW in modes) add("RAW")
                if (CameraCharacteristics.REQUEST_AVAILABLE_CAPABILITIES_MANUAL_SENSOR in modes) add(str(R.string.hw_manual))
                if (CameraCharacteristics.REQUEST_AVAILABLE_CAPABILITIES_CONSTRAINED_HIGH_SPEED_VIDEO in modes) add(str(R.string.hw_high_speed))
                if (CameraCharacteristics.REQUEST_AVAILABLE_CAPABILITIES_LOGICAL_MULTI_CAMERA in modes) add(str(R.string.hw_logical))
                if (characteristics.optional(CameraCharacteristics.FLASH_INFO_AVAILABLE) == true) add(str(R.string.hw_flash))
                if (characteristics.optional(CameraCharacteristics.LENS_INFO_AVAILABLE_OPTICAL_STABILIZATION)
                        ?.contains(CameraCharacteristics.LENS_OPTICAL_STABILIZATION_MODE_ON) == true) add("OIS")
                if (characteristics.optional(CameraCharacteristics.CONTROL_AVAILABLE_VIDEO_STABILIZATION_MODES)
                        ?.contains(CameraCharacteristics.CONTROL_VIDEO_STABILIZATION_MODE_ON) == true) add("EIS")
            }
        )
    }

    internal companion object {
        fun <T> readable(ids: List<String>, read: (String) -> T): Map<String, T> =
            ids.mapNotNull { id -> runCatching { id to read(id) }.getOrNull() }.toMap()
    }

    private fun hardwareLevelScore(level: Int): Int = when (level) {
        CameraCharacteristics.INFO_SUPPORTED_HARDWARE_LEVEL_3 -> 5
        CameraCharacteristics.INFO_SUPPORTED_HARDWARE_LEVEL_FULL -> 4
        CameraCharacteristics.INFO_SUPPORTED_HARDWARE_LEVEL_EXTERNAL -> 3
        CameraCharacteristics.INFO_SUPPORTED_HARDWARE_LEVEL_LIMITED -> 2
        CameraCharacteristics.INFO_SUPPORTED_HARDWARE_LEVEL_LEGACY -> 1
        else -> 0
    }

    private fun hardwareLevelLabel(level: Int): String = when (level) {
        CameraCharacteristics.INFO_SUPPORTED_HARDWARE_LEVEL_3 -> "Level 3"
        CameraCharacteristics.INFO_SUPPORTED_HARDWARE_LEVEL_FULL -> "Full"
        CameraCharacteristics.INFO_SUPPORTED_HARDWARE_LEVEL_EXTERNAL -> "External"
        CameraCharacteristics.INFO_SUPPORTED_HARDWARE_LEVEL_LIMITED -> "Limited"
        CameraCharacteristics.INFO_SUPPORTED_HARDWARE_LEVEL_LEGACY -> "Legacy"
        else -> unknown
    }
}
