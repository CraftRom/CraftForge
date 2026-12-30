package com.craftforge.app.util

import android.content.Context
import android.content.SharedPreferences
import android.provider.Settings
import androidx.core.content.edit
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONObject

private fun JSONObject.texts(name: String): Map<String, String> =
    optJSONObject(name)?.let { json -> json.keys().asSequence().associateWith(json::getString) }.orEmpty()

/** За спаданням важливості: коли справджується кілька умов, діє перша. */
enum class AutoTrigger {
    HOT, SCREEN_OFF, APP, LOW_BATTERY, TIME, CHARGING,

    /** Не умова: профіль тимчасово ввімкнув [ProfileComparison]. */
    COMPARISON
}

data class AutoChoice(val trigger: AutoTrigger, val profile: String)

data class DeviceState(
    val isScreenOn: Boolean, val isCharging: Boolean, val batteryPercent: Int?, val app: String? = null, val temperatureC: Float? = null,
    /** Хвилина доби; null, якщо жодне правило від неї не залежить. */
    val minute: Int? = null
)

/** Біля самої межі температура коливається, тож гарячою батарея лишається, доки не охолоне на [COOL_DOWN_C]. */
internal class HeatLatch(private var isHot: Boolean = false) {
    private var limit: Int? = null

    /** @param hotLevel null — умову не задано. */
    fun update(temperatureC: Float?, hotLevel: Int?): Boolean {
        if (hotLevel == null || (limit != null && limit != hotLevel)) isHot = false
        limit = hotLevel
        // Пропуск даних нічого не каже про температуру.
        if (hotLevel != null && temperatureC != null) isHot = temperatureC >= hotLevel || (isHot && temperatureC > hotLevel - COOL_DOWN_C)
        return isHot
    }

    companion object {
        const val COOL_DOWN_C = 4
    }
}

/** Профілі задано посиланнями з [TweakProfiles]; відсутнє означає «не змінювати». */
data class AutoRules(
    val enabled: Boolean = false,
    val screenOff: String? = null,
    val lowBattery: String? = null,
    val charging: String? = null,
    val lowLevel: Int = 20,
    val apps: Map<String, String> = emptyMap(),
    val hot: String? = null,
    val hotLevel: Int = 42,
    val time: String? = null,
    /** Хвилини доби. Проміжок може переходити через північ; однакові межі означають цілу добу. */
    val timeFrom: Int = 23 * 60,
    val timeTo: Int = 7 * 60
) {
    private fun isInTime(minute: Int) = if (timeFrom < timeTo) minute in timeFrom until timeTo else minute >= timeFrom || minute < timeTo

    /**
     * @param isHot за [HeatLatch]: сама лише поточна температура не каже, чи батарея вже охолола.
     * @param exists профіль могли видалити; таку умову пропускаємо.
     */
    fun choose(state: DeviceState, isHot: Boolean = false, exists: (String) -> Boolean = { true }): AutoChoice? {
        if (!enabled) return null
        val isLow = !state.isCharging && state.batteryPercent != null && state.batteryPercent <= lowLevel
        return sequenceOf(
            AutoTrigger.HOT to hot.takeIf { isHot },
            AutoTrigger.SCREEN_OFF to screenOff.takeIf { !state.isScreenOn },
            AutoTrigger.APP to apps[state.app].takeIf { state.isScreenOn },
            AutoTrigger.LOW_BATTERY to lowBattery.takeIf { isLow },
            AutoTrigger.TIME to time.takeIf { state.minute != null && isInTime(state.minute) },
            AutoTrigger.CHARGING to charging.takeIf { state.isCharging }
        ).firstNotNullOfOrNull { (trigger, profile) -> profile?.takeIf(exists)?.let { AutoChoice(trigger, it) } }
    }

    val isAny: Boolean get() = hot != null || time != null || screenOff != null || lowBattery != null || charging != null || apps.isNotEmpty()

    internal fun toJson(): JSONObject = JSONObject()
        .put("enabled", enabled)
        .putOpt("screenOff", screenOff)
        .putOpt("lowBattery", lowBattery)
        .putOpt("charging", charging)
        .put("lowLevel", lowLevel)
        .put("apps", JSONObject(apps))
        .putOpt("hot", hot)
        .put("hotLevel", hotLevel)
        .putOpt("time", time)
        .put("timeFrom", timeFrom)
        .put("timeTo", timeTo)

    internal companion object {
        private const val LAST_MINUTE = 24 * 60 - 1

        fun fromJson(json: JSONObject): AutoRules {
            fun text(name: String) = json.optString(name).ifEmpty { null }
            return AutoRules(
                json.optBoolean("enabled"), text("screenOff"), text("lowBattery"), text("charging"), json.optInt("lowLevel", 20), json.texts("apps"),
                text("hot"), json.optInt("hotLevel", 42), text("time"),
                json.optInt("timeFrom", 23 * 60).coerceIn(0, LAST_MINUTE), json.optInt("timeTo", 7 * 60).coerceIn(0, LAST_MINUTE)
            )
        }
    }
}

/**
 * Правила та власний вибір користувача, до якого повертаємося, коли жодна умова вже не діє. Поки діє
 * автоматичний профіль, у [TweakPrefs] лежать його твіки, тому служба стежить саме за ними.
 */
class AutoProfiles internal constructor(private val store: SharedPreferences, private val bootCount: () -> Int) {

    /** @param tweaks що саме застосовано; відмінності від цього — зміни користувача. */
    data class Active(val choice: AutoChoice, val tweaks: Map<String, String>, val base: Map<String, String>, val boot: Int)

    private val _rules = MutableStateFlow(loadRules())
    val rules: StateFlow<AutoRules> = _rules.asStateFlow()

    private val _active = MutableStateFlow(loadActive())
    val active: StateFlow<Active?> = _active.asStateFlow()

    /** Триває порівняння профілів: до його кінця умови нічого не перемикають. */
    internal val isComparing = MutableStateFlow(false)

    /** Чого зараз вимагають умови. Ручний вибір діє, доки це не зміниться. */
    @Volatile
    internal var wanted: AutoChoice? = null

    @Volatile
    internal var held: AutoChoice? = null

    fun setRules(rules: AutoRules) {
        _rules.value = rules
        store.edit(commit = true) { putString(KEY_RULES, rules.toJson().toString()) }
    }

    /** Власні твіки користувача, зокрема змінені вже під час дії автоматичного профілю. */
    fun base(prefs: SharedPreferences): Map<String, String> {
        val saved = TweakPrefs.saved(prefs)
        val now = _active.value ?: return TweakPrefs.chosen(prefs)
        return now.base + saved.filter { (key, value) -> now.tweaks[key] != value }
    }

    internal fun begin(prefs: SharedPreferences, choice: AutoChoice, tweaks: Map<String, String>) =
        setActive(Active(choice, tweaks, base(prefs), bootCount()))

    internal fun end() = setActive(null)

    /** Користувач сам вибрав профіль: умова, яка діє зараз, його вже не скасує. */
    internal fun holdManual() {
        held = wanted
        end()
    }

    /** Служба зупиняється: наступний запуск оцінює умови наново. */
    internal fun forget() {
        wanted = null
        held = null
    }

    /**
     * Після перезавантаження ядро має типові значення, а умови могли змінитися, тож починаємо з вибору
     * користувача. Викликати до того, як хтось прочитає збережені твіки.
     *
     * @return true, якщо телефон знову перезавантажився невдовзі після перемикання: імовірно, через сам
     * профіль, тому автоматику вимкнено.
     */
    fun recover(prefs: SharedPreferences): Boolean {
        val now = _active.value ?: return false
        if (now.boot == bootCount()) return false
        TweakPrefs.replaceSaved(prefs, base(prefs))
        val failures = if (store.getBoolean(KEY_UNPROVEN, false)) store.getInt(KEY_FAILURES, 0) + 1 else 0
        val isDangerous = failures >= MAX_FAILURES
        store.edit(commit = true) { putInt(KEY_FAILURES, if (isDangerous) 0 else failures) }
        end()
        if (isDangerous) setRules(_rules.value.copy(enabled = false))
        return isDangerous
    }

    /** Телефон пропрацював із профілем досить довго. */
    internal fun markStable() = store.edit(commit = true) {
        putBoolean(KEY_UNPROVEN, false)
        putInt(KEY_FAILURES, 0)
    }

    private fun setActive(value: Active?) {
        _active.value = value
        // commit: власний вибір користувача має бути на диску раніше, ніж його замінить профіль.
        store.edit(commit = true) {
            putBoolean(KEY_UNPROVEN, value != null)
            if (value == null) {
                remove(KEY_ACTIVE)
            } else {
                putString(
                    KEY_ACTIVE,
                    JSONObject()
                        .put("trigger", value.choice.trigger.name)
                        .put("profile", value.choice.profile)
                        .put("tweaks", JSONObject(value.tweaks))
                        .put("base", JSONObject(value.base))
                        .put("boot", value.boot)
                        .toString()
                )
            }
        }
    }

    private fun read(key: String): JSONObject? = store.getString(key, null)?.let { runCatching { JSONObject(it) }.getOrNull() }

    private fun loadRules(): AutoRules = read(KEY_RULES)?.let(AutoRules::fromJson) ?: AutoRules()

    private fun loadActive(): Active? = read(KEY_ACTIVE)?.let { json ->
        val trigger = AutoTrigger.entries.firstOrNull { it.name == json.optString("trigger") } ?: return null
        Active(AutoChoice(trigger, json.optString("profile")), json.texts("tweaks"), json.texts("base"), json.optInt("boot"))
    }

    companion object {
        private const val KEY_RULES = "rules"
        private const val KEY_ACTIVE = "active"
        private const val KEY_UNPROVEN = "unproven"
        private const val KEY_FAILURES = "failures"
        private const val MAX_FAILURES = 2

        @Volatile
        private var instance: AutoProfiles? = null

        fun get(context: Context): AutoProfiles = instance ?: synchronized(this) {
            instance ?: context.applicationContext.let { app ->
                AutoProfiles(app.getSharedPreferences("AutoProfiles", Context.MODE_PRIVATE)) {
                    Settings.Global.getInt(app.contentResolver, Settings.Global.BOOT_COUNT, 0)
                }
            }.also { instance = it }
        }
    }
}
