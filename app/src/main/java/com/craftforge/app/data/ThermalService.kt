package com.craftforge.app.data

import android.os.SystemClock
import com.craftforge.app.shell.ShizukuAccess
import com.craftforge.app.shell.ShizukuState
import com.craftforge.app.util.RootManager

data class ServiceTemperature(val type: Int, val name: String, val celsius: Float)

/** Температури, які виробник віддає самій системі. Застосунки їх не бачать, а shell бачить. */
internal class ThermalService(
    private val isReady: () -> Boolean = { ShizukuAccess.state.value == ShizukuState.READY },
    private val clock: () -> Long = SystemClock::elapsedRealtime,
    private val exec: (String) -> RootManager.CmdResult = { ShizukuAccess.exec(it, timeoutSec = 5) }
) {
    private var cached = emptyList<ServiceTemperature>()
    private var readAt: Long? = null

    /** Служба відповіла, але датчиків не назвала: цей телефон їх не віддає, і питати далі марно. */
    private var isSilent = false

    /** Кожне читання — окремий процес, тож частіше, ніж раз на [MIN_INTERVAL_MS], не питаємо. */
    @Synchronized
    fun read(): List<ServiceTemperature> {
        if (isSilent || !isReady()) return emptyList()
        val now = clock()
        readAt?.let { if (now - it < MIN_INTERVAL_MS) return cached }
        val result = exec("dumpsys thermalservice")
        cached = if (result.ok) parse(result.out) else emptyList()
        isSilent = result.ok && cached.isEmpty()
        readAt = now
        return cached
    }

    fun hottest(type: Int): ServiceTemperature? = read().filter { it.type == type }.maxByOrNull { it.celsius }

    companion object {
        const val CPU = 0
        const val GPU = 1
        const val SKIN = 3
        private const val MIN_INTERVAL_MS = 3_000L
        private const val LIVE_SECTION = "Current temperatures from HAL"
        private val READING = Regex("\\bTemperature\\{mValue=([^,]+), mType=(-?\\d+), mName=(.*?), mStatus=")

        /** Збережені службою значення старіші за поточні, тож беремо їх, лише коли поточних немає. */
        internal fun parse(out: String): List<ServiceTemperature> =
            readings(out.substringAfter(LIVE_SECTION, "")).ifEmpty { readings(out.substringBefore(LIVE_SECTION)) }

        private fun readings(text: String) = READING.findAll(text).mapNotNull { match ->
            val (value, type, name) = match.destructured
            DeviceFacts.celsius(value)?.let { ServiceTemperature(type.toInt(), name, it) }
        }.toList()
    }
}
