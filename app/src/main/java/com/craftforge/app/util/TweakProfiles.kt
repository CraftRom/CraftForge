package com.craftforge.app.util

import android.content.Context
import android.content.SharedPreferences
import android.os.Build
import androidx.core.content.edit
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.conflate
import org.json.JSONObject

data class TweakProfile(val name: String, val tweaks: Map<String, String>)

/** Набори твіків, які зберіг користувач, і готовий економний. */
class TweakProfiles internal constructor(private val prefs: SharedPreferences, internal val device: String = Build.DEVICE.orEmpty()) {

    /** @param foreign профіль з іншого пристрою: його частоти відкинуто. */
    data class Imported(val profile: TweakProfile, val foreign: Boolean)

    fun list(): List<TweakProfile> = prefs.all
        .filterKeys { it.startsWith(NAME_PREFIX) }
        .mapNotNull { (key, raw) -> parseTweaks(raw.toString())?.let { TweakProfile(key.removePrefix(NAME_PREFIX), it) } }
        .sortedBy { it.name.lowercase() }

    /** Подія одразу й після кожної зміни профілів. */
    val changes: Flow<Unit> = callbackFlow {
        val listener = SharedPreferences.OnSharedPreferenceChangeListener { _, _ -> trySend(Unit) }
        prefs.registerOnSharedPreferenceChangeListener(listener)
        send(Unit)
        awaitClose { prefs.unregisterOnSharedPreferenceChangeListener(listener) }
    }.conflate()

    fun save(profile: TweakProfile) = prefs.edit { putString(NAME_PREFIX + profile.name, JSONObject(profile.tweaks).toString()) }

    fun delete(name: String) = prefs.edit { remove(NAME_PREFIX + name) }

    /** Збережений економний набір; null, доки його не створено через [createEconomy]. */
    fun economy(): Map<String, String>? = prefs.getString(KEY_ECONOMY, null)?.let(::parseTweaks)

    /** Твіки за посиланням [STOCK], [ECONOMY] чи [refOf]; null — такого профілю немає. */
    fun resolve(ref: String): Map<String, String>? = when (ref) {
        STOCK -> emptyMap()
        ECONOMY -> economy() ?: emptyMap()
        else -> prefs.getString(ref, null)?.takeIf { ref.startsWith(NAME_PREFIX) }?.let(::parseTweaks)
    }

    /** @param create скласти економний набір, якщо його ще не складено. */
    suspend fun resolve(ref: String, create: Boolean): Map<String, String>? =
        if (create && ref == ECONOMY) economy() ?: createEconomy() else resolve(ref)

    /** Посилання на профіль, що діє зараз, зокрема автоматичний. */
    fun activeRef(tweaks: SharedPreferences, auto: AutoProfiles): String {
        auto.active.value?.let { return it.choice.profile }
        val saved = TweakPrefs.chosen(tweaks)
        return when {
            saved.isEmpty() -> STOCK
            economy() == saved -> ECONOMY
            else -> list().firstOrNull { it.tweaks == saved }?.let { refOf(it.name) } ?: CUSTOM
        }
    }

    /** Обмежує продуктивні ядра та GPU. Енергоощадний кластер не чіпаємо: на ньому тримається плавність. */
    suspend fun createEconomy(): Map<String, String>? {
        val detected = CpuTopology.detectCpuClusters()
        val clusters = detected.associate { it.id to CpuTopology.readClusterAvailableFreqsKHz(it) }
        val ranks = detected.map { it.id }.zip(CpuTopology.clusterSpeeds(detected)).toMap()
        val tweaks = economyLimits(clusters, ranks).toMutableMap()
        GpuController.default.read()?.let { gpu -> economyCap(gpu.frequencies)?.let { tweaks[GpuController.KEY_MAX] = it.toString() } }
        if (tweaks.isEmpty()) return null
        prefs.edit { putString(KEY_ECONOMY, JSONObject(tweaks.toMap()).toString()) }
        return tweaks
    }

    fun export(profile: TweakProfile): String = JSONObject()
        .put("format", FORMAT)
        .put("version", 1)
        .put("device", device)
        .put("name", profile.name)
        .put("tweaks", JSONObject(profile.tweaks))
        .toString(2)

    /** Повертає null, якщо це не файл профілю. Невідомі ключі й підозрілі значення пропускає. */
    fun import(raw: String): Imported? {
        val json = runCatching { JSONObject(raw) }.getOrNull()?.takeIf { it.optString("format") == FORMAT } ?: return null
        val foreign = json.optString("device") != device
        val tweaks = safeTweaks(json.optJSONObject("tweaks"), foreign)
        if (tweaks.isEmpty()) return null
        val profile = TweakProfile(freeName(cleanName(json.optString("name"))), tweaks)
        save(profile)
        return Imported(profile, foreign)
    }

    /**
     * Додає профіль із резервної копії. Однойменний з іншими твіками лишається, а такий самий не дублюється.
     *
     * @return збережений профіль; null, якщо в ньому не лишилося жодного придатного твіка.
     */
    internal fun add(name: String, tweaks: JSONObject?, foreign: Boolean): TweakProfile? {
        val safe = safeTweaks(tweaks, foreign).ifEmpty { return null }
        val wanted = cleanName(name)
        list().firstOrNull { it.tweaks == safe && (it.name == wanted || it.name.startsWith("$wanted (")) }?.let { return it }
        return TweakProfile(freeName(wanted), safe).also(::save)
    }

    private fun safeTweaks(json: JSONObject?, foreign: Boolean) =
        parseTweaks(json?.toString().orEmpty()).orEmpty().filterKeys { !foreign || !DEVICE_SPECIFIC.matches(it) }

    private fun cleanName(name: String) = name.trim().take(MAX_NAME).ifEmpty { device }

    private fun freeName(wanted: String): String {
        val taken = list().map { it.name }.toSet()
        return generateSequence(1) { it + 1 }.map { if (it == 1) wanted else "$wanted ($it)" }.first { it !in taken }
    }

    private fun parseTweaks(raw: String): Map<String, String>? {
        val json = runCatching { JSONObject(raw) }.getOrNull() ?: return null
        return json.keys().asSequence().map { it to json.optString(it) }
            .filter { (key, value) -> TweakPrefs.isTweakKey(key) && SAFE_VALUE.matches(value) }
            .toMap()
    }

    companion object {
        const val MAX_NAME = 40
        const val STOCK = "stock"
        const val ECONOMY = "economy"

        /** Твіки, яких не збережено як профіль. */
        const val CUSTOM = "custom"
        private const val FORMAT = "craftforge-profile"
        private const val NAME_PREFIX = "profile:"
        private const val KEY_ECONOMY = ECONOMY
        private const val ECONOMY_PERCENT = 70
        private const val LOWEST_ECONOMY_PERCENT = 40

        private val SAFE_VALUE = Regex("[A-Za-z0-9_.,:\\- ]{1,64}")

        /** Частоти й кластери в кожного пристрою свої. */
        private val DEVICE_SPECIFIC = Regex("cluster_.+|core_.+|saved_gpu_.+|saved_adreno.+|saved_cpuset_.+|saved_(min|max)_freq|saved_probe_.*|saved_interactive_hispeed.*")

        /**
         * Наступний профіль по колу. Однакові набори рахуємо за один, інакше до тих, що після них, черга не дійшла б.
         *
         * @return null, якщо [current] не збігається з жодним.
         */
        fun next(all: List<TweakProfile>, current: Map<String, String>): TweakProfile? {
            val different = all.distinctBy { it.tweaks }
            val active = different.indexOfFirst { it.tweaks == current }
            return if (active < 0) null else different[(active + 1) % different.size]
        }

        fun refOf(name: String): String = NAME_PREFIX + name

        /** Ім'я профілю користувача; null для вбудованих. */
        fun nameOf(ref: String): String? = ref.takeIf { it.startsWith(NAME_PREFIX) }?.removePrefix(NAME_PREFIX)

        fun open(context: Context): TweakProfiles =
            TweakProfiles(context.getSharedPreferences("TweakProfiles", Context.MODE_PRIVATE))

        fun economyLimits(
            clusters: Map<Int, List<Long>>,
            tops: Map<Int, Long> = clusters.mapValues { (_, frequencies) -> frequencies.maxOrNull() ?: 0L }
        ): Map<String, String> {
            if (tops.keys != clusters.keys || tops.values.any { it <= 0 }) return emptyMap()
            val lowest = tops.values.minOrNull() ?: return emptyMap()
            val allEqual = tops.values.all { it == lowest }
            return tops.filterValues { allEqual || it > lowest }.keys.mapNotNull { id ->
                economyCap(clusters.getValue(id))?.let { "cluster_${id}_max_khz" to it.toString() }
            }.toMap()
        }

        /**
         * Найвища частота з таблиці, що не перевищує частки від максимуму. Якщо таблиця неповна, такою
         * може виявитися найнижча, і телефон ледве працював би: тоді межі не ставимо.
         */
        fun economyCap(frequencies: List<Long>): Long? {
            val top = frequencies.maxOrNull() ?: return null
            return (frequencies.filter { it * 100 <= top * ECONOMY_PERCENT }.maxOrNull() ?: frequencies.min()).takeIf { it < top && it * 100 >= top * LOWEST_ECONOMY_PERCENT }
        }
    }
}
