package com.craftforge.app.data

import android.content.Context
import android.graphics.ImageFormat
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraManager
import android.util.Size
import kotlin.math.roundToInt

class CameraReader(context: Context) : InfoReader(context) {

    fun read(): CameraSummary = runCatching {
        val manager = appContext.getSystemService(Context.CAMERA_SERVICE) as CameraManager
        val listed = manager.cameraIdList.associateWith(manager::getCameraCharacteristics)
        // Логічна камера об'єднує кілька фізичних, і окремо в списку їх може не бути.
        val physical = listed.values.flatMap { it.physicalCameraIds }.toSet().minus(listed.keys)
            .mapNotNull { id -> runCatching { id to manager.getCameraCharacteristics(id) }.getOrNull() }
        val lenses = (listed.filterValues { it.physicalCameraIds.isEmpty() || physical.isEmpty() }.toList() + physical)
            .mapNotNull { (_, characteristics) -> lens(characteristics) }
            .distinct()
        val level = listed.values
            .map { it.get(CameraCharacteristics.INFO_SUPPORTED_HARDWARE_LEVEL) ?: CameraCharacteristics.INFO_SUPPORTED_HARDWARE_LEVEL_LEGACY }
            .maxByOrNull(::hardwareLevelScore)
        // Логічна камера може повідомляти більшу роздільність, ніж її складові.
        val all = lenses + listed.values.mapNotNull(::lens)

        fun best(isFront: Boolean) = all.filter { it.isFront == isFront }.maxOfOrNull { it.megapixels }
            ?.takeIf { it > 0 }?.let { "$it MP" } ?: unknown

        CameraSummary(
            hardwareLevel = level?.let(::hardwareLevelLabel) ?: unknown,
            rearMegapixels = best(isFront = false),
            frontMegapixels = best(isFront = true),
            lenses = lenses.sortedBy { it.isFront }
        )
    }.getOrElse { CameraSummary(unknown, unknown, unknown, emptyList()) }

    private fun lens(characteristics: CameraCharacteristics): CameraLens? {
        val isFront = when (characteristics.get(CameraCharacteristics.LENS_FACING)) {
            CameraCharacteristics.LENS_FACING_FRONT -> true
            CameraCharacteristics.LENS_FACING_BACK -> false
            else -> return null
        }
        // Сенсори з об'єднанням пікселів (50 Мп -> 12 Мп) повну роздільність віддають окремо.
        val streams = characteristics.get(CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP)
        val sizes = listOfNotNull(
            characteristics.get(CameraCharacteristics.SENSOR_INFO_PIXEL_ARRAY_SIZE_MAXIMUM_RESOLUTION),
            characteristics.get(CameraCharacteristics.SENSOR_INFO_ACTIVE_ARRAY_SIZE)?.let { Size(it.width(), it.height()) }
        ) + streams?.getHighResolutionOutputSizes(ImageFormat.JPEG).orEmpty()
        val focal = characteristics.get(CameraCharacteristics.LENS_INFO_AVAILABLE_FOCAL_LENGTHS)?.firstOrNull()
        val sensor = characteristics.get(CameraCharacteristics.SENSOR_INFO_PHYSICAL_SIZE)
        return CameraLens(
            isFront = isFront,
            megapixels = (sizes.maxOfOrNull { it.width.toLong() * it.height } ?: 0L).let { (it / 1_000_000.0).roundToInt() },
            aperture = characteristics.get(CameraCharacteristics.LENS_INFO_AVAILABLE_APERTURES)?.firstOrNull(),
            equivalentFocalMm = if (focal != null && sensor != null) DeviceFacts.equivalentFocalMm(focal, sensor.width, sensor.height) else null
        )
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
