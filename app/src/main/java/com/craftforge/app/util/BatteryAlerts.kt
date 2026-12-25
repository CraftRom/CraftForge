package com.craftforge.app.util

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.BatteryManager
import androidx.core.content.ContextCompat
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.distinctUntilChanged

internal fun batteryPercent(level: Int, scale: Int): Int? =
    if (scale > 0 && level in 0..scale) (level * 100L / scale).toInt() else null

internal fun Intent.levelPercent(): Int? = batteryPercent(
    getIntExtra(BatteryManager.EXTRA_LEVEL, -1),
    getIntExtra(BatteryManager.EXTRA_SCALE, 100)
)

data class BatteryNow(val percent: Int?, val isPlugged: Boolean, val temperatureC: Float?) {
    companion object {
        /** null — система ще нічого не повідомила. */
        fun read(context: Context): BatteryNow? =
            context.applicationContext.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))?.let(::from)

        fun from(intent: Intent): BatteryNow {
            return BatteryNow(
                percent = intent.levelPercent(),
                isPlugged = intent.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0) != 0,
                temperatureC = intent.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, Int.MIN_VALUE).takeIf { it != Int.MIN_VALUE }?.let { it / 10f }
            )
        }

        /** Лише те, про що система повідомляє сама: пристрій заради цього не прокидається. */
        fun watch(context: Context): Flow<BatteryNow> = callbackFlow {
            val receiver = object : BroadcastReceiver() {
                override fun onReceive(context: Context, intent: Intent) { trySend(from(intent)) }
            }
            ContextCompat.registerReceiver(context, receiver, IntentFilter(Intent.ACTION_BATTERY_CHANGED), ContextCompat.RECEIVER_NOT_EXPORTED)
                ?.let { trySend(from(it)) }
            awaitClose { context.unregisterReceiver(receiver) }
        }.conflate().distinctUntilChanged()
    }
}

/** 0 — сповіщення вимкнено. */
data class AlertLimits(val chargePercent: Int = 0, val temperatureC: Int = 0) {
    val isAny: Boolean get() = chargePercent > 0 || temperatureC > 0
}

enum class BatteryAlert { CHARGED, HOT }

/** Повідомляє про кожну подію один раз, доки вона не мине. */
class BatteryAlerts {
    private val shown = mutableSetOf<BatteryAlert>()
    private var previousLimits = AlertLimits()

    fun check(now: BatteryNow, limits: AlertLimits): List<BatteryAlert> {
        val percent = now.percent
        val temperature = now.temperatureC
        val isCharged = limits.chargePercent > 0 && now.isPlugged && percent != null && percent >= limits.chargePercent
        val isHot = limits.temperatureC > 0 && temperature != null && temperature >= limits.temperatureC
        // Біля самої межі температура коливається, і без запасу сповіщення сипалися б одне за одним.
        val isCool = limits.temperatureC == 0 || (temperature != null && temperature < limits.temperatureC - COOL_DOWN_C)
        // Поки кабель під'єднано, пропуск даних чи коливання рівня не починають нову сесію.
        if (!now.isPlugged || limits.chargePercent != previousLimits.chargePercent) shown -= BatteryAlert.CHARGED
        if (isCool || limits.temperatureC != previousLimits.temperatureC) shown -= BatteryAlert.HOT
        previousLimits = limits
        return listOfNotNull(BatteryAlert.CHARGED.takeIf { isCharged }, BatteryAlert.HOT.takeIf { isHot }).filter(shown::add)
    }

    private companion object {
        const val COOL_DOWN_C = 3
    }
}
