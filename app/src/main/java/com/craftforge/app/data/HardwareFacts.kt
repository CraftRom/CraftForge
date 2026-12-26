package com.craftforge.app.data

/** Лише точні коди. Спільну назву плати не перетворюємо на конкретну модель чипа. */
internal object HardwareFacts {
    private val models = mapOf(
        "SDM439" to "Snapdragon 439", "SDM660" to "Snapdragon 660", "SDM845" to "Snapdragon 845",
        "SM6225" to "Snapdragon 680", "SM7150-AC" to "Snapdragon 732G",
        "SM8250-AC" to "Snapdragon 870", "SM8350" to "Snapdragon 888",
        "SM8450" to "Snapdragon 8 Gen 1", "SM8475" to "Snapdragon 8+ Gen 1",
        "SM8550" to "Snapdragon 8 Gen 2", "SM8650" to "Snapdragon 8 Gen 3",
        "SM8750" to "Snapdragon 8 Elite", "SM8850" to "Snapdragon 8 Elite Gen 5",
        "MT6983" to "Dimensity 9000", "MT6985" to "Dimensity 9200",
        "MT6989" to "Dimensity 9300", "MT6991" to "Dimensity 9400",
        "S5E9925" to "Exynos 2200", "S5E9945" to "Exynos 2400",
        "GS101" to "Tensor", "GS201" to "Tensor G2"
    )

    fun valid(raw: String?): String? = raw?.trim()?.takeUnless {
        it.lowercase() in setOf("", "unknown", "null", "n/a", "none", "0", "generic")
    }

    fun model(vararg sources: String?): String? {
        val code = sources.firstNotNullOfOrNull(::valid) ?: return null
        return models[code.uppercase()]?.let { "$it ($code)" } ?: code
    }

    fun instructions(cpuInfo: String): String? {
        val flags = cpuInfo.lineSequence().filter { it.substringBefore(':').trim() in setOf("Features", "flags") }
            .map { it.substringAfter(':').trim().split(Regex("\\s+")).toSet() }
            .reduceOrNull { common, next -> common intersect next } ?: return null
        return listOf(
            "asimd" to "NEON", "neon" to "NEON", "aes" to "AES", "sha2" to "SHA-2",
            "sha3" to "SHA-3", "crc32" to "CRC32", "asimdhp" to "FP16", "asimddp" to "DotProd",
            "sve" to "SVE", "sve2" to "SVE2", "i8mm" to "I8MM", "bf16" to "BF16",
            "sse4_2" to "SSE4.2", "avx" to "AVX", "avx2" to "AVX2"
        ).filter { it.first in flags }.map { it.second }.distinct().joinToString(" · ").ifEmpty { null }
    }

    fun dataFs(mounts: Sequence<String>): String? = mounts.mapNotNull { line ->
        val fields = line.split(' ')
        fields.getOrNull(2)?.takeIf { fields.getOrNull(1) == "/data" && it.isNotBlank() }
    }.firstOrNull()

    fun swapMiB(lines: Sequence<String>): Long? = lines.firstOrNull { it.startsWith("SwapTotal:") }
        ?.substringAfter(':')?.trim()?.substringBefore(' ')?.toLongOrNull()?.takeIf { it >= 0 }?.div(1024)

    fun hdr(types: IntArray): String? = types.asList().mapNotNull { type ->
        when (type) {
            android.view.Display.HdrCapabilities.HDR_TYPE_DOLBY_VISION -> "Dolby Vision"
            android.view.Display.HdrCapabilities.HDR_TYPE_HDR10 -> "HDR10"
            android.view.Display.HdrCapabilities.HDR_TYPE_HLG -> "HLG"
            android.view.Display.HdrCapabilities.HDR_TYPE_HDR10_PLUS -> "HDR10+"
            else -> null
        }
    }.distinct().joinToString(" · ").ifEmpty { null }
}
