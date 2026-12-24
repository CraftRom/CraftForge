package com.craftforge.app.data

import android.content.Context
import android.os.Build
import com.craftforge.app.R
import com.craftforge.app.util.RootManager
import java.io.File
import java.util.Locale

/** Прошивка, ядро, розділи та root-менеджер. */
class PlatformReader(context: Context) : InfoReader(context) {

    val kernelVersion: String by lazy { readKernelVersion() }

    fun analyzeGsiInfo(): CompatibilityResult {
        val evidence = linkedSetOf<String>()
        val props = mapOf(
            "ro.product.system.name" to prop("ro.product.system.name"),
            "ro.product.system.device" to prop("ro.product.system.device"),
            "ro.build.flavor" to prop("ro.build.flavor"),
            "ro.product.name" to prop("ro.product.name"),
            "ro.system.build.fingerprint" to prop("ro.system.build.fingerprint"),
            "ro.system_ext.build.fingerprint" to prop("ro.system_ext.build.fingerprint"),
            "ro.build.description" to prop("ro.build.description")
        )

        props.forEach { (key, value) ->
            val normalized = value.lowercase(Locale.ROOT)
            when {
                normalized.contains("treble_") -> evidence += "$key contains treble_"
                normalized.contains("gsi") -> evidence += "$key contains gsi"
                normalized.contains("phh") -> evidence += "$key contains phh"
                normalized.contains("aosp") -> evidence += "$key contains aosp"
                normalized.contains("generic") -> evidence += "$key contains generic"
            }
        }

        val phhProps = listOf(
            "persist.sys.phh.mainkeys",
            "persist.sys.phh.disable_audio_effects",
            "ro.treble.phh.rom_hal_version"
        ).filter { prop(it).isNotBlank() }
        if (phhProps.isNotEmpty()) evidence += "PHH props: ${phhProps.joinToString()}"

        val gsiMarkers = listOf(
            "/system/phh" to "PHH system marker",
            "/system/bin/phh-su" to "phh-su present",
            "/system/etc/treble_app_compat.xml" to "Treble app compat file"
        ).filter { File(it.first).exists() }.map { it.second }
        evidence += gsiMarkers

        val systemFp = prop("ro.system.build.fingerprint")
        val vendorFp = prop("ro.vendor.build.fingerprint")
        if (systemFp.isNotBlank() && vendorFp.isNotBlank()) {
            val systemBrand = systemFp.substringBefore('/').substringBefore(':').lowercase(Locale.ROOT)
            val vendorBrand = vendorFp.substringBefore('/').substringBefore(':').lowercase(Locale.ROOT)
            if (systemBrand.isNotBlank() && vendorBrand.isNotBlank() && systemBrand != vendorBrand) {
                evidence += "system/vendor fingerprint mismatch"
            }
        }

        val strong = evidence.any {
            it.contains("phh", ignoreCase = true) ||
                it.contains("contains gsi", ignoreCase = true) ||
                it.contains("contains treble_", ignoreCase = true)
        }
        // Поодинці ці ознаки бувають і на заводських прошивках: Pixel має "generic" у назві системи,
        // а Xiaomi — різні бренди у відбитках system і vendor.
        val medium = evidence.any { it.contains("fingerprint mismatch") } &&
            evidence.any { it.contains("contains aosp") || it.contains("contains generic") }

        return when {
            strong -> CompatibilityResult(
                detected = true,
                status = str(R.string.value_detected),
                evidence = evidence.take(3).joinToString(" • ")
            )
            medium -> CompatibilityResult(
                detected = true,
                status = str(R.string.value_likely),
                evidence = evidence.take(3).joinToString(" • ")
            )
            else -> CompatibilityResult(
                detected = false,
                status = str(R.string.value_not_detected),
                evidence = if (checkIsDynamicPartitions() && prop("ro.treble.enabled") == "true") {
                    str(R.string.value_gsi_none_treble)
                } else {
                    str(R.string.value_gsi_none)
                }
            )
        }
    }

    fun analyzeGkiInfo(): CompatibilityResult {
        val evidence = linkedSetOf<String>()
        val version = kernelVersion.lowercase(Locale.ROOT)
        val cmdline = readFirstLine("/proc/cmdline").orEmpty().lowercase(Locale.ROOT)
        val bootConfig = readFirstLine("/proc/bootconfig").orEmpty().lowercase(Locale.ROOT)
        val firstApiLevel = prop("ro.product.first_api_level").toIntOrNull()
            ?: prop("ro.board.first_api_level").toIntOrNull()

        if (version.contains("gki")) evidence += "/proc/version contains gki"
        if (DeviceFacts.isAndroidCommonKernel(version)) {
            evidence += "/proc/version matches android common kernel pattern"
        }
        if (cmdline.contains("androidboot.hardware") && cmdline.contains("bootconfig")) {
            evidence += "/proc/cmdline exposes modern bootconfig markers"
        }
        if (bootConfig.contains("androidboot.")) {
            evidence += "/proc/bootconfig available"
        }
        if (firstApiLevel != null && firstApiLevel >= 31) {
            evidence += "first API level $firstApiLevel suggests GKI era launch"
        }

        val match = Regex("""(\d+)\.(\d+)\.(\d+)-android(\d+)-""").find(version)
        val kernelMajor = match?.groupValues?.getOrNull(1)?.toIntOrNull() ?: 0
        val kernelMinor = match?.groupValues?.getOrNull(2)?.toIntOrNull() ?: 0
        if ((kernelMajor > 5 || (kernelMajor == 5 && kernelMinor >= 4)) && firstApiLevel != null && firstApiLevel >= 31) {
            evidence += "kernel >= 5.4 on Android 12+ launch device"
        }

        val strong = evidence.any { it.contains("contains gki") || it.contains("android common kernel pattern") }
        val medium = evidence.size >= 2

        return when {
            strong -> CompatibilityResult(
                detected = true,
                status = str(R.string.value_detected),
                evidence = evidence.take(3).joinToString(" • ")
            )
            medium -> CompatibilityResult(
                detected = true,
                status = str(R.string.value_likely),
                evidence = evidence.take(3).joinToString(" • ")
            )
            else -> CompatibilityResult(
                detected = false,
                status = str(R.string.value_not_detected),
                evidence = if (version.contains("perf+") || version.contains("silvercore") || version.contains("eas")) {
                    str(R.string.value_gki_none_custom)
                } else {
                    str(R.string.value_gki_none)
                }
            )
        }
    }

    fun checkIsDynamicPartitions(): Boolean {
        if (prop("ro.boot.dynamic_partitions") == "true") return true
        val mapperPaths = listOf(
            "/dev/block/mapper/system",
            "/dev/block/mapper/system_a",
            "/dev/block/mapper/vendor",
            "/dev/block/mapper/vendor_a"
        )
        if (mapperPaths.any { File(it).exists() }) return true
        return File("/dev/block/by-name/super").exists()
    }

    fun getVirtualAbStatus(): String {
        // Утиліти snapshotctl/snapuserd є в кожному образі Android, тож про підтримку свідчать лише властивості.
        val isVab = prop("ro.virtual_ab.enabled") == "true"
        val isVabc = prop("ro.virtual_ab.compression.enabled") == "true"
        val isRetrofit = prop("ro.virtual_ab.retrofit") == "true"

        if (!isVab) return str(R.string.common_not_supported)

        return when {
            isVabc && isRetrofit -> str(R.string.value_vab_compressed_retrofit)
            isVabc -> str(R.string.value_vab_compressed)
            isRetrofit -> str(R.string.value_vab_retrofit)
            else -> str(R.string.value_vab_standard)
        }
    }

    fun checkIsSeamlessUpdateSupported(): Boolean {
        if (prop("ro.build.ab_update", "false") == "true") return true
        val abPaths = listOf(
            "/dev/block/by-name/boot_a",
            "/dev/block/by-name/system_a",
            "/dev/block/mapper/system_a"
        )
        return abPaths.any { File(it).exists() }
    }

    fun checkIsSystemAsRoot(): Boolean {
        if (prop("ro.build.system_root_image") == "true") return true
        if (prop("ro.boot.system_root_image") == "true") return true
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) return true

        return runCatching {
            File("/proc/mounts")
                .takeIf(File::exists)
                ?.readLines()
                ?.any { line ->
                    val parts = line.split(" ")
                    parts.size >= 3 && parts[1] == "/" && parts[2] !in setOf("rootfs", "tmpfs")
                } == true
        }.getOrDefault(false)
    }

    fun detectRomInfo(): RomInfo {
        fun versioned(display: String, family: String, version: String, type: String) = RomInfo(
            displayName = if (version.isBlank()) display else "$display $version".trim(),
            family = family,
            version = version.ifBlank { unknown },
            type = type
        )

        DeviceFacts.detectRom { prop(it) }?.let { rom ->
            return versioned(rom.name, rom.family, rom.version, if (rom.isCustom) str(R.string.value_rom_custom) else "OEM")
        }
        prop("ro.modversion").takeIf { it.isNotBlank() }?.let { version ->
            val custom = str(R.string.value_rom_custom)
            return versioned(custom, custom, version, custom)
        }

        val buildDisplay = Build.DISPLAY.orUnknown("")
        val buildFlavor = prop("ro.build.flavor")
        val fingerprint = Build.FINGERPRINT.orUnknown("")
        return when {
            buildDisplay.contains("userdebug", ignoreCase = true) ||
                buildFlavor.contains("aosp", ignoreCase = true) ||
                fingerprint.contains("aosp", ignoreCase = true) -> {
                versioned("AOSP / Custom", "AOSP-like", Build.DISPLAY.orUnknown(Build.VERSION.RELEASE), str(R.string.value_rom_aosp))
            }
            brandLooksPixel() -> versioned("Pixel UI", "Google Pixel", Build.VERSION.RELEASE.orUnknown(), "OEM")
            else -> versioned("Android", detectBrandFamily(), Build.VERSION.RELEASE.orUnknown(), str(R.string.value_rom_stock))
        }
    }

    private fun brandLooksPixel(): Boolean {
        val manufacturer = Build.MANUFACTURER.orEmpty().lowercase(Locale.ROOT)
        val brand = Build.BRAND.orEmpty().lowercase(Locale.ROOT)
        return manufacturer == "google" || brand == "google"
    }

    private fun detectBrandFamily(): String {
        val manufacturer = Build.MANUFACTURER.orUnknown("Android").trim()
        val brand = Build.BRAND.orUnknown("").trim()
        return if (brand.isNotEmpty() && !brand.equals(manufacturer, ignoreCase = true)) {
            "$manufacturer / $brand"
        } else {
            manufacturer
        }
    }

    private fun readKernelVersion(): String {
        val procVersion = readFirstLine("/proc/version")
        if (!procVersion.isNullOrBlank()) return procVersion
        return System.getProperty("os.version").orUnknown()
    }

    private fun hasSuTraces(): Boolean {
        val paths = arrayOf(
            "/system/app/Superuser.apk",
            "/sbin/su",
            "/system/bin/su",
            "/system/xbin/su",
            "/data/local/xbin/su",
            "/data/local/bin/su",
            "/system/sd/xbin/su",
            "/system/bin/failsafe/su",
            "/data/local/su",
            "/su/bin/su",
            "/sbin/magisk",
            "/data/adb/magisk",
            "/data/adb/ksu",
            "/data/adb/apatch"
        )
        return paths.any { File(it).exists() }
    }

    fun detectRootManagerName(rootState: Boolean?): String {
        if (rootState == null) return str(R.string.value_root_checking)
        val su = (if (rootState) RootManager.resolveSu() else null)
            ?: return if (hasSuTraces()) str(R.string.value_root_su_found) else str(R.string.common_none)
        val version = RootManager.execRoot("${RootManager.shellQuote(su)} -v", timeoutSec = 4).out
        return when {
            version.contains("magisk", ignoreCase = true) -> "Magisk"
            version.contains("kernelsu", ignoreCase = true) || version.contains("ksu", ignoreCase = true) -> "KernelSU"
            version.contains("apatch", ignoreCase = true) -> "APatch"
            version.isNotBlank() -> str(R.string.value_rooted_format, version.lineSequence().first())
            else -> str(R.string.value_rooted)
        }
    }
}
