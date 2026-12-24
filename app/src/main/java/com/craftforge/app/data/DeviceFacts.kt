package com.craftforge.app.data

/** Оболонка виробника або кастомна прошивка, визначена за системними властивостями. */
data class RomMatch(val name: String, val family: String, val version: String, val isCustom: Boolean = false)

data class ThermalZone(val path: String, val type: String, val rawTemp: String?)

/** Чиста (без Android) логіка визначення характеристик пристрою. */
object DeviceFacts {

    private class RomRule(val name: String, val family: String, vararg val props: String)

    /**
     * Кастомні прошивки йдуть першими: їхні збірки часто підробляють властивості виробника, а
     * заводська система чужих міток не має. Похідні від LineageOS лишають і `ro.lineage.version`.
     */
    private val CUSTOM_RULES = listOf(
        RomRule("PixelExperience", "PixelExperience", "org.pixelexperience.version.display"),
        RomRule("Evolution X", "Evolution X", "ro.evolution.version"),
        RomRule("crDroid", "crDroid", "ro.crdroid.version"),
        RomRule("PixelOS", "PixelOS", "ro.pixelos.version"),
        RomRule("Project Elixir", "Project Elixir", "ro.project.elixir.version"),
        RomRule("DerpFest", "DerpFest", "ro.derp.version"),
        RomRule("Paranoid Android", "Paranoid Android", "ro.aospa.version"),
        RomRule("ArrowOS", "ArrowOS", "ro.arrow.version"),
        RomRule("Havoc-OS", "Havoc-OS", "ro.havoc.version"),
        RomRule("SuperiorOS", "SuperiorOS", "ro.superior.version"),
        RomRule("Xtended", "Xtended", "ro.xtended.version"),
        RomRule("SparkOS", "SparkOS", "ro.spark.version"),
        RomRule("RisingOS", "RisingOS", "ro.rising.version"),
        RomRule("LineageOS", "LineageOS", "ro.lineage.version")
    )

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
            keys.firstNotNullOfOrNull { key -> prop(key).trim().takeIf { it.isNotEmpty() } }

        for (rule in CUSTOM_RULES) {
            first(rule.props)?.let { return RomMatch(rule.name, rule.family, it, isCustom = true) }
        }
        return xiaomiRom(::first) ?: oplusRom(::first) ?: vivoRom(::first) ?: huaweiRom(::first)
            ?: SIMPLE_OEM_RULES.firstNotNullOfOrNull { rule ->
                first(rule.props)?.let { raw ->
                    RomMatch(rule.name, rule.family, if (rule.name == "One UI") oneUiVersion(raw) else versionNumber(raw))
                }
            }
    }

    /**
     * HyperOS лишає `ro.miui.ui.version.name` = V816 для сумісності: це не версія. Повний номер є в
     * `ro.mi.os.version.incremental` (OS3.0.305.0.WOPCNXM), короткий — у `ro.mi.os.version.name` (OS3.0).
     */
    private fun xiaomiRom(first: (Array<out String>) -> String?): RomMatch? {
        val ui = first(arrayOf("ro.miui.ui.version.name", "ro.miui.version.name"))
        val hyper = first(arrayOf("ro.mi.os.version.incremental", "ro.mi.os.version.name", "ro.mi.os.version.code"))
        val build = first(arrayOf("ro.build.version.incremental")).orEmpty()
        if (hyper != null || ui == "V816") {
            return RomMatch("HyperOS", "Xiaomi HyperOS", versionNumber(hyper ?: build.takeIf { it.startsWith("OS") }.orEmpty()))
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
        first(arrayOf("ro.build.version.realmeui", "ro.realme.ui.version"))
            ?.let { return RomMatch("realme UI", "realme UI", versionNumber(it)) }
        first(arrayOf("ro.oxygen.version", "ro.build.version.oxygen"))
            ?.let { return RomMatch("OxygenOS", "OnePlus OxygenOS", versionNumber(it)) }
        val raw = first(arrayOf("ro.build.version.oplusrom", "ro.build.version.opporom")) ?: return null
        val brand = first(arrayOf("ro.product.brand")).orEmpty()
        val region = first(arrayOf("ro.vendor.oplus.regionmark", "ro.oplus.regionmark"))
        return if (brand.equals("oneplus", ignoreCase = true) && region != null && !region.equals("CN", ignoreCase = true)) {
            RomMatch("OxygenOS", "OnePlus OxygenOS", versionNumber(raw))
        } else {
            RomMatch("ColorOS", "OPPO ColorOS", versionNumber(raw))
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
            "qcom" in names -> "Qualcomm"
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
     * Тому обираємо датчик за типом: спершу CPU, далі загальні датчики кристала.
     */
    fun cpuThermalZone(zones: List<ThermalZone>): ThermalZone? {
        val readable = zones.filter { celsius(it.rawTemp) != null }
        return readable.firstOrNull { "cpu" in it.type.lowercase() }
            ?: readable.firstOrNull { SOC_ZONE.containsMatchIn(it.type) }
    }

    /** Драйвери віддають градуси, десяті або тисячні; вимкнені датчики — нуль чи -273. */
    fun celsius(raw: String?): Float? {
        val value = raw?.trim()?.toFloatOrNull() ?: return null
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
     */
    fun currentMa(raw: Long, isFull: Boolean): Int {
        val value = kotlin.math.abs(raw)
        return if (value >= 10_000L || isFull) (value / 1000L).toInt() else value.toInt()
    }

    /** Ядра GKI мають у версії позначку гілки Android: `6.12.69-android16-6-…`. */
    fun isAndroidCommonKernel(version: String): Boolean =
        Regex("\\bandroid(1[2-9]|[2-9]\\d)-").containsMatchIn(version.lowercase())

    /** `Adreno (TM) 740` -> Qualcomm; назва драйвера точніша за властивості плати. */
    fun gpuVendor(names: String): String? = names.lowercase().let {
        when {
            "adreno" in it || "qcom" in it || "qualcomm" in it -> "Qualcomm"
            "xclipse" in it -> "Samsung / AMD"
            "mali" in it || "immortalis" in it -> "ARM"
            "powervr" in it || "img " in it || "imagination" in it -> "Imagination"
            "maleoon" in it -> "HiSilicon"
            "tegra" in it || "nvidia" in it -> "NVIDIA"
            Regex("\\bmt\\d{4}|kirin|exynos").containsMatchIn(it) -> "ARM"
            else -> null
        }
    }

    private val SOC_ZONE = Regex("^(soc|ap|big|mid|little|tsens|exynos)|mtktsap|soc[-_]", RegexOption.IGNORE_CASE)
}
