package com.craftforge.app.data

import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.BatteryManager
import android.os.Build
import android.os.SystemClock
import com.craftforge.app.R
import com.craftforge.app.data.models.BatteryData
import kotlin.math.roundToInt

class BatteryReader(context: Context, private val isRooted: Boolean) : InfoReader(context) {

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
    private fun fullCapacityMah(batteryManager: BatteryManager, percent: Int?): Int? =
        measuredCapacityMah ?: DeviceFacts.estimatedCapacityMah(
            batteryManager.getIntProperty(BatteryManager.BATTERY_PROPERTY_CHARGE_COUNTER),
            percent
        )

    fun dashboardData(): BatteryData {
        val snapshot = snapshot()
        return BatteryData(
            levelPercent = snapshot.percent,
            voltageMv = snapshot.voltageMv,
            batteryChargePower = snapshot.powerWatts,
            temperature = snapshot.temperatureC?.roundToInt(),
            isCharging = snapshot.isCharging
        )
    }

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

    fun snapshot(maxAgeMs: Long = 1_500L): BatteryRealtimeSnapshot {
        val now = SystemClock.elapsedRealtime()
        cachedBatterySnapshot?.let { if (now - cachedBatterySnapshotAtMs <= maxAgeMs) return it }

        val batteryManager = appContext.getSystemService(Context.BATTERY_SERVICE) as BatteryManager
        val batteryIntent = getBatteryIntentCached(maxAgeMs = maxAgeMs)
        val batteryPercent = batteryManager.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY)
            .takeIf { it in 0..100 } ?: batteryIntent?.levelPercent()
        val batteryVoltageMv = batteryIntent?.getIntExtra(BatteryManager.EXTRA_VOLTAGE, -1) ?: -1
        // Від'ємна температура — справжнє значення на морозі, а не ознака помилки.
        val batteryTemperatureC = batteryIntent?.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, Int.MIN_VALUE)
            ?.takeIf { it != Int.MIN_VALUE }
            ?.let { it / 10f }
        val batteryTechnology = batteryIntent?.getStringExtra(BatteryManager.EXTRA_TECHNOLOGY).orUnknown()
        val batteryStatusRaw = batteryIntent?.getIntExtra(BatteryManager.EXTRA_STATUS, -1) ?: -1
        val batteryCurrentMa = getBatteryCurrentMa(batteryManager, batteryStatusRaw == BatteryManager.BATTERY_STATUS_FULL)
        val isCharging = batteryStatusRaw == BatteryManager.BATTERY_STATUS_CHARGING ||
            batteryStatusRaw == BatteryManager.BATTERY_STATUS_FULL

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

        return BatteryRealtimeSnapshot(
            percent = batteryPercent,
            status = batteryStatus,
            health = batteryHealth,
            technology = batteryTechnology,
            temperatureC = batteryTemperatureC,
            voltageMv = batteryVoltageMv,
            currentMa = batteryCurrentMa,
            powerWatts = batteryPowerWatts,
            chargingSource = chargingSource,
            isCharging = isCharging,
            isFastCharging = batteryPowerWatts >= 10.0,
            cycleCount = getBatteryCycleCount(batteryManager, batteryIntent) ?: -1,
            fullMah = fullCapacityMah(batteryManager, batteryPercent),
            chargeTimeRemainingMs = getChargeTimeRemainingCompat(batteryManager)
        ).also {
            cachedBatterySnapshot = it
            cachedBatterySnapshotAtMs = now
        }
    }

    private fun Intent.levelPercent(): Int? {
        val level = getIntExtra(BatteryManager.EXTRA_LEVEL, -1)
        val scale = getIntExtra(BatteryManager.EXTRA_SCALE, -1)
        return if (level >= 0 && scale > 0) level * 100 / scale else null
    }

    private fun getChargeTimeRemainingCompat(batteryManager: BatteryManager): Long =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) batteryManager.computeChargeTimeRemaining() else -1L

    private fun getBatteryCurrentMa(batteryManager: BatteryManager, isFull: Boolean): Int {
        val microAmps = batteryManager.getLongProperty(BatteryManager.BATTERY_PROPERTY_CURRENT_NOW)
        if (microAmps != Long.MIN_VALUE && microAmps != 0L) {
            return DeviceFacts.currentMa(microAmps, isFull)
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
            return DeviceFacts.currentMa(rawValue, isFull)
        }
        sysfsBatteryCurrentDenied = true
        return 0
    }

    private fun getBatteryCycleCount(bm: BatteryManager, batteryIntent: Intent? = null): Int? {
        val fromApi = runCatching {
            val field = BatteryManager::class.java.getField("BATTERY_PROPERTY_CYCLE_COUNT")
            val propId = field.getInt(null)
            bm.getIntProperty(propId)
        }.getOrNull()?.takeIf { it > 0 && it != Int.MIN_VALUE }

        if (fromApi != null) return fromApi

        val fromIntent = runCatching {
            val extraField = BatteryManager::class.java.getField("EXTRA_CYCLE_COUNT")
            val extraKey = extraField.get(null) as? String
            extraKey?.let { key -> batteryIntent?.getIntExtra(key, -1) }
        }.getOrNull()?.takeIf { it != null && it > 0 }

        if (fromIntent != null) return fromIntent

        val sysfsCandidates = listOf(
            "/sys/class/power_supply/battery/cycle_count",
            "/sys/class/power_supply/bms/cycle_count",
            "/sys/class/power_supply/maxfg/cycle_count",
            "/sys/class/power_supply/battery/charge_cycles"
        )

        val fromSysfs = readCachedNode("battery_cycle_count", sysfsCandidates, sysfsBatteryCyclesDenied)
            ?.toIntOrNull()
            ?.takeIf { it > 0 }
        if (fromSysfs != null) return fromSysfs

        sysfsBatteryCyclesDenied = true
        return null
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

    private companion object {
        val SUPPLIES = listOf("battery", "bms", "maxfg")

        /** Стільки вказує типовий профіль, у який виробник не вписав справжнє значення. */
        const val PLACEHOLDER_CAPACITY_MAH = 1_000
    }
}
