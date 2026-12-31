package com.craftforge.app.data

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.BatteryManager
import android.os.Build
import android.os.SystemClock
import com.craftforge.app.R
import com.craftforge.app.util.PermissionManager
import com.craftforge.app.util.levelPercent
import kotlin.math.roundToInt

class BatteryReader(context: Context, private val isRooted: Boolean) : InfoReader(context) {

    private val manager by lazy {
        runCatching { appContext.getSystemService(Context.BATTERY_SERVICE) as? BatteryManager }.getOrNull()
    }

    private var sysfsBatteryCyclesDenied = false
    private var sysfsBatteryCurrentDenied = false
    private val readableNodeCache = mutableMapOf<String, String?>()

    @Volatile
    private var cachedBatteryIntent: Intent? = null
    @Volatile
    private var cachedBatteryIntentAtMs: Long = 0L
    @Volatile
    private var cachedBatterySnapshot: BatteryRealtimeSnapshot? = null
    @Volatile
    private var cachedBatterySnapshotAtMs: Long = 0L

    /** Паспортна ємність. Для застосунків API немає, тож беремо з драйвера або з профілю живлення системи. */
    val designCapacityMah: Int? by lazy { readCapacity("charge_full_design") ?: powerProfileCapacity() }

    /** Ємність, яку контролер батареї вважає повною зараз. */
    private val measuredCapacityMah: Int? by lazy { readCapacity("charge_full") }

    private fun readCapacity(node: String): Int? =
        DeviceFacts.capacityMah(readFirstNode(SUPPLIES.map { "/sys/class/power_supply/$it/$node" }, isRooted))

    @SuppressLint("PrivateApi")
    private fun powerProfileCapacity(): Int? = runCatching {
        val type = Class.forName("com.android.internal.os.PowerProfile")
        val profile = type.getConstructor(Context::class.java).newInstance(appContext)
        (type.getMethod("getBatteryCapacity").invoke(profile) as Double).toInt()
    }.getOrNull()?.takeIf { it > PLACEHOLDER_CAPACITY_MAH }

    /** Без даних драйвера оцінюємо за лічильником заряду; на малому заряді похибка завелика. */
    private fun fullCapacityMah(percent: Int?, charge: Int?): Int? =
        measuredCapacityMah ?: DeviceFacts.estimatedCapacityMah(
            charge ?: -1,
            percent
        )

    private fun getBatteryIntentCached(maxAgeMs: Long = 1_500L): Intent? {
        val now = SystemClock.elapsedRealtime()
        val cached = cachedBatteryIntent
        if (cached != null && now - cachedBatteryIntentAtMs <= maxAgeMs) return cached

        val fresh = runCatching {
            appContext.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
        }.getOrNull()
        cachedBatteryIntent = fresh
        cachedBatteryIntentAtMs = now
        return fresh
    }

    internal data class Summary(val percent: Int?, val temperatureC: Float?, val status: Int, val isPlugged: Boolean) {
        /** «Заряджено» дехто з драйверів повідомляє ще довго після того, як кабель від'єднали. */
        val isCharging: Boolean
            get() = status == BatteryManager.BATTERY_STATUS_CHARGING || (status == BatteryManager.BATTERY_STATUS_FULL && isPlugged)
    }

    /** Головному екрану не потрібні лічильники, струм і прогноз часу заряджання. */
    internal fun summary(intent: Intent? = getBatteryIntentCached()): Summary {
        val percent = runCatching { manager?.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY) }
            .getOrNull()?.takeIf { it in 0..100 } ?: intent?.levelPercent()
        val temperature = intent?.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, Int.MIN_VALUE)
            ?.takeIf { it != Int.MIN_VALUE }?.let { it / 10f }
        return Summary(
            percent, temperature, intent?.getIntExtra(BatteryManager.EXTRA_STATUS, -1) ?: -1,
            isPlugged = (intent?.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0) ?: 0) != 0
        )
    }

    fun snapshot(maxAgeMs: Long = 1_500L): BatteryRealtimeSnapshot {
        val now = SystemClock.elapsedRealtime()
        cachedBatterySnapshot?.let { if (now - cachedBatterySnapshotAtMs <= maxAgeMs) return it }

        val batteryIntent = getBatteryIntentCached(maxAgeMs = maxAgeMs)
        val summary = summary(batteryIntent)
        val batteryVoltageMv = batteryIntent?.getIntExtra(BatteryManager.EXTRA_VOLTAGE, -1) ?: -1
        val batteryTechnology = batteryIntent?.getStringExtra(BatteryManager.EXTRA_TECHNOLOGY).orUnknown()
        val batteryStatusRaw = summary.status
        val batteryCurrentMa = getBatteryCurrentMa(batteryStatusRaw == BatteryManager.BATTERY_STATUS_FULL)
        val isCharging = summary.isCharging

        val batteryStatus = when (batteryStatusRaw) {
            BatteryManager.BATTERY_STATUS_CHARGING -> str(R.string.value_battery_charging)
            BatteryManager.BATTERY_STATUS_DISCHARGING -> str(R.string.value_battery_discharging)
            BatteryManager.BATTERY_STATUS_FULL -> str(R.string.value_battery_full)
            BatteryManager.BATTERY_STATUS_NOT_CHARGING -> str(R.string.value_battery_not_charging)
            else -> unknown
        }

        val batteryHealth = when (batteryIntent?.getIntExtra(BatteryManager.EXTRA_HEALTH, -1)) {
            BatteryManager.BATTERY_HEALTH_GOOD -> str(R.string.value_health_good)
            BatteryManager.BATTERY_HEALTH_OVERHEAT -> str(R.string.value_health_overheat)
            BatteryManager.BATTERY_HEALTH_DEAD -> str(R.string.value_health_dead)
            BatteryManager.BATTERY_HEALTH_OVER_VOLTAGE -> str(R.string.value_health_over_voltage)
            BatteryManager.BATTERY_HEALTH_UNSPECIFIED_FAILURE -> str(R.string.value_health_failure)
            BatteryManager.BATTERY_HEALTH_COLD -> str(R.string.value_health_cold)
            else -> unknown
        }

        val chargingSource = when (batteryIntent?.getIntExtra(BatteryManager.EXTRA_PLUGGED, -1)) {
            BatteryManager.BATTERY_PLUGGED_USB -> "USB"
            BatteryManager.BATTERY_PLUGGED_AC -> "AC"
            BatteryManager.BATTERY_PLUGGED_DOCK -> str(R.string.value_source_dock)
            BatteryManager.BATTERY_PLUGGED_WIRELESS -> str(R.string.value_source_wireless)
            else -> str(R.string.value_source_battery)
        }

        val batteryPowerWatts = if (isCharging && batteryCurrentMa > 0 && batteryVoltageMv > 0) {
            ((batteryCurrentMa.toDouble() / 1000.0) * (batteryVoltageMv.toDouble() / 1000.0) * 100.0).roundToInt() / 100.0
        } else {
            0.0
        }

        val charge = runCatching { manager?.getIntProperty(BatteryManager.BATTERY_PROPERTY_CHARGE_COUNTER) }
            .getOrNull()?.takeIf { it >= 0 }
        val energy = runCatching { manager?.getLongProperty(BatteryManager.BATTERY_PROPERTY_ENERGY_COUNTER) }
            .getOrNull()?.takeIf { it > 0 }
        return BatteryRealtimeSnapshot(
            percent = summary.percent,
            status = batteryStatus,
            health = batteryHealth,
            technology = batteryTechnology,
            temperatureC = summary.temperatureC,
            voltageMv = batteryVoltageMv,
            currentMa = batteryCurrentMa,
            powerWatts = batteryPowerWatts,
            chargingSource = chargingSource,
            isCharging = isCharging,
            isFastCharging = batteryPowerWatts >= 10.0,
            cycleCount = getBatteryCycleCount(batteryIntent) ?: -1,
            healthPercent = healthPercent(),
            fullMah = fullCapacityMah(summary.percent, charge),
            remainingMah = charge?.let { DeviceFacts.remainingMah(it, summary.percent) },
            remainingMwh = energy?.div(1_000_000),
            chargeTimeRemainingMs = runCatching { manager?.computeChargeTimeRemaining() }.getOrNull() ?: -1L
        ).also {
            cachedBatterySnapshot = it
            cachedBatterySnapshotAtMs = now
        }
    }

    /** Частка початкової ємності за оцінкою системи; потрібен дозвіл BATTERY_STATS, який надають через Shizuku. */
    private fun healthPercent(): Int? {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.UPSIDE_DOWN_CAKE) return null
        if (!PermissionManager.hasPermission(appContext, Manifest.permission.BATTERY_STATS)) return null
        // Нуль — телефон оцінки не має.
        return runCatching { manager?.getIntProperty(PROPERTY_STATE_OF_HEALTH) }.getOrNull()?.takeIf { it in 1..100 }
    }

    private fun getBatteryCurrentMa(isFull: Boolean): Int {
        val microAmps = runCatching { manager?.getLongProperty(BatteryManager.BATTERY_PROPERTY_CURRENT_NOW) }
            .getOrNull() ?: Long.MIN_VALUE
        if (microAmps != Long.MIN_VALUE && microAmps != 0L) {
            return currentMa(microAmps, isFull)
        }

        val paths = listOf(
            "/sys/class/power_supply/battery/current_now",
            "/sys/class/power_supply/bms/current_now",
            "/sys/class/power_supply/main/current_now",
            "/sys/class/power_supply/battery/batt_current",
            "/sys/class/power_supply/battery/batt_current_now",
            "/sys/devices/platform/battery/power_supply/battery/current_now"
        )
        val content = readCachedNode("battery_current", paths, sysfsBatteryCurrentDenied)
        if (content != null) {
            val rawValue = content.toLongOrNull() ?: return 0
            return currentMa(rawValue, isFull)
        }
        sysfsBatteryCurrentDenied = true
        return 0
    }

    /** Біля межі заряду струм падає до одиниць міліампер, і мікроампери стають схожими на міліампери: одиниці пам'ятаємо з попередніх вимірів. */
    private fun currentMa(raw: Long, isFull: Boolean): Int {
        if (DeviceFacts.isSurelyMicroAmps(raw)) isMicroAmps = true
        return DeviceFacts.currentMa(raw, isMicroAmps || isFull)
    }

    private fun getBatteryCycleCount(batteryIntent: Intent?): Int? {
        val reported = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            batteryIntent?.getIntExtra(BatteryManager.EXTRA_CYCLE_COUNT, -1)?.takeIf { it >= 0 }
        } else null
        // Нуль означає або нову батарею, або те, що виробник лічильника системі не віддає: тоді дивимося й деінде.
        if (reported != null && reported > 0) return reported

        vendorCycleProperty?.let { id ->
            runCatching { manager?.getIntProperty(id) }.getOrNull()?.takeIf { it > 0 }?.let { return it }
        }

        val sysfsCandidates = listOf(
            "/sys/class/power_supply/battery/cycle_count",
            "/sys/class/power_supply/bms/cycle_count",
            "/sys/class/power_supply/maxfg/cycle_count",
            "/sys/class/power_supply/battery/charge_cycles"
        )

        val fromSysfs = readCachedNode("battery_cycle_count", sysfsCandidates, sysfsBatteryCyclesDenied)
            ?.toIntOrNull()
            ?.takeIf { it >= 0 }
        if (fromSysfs != null) return fromSysfs

        sysfsBatteryCyclesDenied = true
        return reported
    }

    private fun readCachedNode(cacheKey: String, candidates: List<String>, isDenied: Boolean): String? {
        val cachedPath = readableNodeCache[cacheKey]
        if (!cachedPath.isNullOrBlank()) {
            val value = readFirstLine(cachedPath)
            if (!value.isNullOrBlank()) return value
            readableNodeCache.remove(cacheKey)
        }

        if (isDenied) return null

        for (path in candidates) {
            val value = readFirstLine(path)
            if (!value.isNullOrBlank()) {
                readableNodeCache[cacheKey] = path
                return value
            }
        }
        readableNodeCache[cacheKey] = null
        return null
    }

    internal companion object {
        /** Спільне для всіх екранів: драйвер у телефоні один. */
        @Volatile
        private var isMicroAmps = false

        fun resetForTests() { isMicroAmps = false }

        // Деякі прошивки надають додаткову властивість. Перевіряємо її наявність лише раз.
        private val vendorCycleProperty by lazy {
            runCatching { BatteryManager::class.java.getField("BATTERY_PROPERTY_CYCLE_COUNT").getInt(null) }.getOrNull()
        }

        /** BatteryManager.BATTERY_PROPERTY_STATE_OF_HEALTH, прихована від застосунків. */
        private const val PROPERTY_STATE_OF_HEALTH = 10

        private val SUPPLIES = listOf("battery", "bms", "maxfg")

        /** Стільки вказує типовий профіль, у який виробник не вписав справжнє значення. */
        private const val PLACEHOLDER_CAPACITY_MAH = 1_000
    }
}
