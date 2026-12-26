package com.craftforge.app.data

import com.craftforge.app.util.GpuController
import java.io.File

/** Без su: запам'ятовуємо доступний файл, щоб не перебирати sysfs з кожним виміром. */
internal class PublicGpuClock(
    private val sys: File = File("/sys/class"),
    private val read: (String) -> String?
) {
    private val path by lazy {
        val devices = runCatching { File(sys, "devfreq").list().orEmpty() }.getOrNull().orEmpty()
        val paths = listOf("kgsl/kgsl-3d0/devfreq/cur_freq", "kgsl/kgsl-3d0/gpuclk") +
            devices.filter(GpuController::isGpuCoreDevice).map { "devfreq/$it/cur_freq" }
        paths.map { File(sys, it).path }.firstOrNull { read(it)?.toLongOrNull() != null }
    }

    fun mhz(): Int? {
        val clock = path?.let(read)?.toLongOrNull() ?: return null
        // Частина драйверів віддає кГц. Неоднозначні або нульові значення пропускаємо.
        return when (clock) {
            in 10_000_000L..5_000_000_000L -> (clock / 1_000_000).toInt()
            in 10_000L..5_000_000L -> (clock / 1_000).toInt()
            else -> null
        }
    }
}
