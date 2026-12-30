package com.craftforge.app.util

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import kotlin.math.abs

/** @param profile посилання на профіль, що діяв під час вимірювання. */
data class Measurement(
    val timeMs: Long,
    val profile: String,
    val tweakCount: Int,
    val temperatureC: Float?,
    val isCharging: Boolean,
    val readings: Map<Metric, Reading>
)

enum class Verdict { BETTER, WORSE, SAME }

/** @param change частка: 0,1 = на 10% більше. */
data class Difference(val metric: Metric, val before: Double, val after: Double, val change: Double, val verdict: Verdict)

/** Різницю, меншу за розкид самих повторів, не видаємо за покращення. */
fun compare(before: Measurement, after: Measurement): List<Difference> = Metric.entries.mapNotNull { metric ->
    val old = before.readings[metric]?.takeIf { it.value > 0 } ?: return@mapNotNull null
    val new = after.readings[metric] ?: return@mapNotNull null
    val change = new.value / old.value - 1
    val isNoise = abs(change) <= maxOf(MIN_NOISE, old.spread + new.spread)
    Difference(
        metric, old.value, new.value, change,
        when {
            isNoise -> Verdict.SAME
            (change > 0) == metric.higherIsBetter -> Verdict.BETTER
            else -> Verdict.WORSE
        }
    )
}

/** Два вимірювання того самого профілю; різниця між ними — теж розкид. */
internal fun Measurement.with(other: Measurement): Measurement = copy(
    timeMs = maxOf(timeMs, other.timeMs),
    temperatureC = if (temperatureC != null && other.temperatureC != null) (temperatureC + other.temperatureC) / 2 else temperatureC ?: other.temperatureC,
    readings = readings.mapNotNull { (metric, first) ->
        val second = other.readings[metric] ?: return@mapNotNull null
        val middle = (first.value + second.value) / 2
        metric to Reading(middle, maxOf(first.spread, second.spread, if (middle > 0) abs(first.value - second.value) / 2 / middle else 0.0))
    }.toMap()
)

private const val MIN_NOISE = 0.03

/** Останні вимірювання, найновіші спершу. Читає й пише диск. */
class Measurements internal constructor(private val file: File) {

    fun list(): List<Measurement> = runCatching {
        val all = JSONArray(file.readText())
        (0 until all.length()).mapNotNull { index -> runCatching { parse(all.getJSONObject(index)) }.getOrNull() }
    }.getOrDefault(emptyList())

    fun add(measurement: Measurement): List<Measurement> =
        (listOf(measurement) + list()).take(MAX_COUNT).also { all -> file.replaceText(JSONArray(all.map(::toJson)).toString()) }

    fun clear() { file.delete() }

    private fun toJson(item: Measurement) = JSONObject()
        .put("time", item.timeMs)
        .put("profile", item.profile)
        .put("tweaks", item.tweakCount)
        .putOpt("temperature", item.temperatureC?.toDouble())
        .put("charging", item.isCharging)
        .put("readings", JSONObject(item.readings.entries.associate { (metric, reading) ->
            metric.name to JSONObject().put("value", reading.value).put("spread", reading.spread)
        }))

    private fun parse(json: JSONObject): Measurement {
        val readings = json.getJSONObject("readings")
        return Measurement(
            timeMs = json.getLong("time"),
            profile = json.getString("profile"),
            tweakCount = json.getInt("tweaks"),
            temperatureC = json.optDouble("temperature").takeIf { !it.isNaN() }?.toFloat(),
            isCharging = json.getBoolean("charging"),
            readings = Metric.entries.filter { readings.has(it.name) }.associateWith { metric ->
                readings.getJSONObject(metric.name).let { Reading(it.getDouble("value"), it.getDouble("spread")) }
            }
        )
    }

    companion object {
        private const val MAX_COUNT = 20

        fun open(context: Context) = Measurements(File(context.filesDir, "measurements.json"))
    }
}
