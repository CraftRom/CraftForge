package com.craftforge.app.data

/** Оболонка виробника або кастомна прошивка, визначена за системними властивостями. */
data class RomMatch(val name: String, val family: String, val version: String, val isCustom: Boolean = false)

data class ThermalZone(val path: String, val type: String, val rawTemp: String?)

/** Чиста (без Android) логіка визначення характеристик пристрою. */
object DeviceFacts {

    private class RomRule(val name: String, val family: String, val isCustom: Boolean, vararg val props: String)

    /**
     * Порядок важливий: realme UI та OxygenOS лишають і властивості ColorOS, а похідні від
     * LineageOS прошивки — і `ro.lineage.version`. Конкретніші правила мають стояти раніше.
     */
    private val ROM_RULES = listOf(
        RomRule("HyperOS", "Xiaomi HyperOS", false, "ro.mi.os.version.name", "ro.mi.os.version.code"),
        RomRule("MIUI", "Xiaomi MIUI", false, "ro.miui.ui.version.name", "ro.miui.version.name"),
        RomRule("One UI", "Samsung One UI", false, "ro.build.version.oneui"),
        RomRule("MagicOS", "Honor MagicOS", false, "ro.build.version.magic", "ro.magic.version", "ro.build.magic_api_level"),
        RomRule("EMUI", "Huawei EMUI", false, "ro.build.version.emui"),
        RomRule("realme UI", "realme UI", false, "ro.build.version.realmeui", "ro.realme.ui.version"),
        RomRule("OxygenOS", "OnePlus OxygenOS", false, "ro.oxygen.version", "ro.build.version.oxygen"),
        RomRule("ColorOS", "OPPO ColorOS", false, "ro.build.version.oplusrom", "ro.build.version.opporom"),
        RomRule("OriginOS", "vivo OriginOS", false, "ro.origin.os.version"),
        RomRule("Funtouch OS", "vivo Funtouch OS", false, "ro.vivo.os.version", "ro.vivo.os.build.display.id"),
        RomRule("PixelExperience", "PixelExperience", true, "org.pixelexperience.version.display"),
        RomRule("Evolution X", "Evolution X", true, "ro.evolution.version"),
        RomRule("crDroid", "crDroid", true, "ro.crdroid.version"),
        RomRule("PixelOS", "PixelOS", true, "ro.pixelos.version"),
        RomRule("Project Elixir", "Project Elixir", true, "ro.project.elixir.version"),
        RomRule("DerpFest", "DerpFest", true, "ro.derp.version"),
        RomRule("Paranoid Android", "Paranoid Android", true, "ro.aospa.version"),
        RomRule("ArrowOS", "ArrowOS", true, "ro.arrow.version"),
        RomRule("Havoc-OS", "Havoc-OS", true, "ro.havoc.version"),
        RomRule("SuperiorOS", "SuperiorOS", true, "ro.superior.version"),
        RomRule("Xtended", "Xtended", true, "ro.xtended.version"),
        RomRule("SparkOS", "SparkOS", true, "ro.spark.version"),
        RomRule("RisingOS", "RisingOS", true, "ro.rising.version"),
        RomRule("LineageOS", "LineageOS", true, "ro.lineage.version")
    )

    fun detectRom(prop: (String) -> String): RomMatch? {
        for (rule in ROM_RULES) {
            val raw = rule.props.firstNotNullOfOrNull { key -> prop(key).trim().takeIf { it.isNotEmpty() } } ?: continue
            if (rule.name == "Funtouch OS" && prop("ro.vivo.os.name").contains("origin", ignoreCase = true)) {
                return RomMatch("OriginOS", "vivo OriginOS", raw)
            }
            val version = when (rule.name) {
                "HyperOS" -> raw.removePrefix("OS")
                "One UI" -> oneUiVersion(raw)
                "EMUI" -> raw.removePrefix("EmotionUI_")
                else -> raw
            }
            return RomMatch(rule.name, rule.family, version, rule.isCustom)
        }
        return null
    }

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

    private val SOC_ZONE = Regex("^(soc|ap|big|mid|little|tsens|exynos)|mtktsap|soc[-_]", RegexOption.IGNORE_CASE)
}
