package com.craftforge.app.util

import android.content.Context
import com.craftforge.app.service.BatteryHistoryService
import com.craftforge.app.service.RefreshRateService
import com.craftforge.app.service.SystemModesService
import com.craftforge.app.ui.theme.Appearance
import com.craftforge.app.ui.theme.AppearanceStore
import com.craftforge.app.ui.theme.ThemeMode
import com.craftforge.app.update.Updater
import org.json.JSONArray
import org.json.JSONObject

/**
 * Налаштування застосунку одним файлом. Відновлення нічого не записує в ядро: твіки повертаються як профіль,
 * автоматика — вимкненою, а застосування при старті та захист від невдалих змін узагалі не чіпаємо. Інакше чужий
 * чи пошкоджений файл міг би зациклити завантаження.
 */
class SettingsBackup internal constructor(
    private val app: Context,
    private val tweaks: () -> Map<String, String>,
    private val profiles: TweakProfiles,
    private val auto: AutoProfiles,
    private val appearance: AppearanceStore,
    private val rates: RefreshRates,
    private val modes: SystemModes
) {
    /**
     * @param profiles скільки профілів додано; ті, що вже були, не рахуємо.
     * @param tweaksProfile профіль із твіками, які діяли під час копіювання.
     * @param hasRules автоматичні правила замінено, їх треба ввімкнути вручну.
     * @param hasRates частоти екрана для застосунків замінено, їх теж треба ввімкнути вручну.
     * @param hasModes автоматичні режими замінено, їх теж треба ввімкнути вручну.
     * @param foreign копія з іншого пристрою: частоти відкинуто.
     */
    data class Restored(val profiles: Int, val tweaksProfile: String?, val hasRules: Boolean, val foreign: Boolean, val isServiceRefused: Boolean, val hasRates: Boolean = false, val hasModes: Boolean = false)

    fun create(): String {
        val battery = BatteryHistoryService.prefs(app)
        val limits = BatteryHistoryService.limits(battery)
        val look = appearance.state.value
        return JSONObject()
            .put("format", FORMAT)
            .put("version", VERSION)
            .put("device", profiles.device)
            .put("tweaks", JSONObject(tweaks()))
            .put("profiles", JSONArray(profiles.list().map { JSONObject().put("name", it.name).put("tweaks", JSONObject(it.tweaks)) }))
            .put("rules", auto.rules.value.toJson())
            .put("rates", rates.rules.value.toJson())
            .put("modes", modes.rules.value.toJson())
            .put("appearance", JSONObject().put("mode", look.mode.name).put("wallpaper", look.wallpaperColors).put("black", look.blackBackground))
            .put(
                "battery",
                JSONObject().put("history", BatteryHistoryService.isEnabled(app)).put("charge", limits.chargePercent).put("heat", limits.temperatureC)
            )
            .put("updates", JSONObject().put("automatic", Updater.get(app).isAutomatic))
            .toString(2)
    }

    /**
     * @param tweaksName назва профілю для твіків, які діяли під час копіювання.
     * @return null, якщо це не копія CraftForge або її зроблено новішою версією; тоді нічого не змінено.
     */
    fun restore(raw: String, tweaksName: String): Restored? {
        val json = runCatching { JSONObject(raw) }.getOrNull() ?: return null
        if (json.optString("format") != FORMAT || json.optInt("version") !in 1..VERSION) return null
        // Спершу розбираємо весь файл, щоб пошкоджений не лишив налаштування зміненими наполовину.
        val rules = json.optJSONObject("rules")?.let { runCatching { AutoRules.fromJson(it) }.getOrNull() ?: return null }
        val rateRules = json.optJSONObject("rates")?.let { runCatching { RateRules.fromJson(it) }.getOrNull() ?: return null }

        val modeRules = json.optJSONObject("modes")?.let { runCatching { ModeRules.fromJson(it) }.getOrNull() ?: return null }

        val foreign = json.optString("device") != profiles.device
        val before = profiles.list().size
        val renamed = mutableMapOf<String, String>()
        json.optJSONArray("profiles")?.let { list ->
            (0 until minOf(list.length(), MAX_PROFILES)).mapNotNull(list::optJSONObject).forEach { item ->
                val name = item.optString("name")
                profiles.add(name, item.optJSONObject("tweaks"), foreign)?.let { renamed[TweakProfiles.refOf(name)] = TweakProfiles.refOf(it.name) }
            }
        }
        val added = profiles.list().size - before
        val own = profiles.add(tweaksName, json.optJSONObject("tweaks"), foreign)?.name

        val hasRules = rules != null && rules.isAny
        if (rules != null && hasRules) {
            fun ref(old: String?) = if (old == TweakProfiles.STOCK || old == TweakProfiles.ECONOMY) old else renamed[old]
            auto.setRules(
                AutoRules(
                    enabled = false,
                    screenOff = ref(rules.screenOff),
                    lowBattery = ref(rules.lowBattery),
                    charging = ref(rules.charging),
                    lowLevel = rules.lowLevel.coerceIn(5, 50),
                    apps = rules.apps.mapNotNull { (app, profile) -> ref(profile)?.takeIf { PACKAGE.matches(app) }?.let { app to it } }.toMap(),
                    hot = ref(rules.hot),
                    hotLevel = rules.hotLevel.coerceIn(35, 60),
                    time = ref(rules.time),
                    timeFrom = rules.timeFrom,
                    timeTo = rules.timeTo
                )
            )
        }
        val rateApps = rateRules?.apps.orEmpty().filter { (app, rate) -> PACKAGE.matches(app) && rate in 1..MAX_RATE }
        if (rateApps.isNotEmpty()) {
            rates.setRules(RateRules(enabled = false, apps = rateApps))
            RefreshRateService.refresh(app)
        }
        val hasModes = modeRules != null && modeRules.modes.isNotEmpty()
        if (modeRules != null && hasModes) {
            modes.setRules(modeRules.copy(enabled = false))
            SystemModesService.refresh(app)
        }
        json.optJSONObject("appearance")?.let { look ->
            appearance.set(
                Appearance(
                    mode = ThemeMode.entries.firstOrNull { it.name == look.optString("mode") } ?: ThemeMode.SYSTEM,
                    wallpaperColors = look.optBoolean("wallpaper"),
                    blackBackground = look.optBoolean("black")
                )
            )
        }
        val isStarted = json.optJSONObject("battery")?.let { battery ->
            val limits = AlertLimits(battery.optInt("charge").takeIf { it in 50..100 } ?: 0, battery.optInt("heat").takeIf { it in 35..60 } ?: 0)
            val hasLimits = BatteryHistoryService.setLimits(app, limits)
            if (battery.optBoolean("history")) BatteryHistoryService.enable(app) else BatteryHistoryService.disable(app).let { hasLimits }
        } ?: true
        json.optJSONObject("updates")?.let { Updater.get(app).isAutomatic = it.optBoolean("automatic", true) }
        return Restored(added, own, hasRules, foreign, isServiceRefused = !isStarted, hasRates = rateApps.isNotEmpty(), hasModes = hasModes)
    }

    companion object {
        private const val FORMAT = "craftforge-backup"
        private const val VERSION = 1
        private const val MAX_PROFILES = 100
        private const val MAX_RATE = 240
        private val PACKAGE = Regex("[A-Za-z0-9_]+(\\.[A-Za-z0-9_]+)+")

        fun open(context: Context): SettingsBackup {
            val app = context.applicationContext
            val auto = AutoProfiles.get(app)
            return SettingsBackup(app, { auto.base(TweakPrefs.open(app)) }, TweakProfiles.open(app), auto, AppearanceStore.get(app), RefreshRates.get(app), SystemModes.get(app))
        }
    }
}
