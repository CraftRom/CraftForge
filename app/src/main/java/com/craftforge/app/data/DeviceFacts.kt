package com.craftforge.app.data

import android.telephony.TelephonyDisplayInfo
import android.telephony.TelephonyManager

/** Оболонка виробника або кастомна прошивка, визначена за системними властивостями. */
data class RomMatch(val name: String, val family: String, val version: String, val isCustom: Boolean = false)

data class ThermalZone(val path: String, val type: String, val rawTemp: String?)

/** Чиста (без звернень до системи) логіка визначення характеристик пристрою. */
object DeviceFacts {

    /** CDMA: з Android 16 ці сталі застаріли, але старіший телефон у такій мережі ще може їх повернути. */
    private const val CDMA = 4
    private const val EVDO_0 = 5
    private const val EVDO_A = 6
    private const val CDMA_1XRTT = 7
    private const val EVDO_B = 12
    private const val EHRPD = 14

    private class RomRule(val name: String, val family: String, vararg val props: String)

    /**
     * Кастомні прошивки йдуть першими: їхні збірки часто підробляють властивості виробника, а
     * заводська система чужих міток не має. Похідні від LineageOS лишають і `ro.lineage.version`.
     */
    private val CUSTOM_RULES = listOf(
        RomRule("PixelExperience", "PixelExperience", "org.pixelexperience.version.display"),
        RomRule("Evolution X", "Evolution X", "ro.evolution.version"),
        RomRule("crDroid", "crDroid", "ro.crdroid.version"),
        RomRule("PixelOS", "PixelOS", "ro.pixelos.version", PIXEL_OS_BUILD),
        RomRule("Project Elixir", "Project Elixir", "ro.project.elixir.version"),
        RomRule("DerpFest", "DerpFest", "ro.derpfest.build.version", "ro.derp.version"),
        RomRule("Paranoid Android", "Paranoid Android", "ro.aospa.version"),
        RomRule("ArrowOS", "ArrowOS", "ro.arrow.version"),
        RomRule("Havoc-OS", "Havoc-OS", "ro.havoc.version"),
        RomRule("SuperiorOS", "SuperiorOS", "ro.superior.version"),
        RomRule("Xtended", "Xtended", "ro.xtended.version"),
        RomRule("SparkOS", "SparkOS", "ro.spark.version"),
        RomRule("RisingOS", "RisingOS", "ro.rising.version"),
        RomRule("AxionOS", "AxionOS", "ro.axion.build.version", "ro.axion.version"),
        RomRule("Infinity X", "Project Infinity X", "ro.infinity.version"),
        RomRule("VoltageOS", "VoltageOS", "ro.voltage.version"),
        RomRule("YAAP", "YAAP", "ro.yaap.build.version", "ro.yaap.version"),
        RomRule("Matrixx", "Project Matrixx", "ro.matrixx.build.version", "ro.matrixx.version"),
        RomRule("Lunaris", "Lunaris AOSP", "ro.lunaris.build.version", "ro.lunaris.version"),
        RomRule("AlphaDroid", "AlphaDroid", "ro.alpha.build.version", "ro.alpha.version"),
        RomRule("Clover", "The Clover Project", "ro.clover.build.version", "ro.clover.version"),
        RomRule("BlissRoms", "BlissRoms", "ro.bliss.version"),
        RomRule("LineageOS", "LineageOS", "ro.lineage.version")
    )

    /** Загальна назва, яку може взяти й інша прошивка, тож дивимося на значення: `PixelOS_husky-17.2-20261010`. */
    private const val PIXEL_OS_BUILD = "ro.custom.version"
    private val PIXEL_OS_VERSION = Regex("^PixelOS_.*?-(\\d+(?:\\.\\d+)*)-")

    /** Мітки, де версія стоїть посеред назви збірки: `VoltageOS-6.4-OFFICIAL`, `Matrixx-v11.9.0-Official-…`. */
    private val VERSION_IN_NAME = Regex("^(?:VoltageOS|Matrixx[^-]*)-v?(\\d+(?:\\.\\d+)*)-")

    val CUSTOM_ROM_PROPS: List<String> = CUSTOM_RULES.flatMap { it.props.toList() }

    private const val MAX_OFFICIAL_UPGRADES = 7
    private val XIAOMI_ROMS = setOf("MIUI", "HyperOS")

    fun isPixel(brand: String?, maker: String?, model: String?): Boolean =
        (brand.equals("google", true) || maker.equals("google", true)) &&
            model?.trim()?.matches(Regex("(?i)(google )?pixel( .*)?")) == true

    /** Суббренди однієї групи можуть мати різні відбитки system та vendor. */
    fun differentVendors(system: String, vendor: String): Boolean {
        fun group(raw: String) = when (val brand = raw.trim().lowercase()) {
            "xiaomi", "redmi", "poco" -> "xiaomi"
            "oppo", "oplus", "realme", "oneplus" -> "oplus"
            "vivo", "iqoo" -> "vivo"
            else -> brand
        }
        return system.isNotBlank() && vendor.isNotBlank() && group(system) != group(vendor)
    }

    /** Оболонки, для яких досить однієї властивості з версією. */
    private val SIMPLE_OEM_RULES = listOf(
        RomRule("One UI", "Samsung One UI", "ro.build.version.oneui"),
        RomRule("Nothing OS", "Nothing OS", "ro.nothing.version.id", "ro.build.nothing.version"),
        RomRule("Flyme", "Meizu Flyme", "ro.flyme.version.id"),
        RomRule("ZUI", "Lenovo ZUI", "ro.com.zui.version"),
        RomRule("XOS / HiOS", "Transsion XOS / HiOS", "ro.tranos.version")
    )

    fun detectRom(prop: (String) -> String): RomMatch? {
        fun first(keys: Array<out String>): String? =
            keys.firstNotNullOfOrNull { key ->
                val value = HardwareFacts.valid(prop(key))
                if (key == PIXEL_OS_BUILD) value?.let(PIXEL_OS_VERSION::find)?.groupValues?.get(1)
                else value?.let(VERSION_IN_NAME::find)?.groupValues?.get(1) ?: value
            }

        for (rule in CUSTOM_RULES) {
            // 24.0-20261010-UNOFFICIAL-...: далі йдуть дата й назва збірки.
            first(rule.props)?.let { return RomMatch(rule.name, rule.family, if (rule.name == "LineageOS") it.substringBefore('-') else it, isCustom = true) }
        }
        return xiaomiRom(::first) ?: oplusRom(::first) ?: vivoRom(::first) ?: huaweiRom(::first)
            ?: SIMPLE_OEM_RULES.firstNotNullOfOrNull { rule ->
                first(rule.props)?.let { raw ->
                    RomMatch(rule.name, rule.family, if (rule.name == "One UI") oneUiVersion(raw) else versionNumber(raw))
                }
            }
    }

    /**
     * Прошивка, що нічим себе не називає, на розблокованому телефоні: стільки оновлень Android жоден
     * виробник не випускає, отже її встановив користувач.
     */
    fun isUnofficialAndroid(bootState: String, firstApi: Int?, api: Int): Boolean =
        bootState == "orange" && firstApi != null && firstApi > 0 && api - firstApi > MAX_OFFICIAL_UPGRADES

    /**
     * Чи це MIUI або HyperOS. Властивості вирішують першими; системні пакети Xiaomi перевіряємо лише тоді,
     * коли жодної оболонки не впізнано, бо на телефоні Xiaomi може стояти й чистий Android.
     */
    fun isXiaomiRom(rom: RomMatch?, hasXiaomiPackages: () -> Boolean): Boolean =
        if (rom == null) hasXiaomiPackages() else !rom.isCustom && rom.name in XIAOMI_ROMS

    /**
     * HyperOS лишає `ro.miui.ui.version.name` = V816 для сумісності: це не версія. Повний номер є в
     * `ro.mi.os.version.incremental` (OS3.0.305.0.WOPCNXM), короткий — у `ro.mi.os.version.name` (OS3.0).
     */
    private fun xiaomiRom(first: (Array<out String>) -> String?): RomMatch? {
        val ui = first(arrayOf("ro.miui.ui.version.name", "ro.miui.version.name"))
        val incremental = first(arrayOf("ro.mi.os.version.incremental"))
        val hyper = first(arrayOf("ro.mi.os.version.name"))
        val hyperCode = first(arrayOf("ro.mi.os.version.code"))
        val build = first(arrayOf("ro.build.version.incremental")).orEmpty()
        if (incremental != null || hyper != null || hyperCode != null || ui == "V816") {
            val version = incremental ?: build.takeIf { it.startsWith("OS") } ?: hyper ?: hyperCode.orEmpty()
            return RomMatch("HyperOS", "Xiaomi HyperOS", versionNumber(version))
        }
        if (ui == null) return null
        // Повний номер MIUI (V14.0.6.0.TKACNXM) міститься в номері збірки.
        val version = if (Regex("^V\\d+\\.\\d+").containsMatchIn(build)) versionNumber(build) else miuiVersion(ui)
        return RomMatch("MIUI", "Xiaomi MIUI", version)
    }

    /** V125 — це MIUI 12.5, V140 — 14, а V12 — 12. */
    private fun miuiVersion(raw: String): String {
        val digits = raw.removePrefix("V")
        return when {
            digits.length == 3 && digits.all { it.isDigit() } ->
                digits.take(2) + if (digits[2] == '0') "" else ".${digits[2]}"
            else -> versionNumber(raw)
        }
    }

    /**
     * OxygenOS 13+ — це ColorOS з іншою назвою і без `ro.oxygen.version`. Розрізняємо за брендом і
     * регіоном: у Китаї OnePlus продають саме з ColorOS.
     */
    private fun oplusRom(first: (Array<out String>) -> String?): RomMatch? {
        first(arrayOf("ro.build.version.realmeui", "ro.realme.ui.version", "ro.build.version.realmeui_version"))
            ?.let { return RomMatch("realme UI", "realme UI", versionNumber(it)) }
        first(arrayOf("ro.oxygen.version", "ro.build.version.oxygen"))
            ?.let { return RomMatch("OxygenOS", "OnePlus OxygenOS", versionNumber(it)) }
        val raw = first(arrayOf("ro.build.version.oplusrom", "ro.build.version.opporom")) ?: return null
        val brand = first(arrayOf("ro.product.brand", "ro.product.vendor.brand", "ro.product.manufacturer"))
            ?.lowercase()?.replace(" ", "")
        val region = first(arrayOf("ro.vendor.oplus.regionmark", "ro.oplus.regionmark", "ro.oppo.regionmark"))?.uppercase()
        return when {
            // Спільний номер OPlus не є номером realme UI.
            brand == "realme" -> RomMatch("realme UI", "realme UI", "")
            brand == "oneplus" && region == null -> RomMatch("OxygenOS / ColorOS", "OnePlus", versionNumber(raw))
            brand == "oneplus" && region !in setOf("CN", "CHINA", "CNEX") ->
                RomMatch("OxygenOS", "OnePlus OxygenOS", versionNumber(raw))
            else -> RomMatch("ColorOS", "OPPO ColorOS", versionNumber(raw))
        }
    }

    /** `ro.vivo.os.name` дорівнює Funtouch і на OriginOS, тож назву беремо з `ro.vivo.os.build.display.id`. */
    private fun vivoRom(first: (Array<out String>) -> String?): RomMatch? {
        val display = first(arrayOf("ro.vivo.os.build.display.id"))
        val version = first(arrayOf("ro.vivo.os.version"))
        val raw = display ?: version ?: return null
        val number = versionNumber(raw).takeIf { it.first().isDigit() } ?: version ?: raw
        return if (raw.contains("origin", ignoreCase = true)) {
            RomMatch("OriginOS", "vivo OriginOS", number)
        } else {
            RomMatch("Funtouch OS", "vivo Funtouch OS", number)
        }
    }

    /** MagicOS і HarmonyOS лишають `ro.build.version.emui`, тож EMUI перевіряємо останньою. */
    private fun huaweiRom(first: (Array<out String>) -> String?): RomMatch? {
        first(arrayOf("ro.build.version.magic", "msc.config.magic.version", "ro.magic.version"))?.let { raw ->
            val name = if (raw.contains("MagicUI", ignoreCase = true)) "Magic UI" else "MagicOS"
            return RomMatch(name, "Honor $name", versionNumber(raw))
        }
        first(arrayOf("ro.build.magic_api_level"))?.let { return RomMatch("MagicOS", "Honor MagicOS", "API $it") }
        first(arrayOf("hw_sc.build.platform.version"))
            ?.let { return RomMatch("HarmonyOS", "Huawei HarmonyOS", versionNumber(it)) }
        return first(arrayOf("ro.build.version.emui"))
            ?.let { RomMatch("EMUI", "Huawei EMUI", versionNumber(it)) }
    }

    /** Перший номер версії в рядку: `OS3.0.305.0.WOPCNXM` -> `3.0.305.0`, `MagicOS_9.0.0` -> `9.0.0`. */
    private fun versionNumber(raw: String): String =
        Regex("\\d+(?:\\.\\d+)*").find(raw)?.value ?: raw

    /** `ro.build.version.oneui` кодує версію числом: 60101 — це 6.1.1, а 70000 — 7.0. */
    fun oneUiVersion(raw: String): String {
        val code = raw.trim().toIntOrNull()?.takeIf { it >= 10_000 } ?: return raw.trim()
        val patch = code % 100
        return "${code / 10_000}.${code / 100 % 100}" + if (patch > 0) ".$patch" else ""
    }

    /** Виробник SoC від самої системи надійніший за пошук коротких уривків у назві плати. */
    fun socFamily(manufacturer: String, hardware: String, board: String): String {
        val maker = manufacturer.lowercase()
        val names = "$hardware $board".lowercase()
        return when {
            "qualcomm" in maker || "qti" in maker -> "Qualcomm"
            "mediatek" in maker -> "MediaTek"
            "samsung" in maker -> "Samsung Exynos"
            "google" in maker -> "Google Tensor"
            "hisilicon" in maker -> "HiSilicon Kirin"
            "unisoc" in maker || "spreadtrum" in maker -> "UNISOC"
            "qcom" in names || Regex("\\b(sm|sdm|msm|apq)\\d{3,4}").containsMatchIn(names) -> "Qualcomm"
            Regex("\\bmt\\d{4}").containsMatchIn(names) || "mediatek" in names -> "MediaTek"
            "exynos" in names || "s5e" in names -> "Samsung Exynos"
            Regex("\\bgs\\d{3}").containsMatchIn(names) -> "Google Tensor"
            "kirin" in names -> "HiSilicon Kirin"
            Regex("\\b(ums|sp|sc)\\d{4}").containsMatchIn(names) -> "UNISOC"
            else -> "Generic"
        }
    }

    /**
     * Номер зони нічого не означає: thermal_zone0 часто є батареєю чи контролером живлення.
     * Тому обираємо датчики за типом: спершу CPU, далі кластери, потім загальний датчик кристала.
     */
    fun cpuThermalZones(zones: List<ThermalZone>): List<ThermalZone> {
        val readable = zones.filter { celsius(it.rawTemp) != null }
        return readable.filter { "cpu" in it.type.lowercase() }
            .ifEmpty { readable.filter { CLUSTER_ZONE.containsMatchIn(it.type) } }
            .ifEmpty { readable.filter { SOC_ZONE.containsMatchIn(it.type) }.take(1) }
    }

    /** Драйвери віддають градуси, десяті або тисячні; вимкнені датчики — нуль чи -273. */
    fun celsius(raw: String?): Float? {
        val value = raw?.trim()?.toFloatOrNull() ?: return null
        if (value == -273f) return null
        val degrees = when {
            kotlin.math.abs(value) > 1_000f -> value / 1_000f
            kotlin.math.abs(value) > 150f -> value / 10f
            else -> value
        }
        return degrees.takeIf { it != 0f && it in -30f..150f }
    }

    /**
     * Android вимагає мікроампери, але частина драйверів віддає міліампери. Струм понад 10 А телефон не
     * тягне, тож більше число — точно мікроампери. Мале може бути й мікроамперами на межі повного
     * заряду, тому для повної батареї міліампери не припускаємо.
     *
     * @param isMicro одиниці вже відомі або батарея повна.
     */
    fun currentMa(raw: Long, isMicro: Boolean): Int {
        val value = kotlin.math.abs(raw)
        return if (value >= 10_000L || isMicro) (value / 1000L).toInt() else value.toInt()
    }

    /** Із запасом на найпотужніші зарядки: 30 А не буває, а завелике число — це ознака, що драйвер струму не знає. */
    fun isSurelyMicroAmps(raw: Long): Boolean = kotlin.math.abs(raw) in 30_000L..30_000_000L

    /** Від цього числа ємність записано в мкА·год: батарей на 100 А·год у телефонах немає. */
    private const val MICRO_AMP_HOURS = 100_000L

    /** Драйвери віддають ємність у мкА·год, рідше — у мА·год. */
    fun capacityMah(raw: String?): Int? {
        val value = raw?.trim()?.toLongOrNull() ?: return null
        val mah = if (value >= MICRO_AMP_HOURS) value / 1_000L else value
        return mah.toInt().takeIf { it in 500..50_000 }
    }

    /** Лічильник показує залишок заряду (мкА·год), тож повна ємність — це залишок, поділений на рівень. */
    fun estimatedCapacityMah(chargeCounter: Int, percent: Int?): Int? {
        if (percent == null || percent !in 20..100 || chargeCounter <= 0) return null
        return capacityMah((chargeCounter.toLong() * 100 / percent).toString())
    }

    /** Залишок заряду. Одиниці лічильника видно з повної ємності, яка з нього виходить; неможливу не показуємо. */
    fun remainingMah(chargeCounter: Int, percent: Int?): Int? {
        if (chargeCounter <= 0) return null
        // Без рівня певні лише щодо чисел, завеликих для мА·год.
        if (percent == null || percent !in 1..100) return (chargeCounter / 1000).takeIf { chargeCounter >= MICRO_AMP_HOURS }
        val full = chargeCounter.toLong() * 100 / percent
        if (capacityMah(full.toString()) == null) return null
        return if (full >= MICRO_AMP_HOURS) chargeCounter / 1000 else chargeCounter
    }

    /** Найближчий більший стандартний обсяг: система бачить 7,4 ГБ із 8. */
    fun installedRamGb(visibleBytes: Long): Int? {
        val visible = visibleBytes / 1_073_741_824.0
        return RAM_SIZES_GB.firstOrNull { it >= visible }.takeIf { visible > 0 }
    }

    /** Назва контролера, з якого завантажився пристрій: `1d84000.ufshc`, `soc/11230000.mmc`. */
    fun storageType(bootDevices: String): String? = bootDevices.lowercase().let {
        when {
            "ufs" in it -> "UFS"
            "mmc" in it || "msdc" in it || "sdhc" in it || "sdhci" in it -> "eMMC"
            "nvme" in it -> "NVMe"
            else -> null
        }
    }

    /** `android.sensor.magnetic_field_uncalibrated` -> `Magnetic field uncalibrated`. */
    fun sensorType(stringType: String): String =
        stringType.substringAfterLast('.').replace('_', ' ').replaceFirstChar { it.uppercase() }

    fun equivalentFocalMm(focalMm: Float, sensorWidthMm: Float, sensorHeightMm: Float): Int? {
        val diagonal = kotlin.math.hypot(sensorWidthMm, sensorHeightMm)
        if (diagonal <= 0f || focalMm <= 0f) return null
        return Math.round(focalMm * FULL_FRAME_DIAGONAL_MM / diagonal)
    }

    /** @param displayType що показує сама система: у 5G NSA основний тип мережі лишається LTE. */
    fun mobileNetwork(type: Int, displayType: Int?): String? = when (displayType) {
        TelephonyDisplayInfo.OVERRIDE_NETWORK_TYPE_NR_NSA -> "5G (NSA)"
        TelephonyDisplayInfo.OVERRIDE_NETWORK_TYPE_NR_ADVANCED -> "5G+"
        TelephonyDisplayInfo.OVERRIDE_NETWORK_TYPE_LTE_CA -> "4G (LTE CA)"
        TelephonyDisplayInfo.OVERRIDE_NETWORK_TYPE_LTE_ADVANCED_PRO -> "4G (LTE-A Pro)"
        else -> when (type) {
            TelephonyManager.NETWORK_TYPE_NR -> "5G (SA)"
            TelephonyManager.NETWORK_TYPE_LTE -> "4G (LTE)"
            TelephonyManager.NETWORK_TYPE_HSPAP,
            TelephonyManager.NETWORK_TYPE_HSPA,
            TelephonyManager.NETWORK_TYPE_HSDPA,
            TelephonyManager.NETWORK_TYPE_HSUPA,
            TelephonyManager.NETWORK_TYPE_UMTS,
            EVDO_0,
            EVDO_A,
            EVDO_B,
            EHRPD,
            TelephonyManager.NETWORK_TYPE_TD_SCDMA -> "3G"
            TelephonyManager.NETWORK_TYPE_EDGE,
            TelephonyManager.NETWORK_TYPE_GPRS,
            CDMA,
            CDMA_1XRTT,
            TelephonyManager.NETWORK_TYPE_GSM -> "2G"
            else -> null
        }
    }

    /** Моделі ядер із `/proc/cpuinfo` у порядку номерів: `4× Cortex-A55 + 4× Cortex-A78`. */
    fun cpuCores(cpuInfo: String): String? {
        fun values(key: String) = Regex("^$key\\s*:\\s*(0x[0-9a-fA-F]+)", RegexOption.MULTILINE)
            .findAll(cpuInfo).map { it.groupValues[1].removePrefix("0x").toInt(16) }.toList()

        val parts = values("CPU part")
        val makers = values("CPU implementer")
        if (parts.isEmpty() || parts.size != makers.size) return null
        return makers.zip(parts)
            .groupingBy { (maker, part) -> CORE_NAMES[maker]?.get(part) ?: "0x%02x:0x%03x".format(maker, part) }
            .eachCount()
            .entries.joinToString(" + ") { (name, count) -> "$count× $name" }
    }

    /** Ядра GKI мають у версії позначку гілки Android: `6.12.69-android16-6-…`. */
    fun isAndroidCommonKernel(version: String): Boolean =
        Regex("\\bandroid(1[2-9]|[2-9]\\d)-").containsMatchIn(version.lowercase())

    /** Лише окремі слова: "eas" є і в "release", а "-perf+" мають заводські ядра Qualcomm. */
    fun hasCustomKernelMarks(version: String): Boolean =
        Regex("(?<![a-z])(silvercore|eas)(?![a-z])").containsMatchIn(version.lowercase())

    /** `Adreno (TM) 740` -> Qualcomm; назва драйвера точніша за властивості плати. */
    fun gpuVendor(names: String): String? = names.lowercase().let {
        when {
            "adreno" in it || "qcom" in it || "qualcomm" in it -> "Qualcomm"
            "xclipse" in it -> "Samsung / AMD"
            "mali" in it || "immortalis" in it -> "ARM"
            "powervr" in it || "img " in it || "imagination" in it -> "Imagination"
            "maleoon" in it -> "HiSilicon"
            "swiftshader" in it -> "Google SwiftShader"
            "radeon" in it -> "AMD"
            "intel" in it -> "Intel"
            "tegra" in it || "nvidia" in it -> "NVIDIA"
            else -> null
        }
    }

    private const val FULL_FRAME_DIAGONAL_MM = 43.27f
    private val RAM_SIZES_GB = listOf(1, 2, 3, 4, 6, 8, 10, 12, 16, 18, 20, 24, 32)

    /** Коди ядер за util-linux (lscpu-arm.c). */
    private val CORE_NAMES: Map<Int, Map<Int, String>> = mapOf(
        0x41 to mapOf(
            0xd03 to "Cortex-A53", 0xd04 to "Cortex-A35", 0xd05 to "Cortex-A55", 0xd07 to "Cortex-A57",
            0xd08 to "Cortex-A72", 0xd09 to "Cortex-A73", 0xd0a to "Cortex-A75", 0xd0b to "Cortex-A76",
            0xd0d to "Cortex-A77", 0xd41 to "Cortex-A78", 0xd44 to "Cortex-X1", 0xd46 to "Cortex-A510",
            0xd47 to "Cortex-A710", 0xd48 to "Cortex-X2", 0xd4b to "Cortex-A78C", 0xd4c to "Cortex-X1C",
            0xd4d to "Cortex-A715", 0xd4e to "Cortex-X3", 0xd80 to "Cortex-A520", 0xd81 to "Cortex-A720",
            0xd82 to "Cortex-X4", 0xd85 to "Cortex-X925", 0xd87 to "Cortex-A725", 0xd8a to "C1-Nano",
            0xd8b to "C1-Pro", 0xd8c to "C1-Ultra", 0xd90 to "C1-Premium"
        ),
        0x51 to mapOf(
            0x001 to "Oryon", 0x002 to "Oryon 2", 0x201 to "Kryo", 0x205 to "Kryo", 0x211 to "Kryo",
            0x800 to "Kryo 2xx Gold", 0x801 to "Kryo 2xx Silver", 0x802 to "Kryo 3xx Gold",
            0x803 to "Kryo 3xx Silver", 0x804 to "Kryo 4xx Gold", 0x805 to "Kryo 4xx Silver"
        ),
        0x53 to mapOf(0x001 to "Exynos M1", 0x002 to "Exynos M3", 0x003 to "Exynos M4", 0x004 to "Exynos M5")
    )

    private val CLUSTER_ZONE = Regex("^(big|mid|little|prime|cluster)([-_0-9]|$)", RegexOption.IGNORE_CASE)
    private val SOC_ZONE = Regex("^(soc|ap|tsens|exynos)|mtktsap|soc[-_]", RegexOption.IGNORE_CASE)
}
