package com.craftforge.app.data

import androidx.annotation.StringRes
import com.craftforge.app.R

enum class HiddenCategory(@param:StringRes val title: Int) {
    DISPLAY(R.string.hidden_cat_display),
    PERFORMANCE(R.string.hidden_cat_performance),
    BATTERY(R.string.hidden_cat_battery),
    NETWORK(R.string.hidden_cat_network),
    PRIVACY(R.string.hidden_cat_privacy),
    SYSTEM(R.string.hidden_cat_system),
    DIAGNOSTICS(R.string.hidden_cat_diagnostics)
}

/** Звідки екран: екрани [XIAOMI] показуємо лише на MIUI та HyperOS. */
enum class HiddenOrigin(@param:StringRes val title: Int) {
    XIAOMI(R.string.hidden_origin_xiaomi),
    ANDROID(R.string.hidden_origin_android),
    CHIP(R.string.hidden_origin_chip)
}

/**
 * Екран системи: або точний компонент, або дія Android. Між версіями екрани з'являються, зникають і
 * змінюють призначення, тож кожен варіант має власні межі [minApi]..[maxApi].
 */
sealed interface HiddenTarget {
    val minApi: Int
    val maxApi: Int

    data class Component(
        val packageName: String, val className: String,
        override val minApi: Int = 0, override val maxApi: Int = Int.MAX_VALUE
    ) : HiddenTarget

    /** @param key пункт, до якого «Налаштування» прокрутять список і підсвітять його. */
    data class Action(
        val action: String, val key: String? = null,
        override val minApi: Int = 0, override val maxApi: Int = Int.MAX_VALUE
    ) : HiddenTarget
}

/** @param requiredProp властивість, без якої телефон цього не вміє: екран тоді є, але порожній. */
data class HiddenSetting(
    val id: String,
    val origin: HiddenOrigin,
    val category: HiddenCategory,
    @param:StringRes val title: Int,
    @param:StringRes val description: Int,
    val targets: List<HiddenTarget>,
    val requiredProp: String? = null
)

/** Сервісний код для набирача номера. */
data class ServiceCode(val code: String, val origin: HiddenOrigin, @param:StringRes val title: Int)

/**
 * Приховані екрани MIUI та HyperOS 1–4; екрани самого Android — в [AndroidSettingsCatalog]. Xiaomi перейменовує їх від версії до версії, тож для
 * одного пункту вказано кілька варіантів, від нового до старого, а наявність перевіряє
 * [HiddenSettingsResolver] на самому пристрої. Джерела — у docs/HIDDEN_SETTINGS.md.
 */
object HiddenSettingsCatalog {

    val settings: List<HiddenSetting> = listOf(
        HiddenSetting(
            "refresh_rate", HiddenOrigin.XIAOMI, HiddenCategory.DISPLAY, R.string.hidden_refresh_rate, R.string.hidden_refresh_rate_desc,
            listOf(
                HiddenTarget.Component("com.xiaomi.misettings", "com.xiaomi.misettings.display.RefreshRate.RefreshRateActivity"),
                HiddenTarget.Component("com.android.settings", "com.android.settings.display.ScreenFpsActivity")
            )
        ),
        HiddenSetting(
            "expert_color", HiddenOrigin.XIAOMI, HiddenCategory.DISPLAY, R.string.hidden_expert_color, R.string.hidden_expert_color_desc,
            listOf(
                HiddenTarget.Component("com.xiaomi.misettings", "com.xiaomi.misettings.display.ScreenExpertActivity")
            )
        ),
        HiddenSetting(
            "anti_flicker", HiddenOrigin.XIAOMI, HiddenCategory.DISPLAY, R.string.hidden_anti_flicker, R.string.hidden_anti_flicker_desc,
            listOf(
                HiddenTarget.Component("com.xiaomi.misettings", "com.xiaomi.misettings.display.AntiFlickerMode.AntiFlickerActivity")
            )
        ),
        HiddenSetting(
            "image_engine", HiddenOrigin.XIAOMI, HiddenCategory.DISPLAY, R.string.hidden_image_engine, R.string.hidden_image_engine_desc,
            listOf(
                HiddenTarget.Component("com.android.settings", "com.android.settings.display.ScreenEnhanceEngineActivity")
            )
        ),
        HiddenSetting(
            "memc", HiddenOrigin.XIAOMI, HiddenCategory.DISPLAY, R.string.hidden_memc, R.string.hidden_memc_desc,
            listOf(
                HiddenTarget.Component("com.android.settings", "com.android.settings.display.ScreenEnhanceEngineMemcActivity")
            )
        ),
        HiddenSetting(
            "sdr_to_hdr", HiddenOrigin.XIAOMI, HiddenCategory.DISPLAY, R.string.hidden_sdr_to_hdr, R.string.hidden_sdr_to_hdr_desc,
            listOf(
                HiddenTarget.Component("com.android.settings", "com.android.settings.display.ScreenEnhanceEngineS2hActivity")
            )
        ),
        HiddenSetting(
            "super_resolution", HiddenOrigin.XIAOMI, HiddenCategory.DISPLAY, R.string.hidden_super_resolution, R.string.hidden_super_resolution_desc,
            listOf(
                HiddenTarget.Component("com.android.settings", "com.android.settings.display.ScreenEnhanceEngineSrActivity")
            )
        ),
        HiddenSetting(
            "paper_mode", HiddenOrigin.XIAOMI, HiddenCategory.DISPLAY, R.string.hidden_paper_mode, R.string.hidden_paper_mode_desc,
            listOf(
                HiddenTarget.Component("com.android.settings", "com.android.settings.display.PaperProtectionActivity"),
                HiddenTarget.Component("com.android.settings", "com.android.settings.display.ClassicProtectionActivity")
            )
        ),
        HiddenSetting(
            "aod", HiddenOrigin.XIAOMI, HiddenCategory.DISPLAY, R.string.hidden_aod, R.string.hidden_aod_desc,
            listOf(
                HiddenTarget.Component("com.miui.aod", "com.miui.aod.settings.AodStyleCategoriesActivity")
            )
        ),
        HiddenSetting(
            "power_mode", HiddenOrigin.XIAOMI, HiddenCategory.PERFORMANCE, R.string.hidden_power_mode, R.string.hidden_power_mode_desc,
            listOf(
                HiddenTarget.Component("com.android.settings", "com.android.settings.fuelgauge.PowerModeSettings")
            )
        ),
        HiddenSetting(
            "game_turbo", HiddenOrigin.XIAOMI, HiddenCategory.PERFORMANCE, R.string.hidden_game_turbo, R.string.hidden_game_turbo_desc,
            listOf(
                HiddenTarget.Component("com.miui.securitycenter", "com.miui.gamebooster.ui.GameBoosterMainActivity")
            )
        ),
        HiddenSetting(
            "game_performance", HiddenOrigin.XIAOMI, HiddenCategory.PERFORMANCE, R.string.hidden_game_performance, R.string.hidden_game_performance_desc,
            listOf(
                HiddenTarget.Component("com.miui.securitycenter", "com.miui.gamebooster.ui.PerformanceTabActivity")
            )
        ),
        HiddenSetting(
            "game_settings", HiddenOrigin.XIAOMI, HiddenCategory.PERFORMANCE, R.string.hidden_game_settings, R.string.hidden_game_settings_desc,
            listOf(
                HiddenTarget.Component("com.miui.securitycenter", "com.miui.gamebooster.ui.SettingsActivity")
            )
        ),
        HiddenSetting(
            "charging_features", HiddenOrigin.XIAOMI, HiddenCategory.BATTERY, R.string.hidden_charging_features, R.string.hidden_charging_features_desc,
            listOf(
                HiddenTarget.Component("com.miui.securitycenter", "com.miui.powercenter.charge.ChargeFeatureActivity"),
                HiddenTarget.Component("com.miui.securitycenter", "com.miui.powercenter.fastCharge.FastChargeActivity")
            )
        ),
        HiddenSetting(
            "charge_protection", HiddenOrigin.XIAOMI, HiddenCategory.BATTERY, R.string.hidden_charge_protection, R.string.hidden_charge_protection_desc,
            listOf(
                HiddenTarget.Component("com.miui.securitycenter", "com.miui.powercenter.nightcharge.ChargerProtectActivity"),
                HiddenTarget.Component("com.miui.securitycenter", "com.miui.powercenter.nightcharge.NightChargeSettings")
            )
        ),
        HiddenSetting(
            "reverse_charge", HiddenOrigin.XIAOMI, HiddenCategory.BATTERY, R.string.hidden_reverse_charge, R.string.hidden_reverse_charge_desc,
            listOf(
                HiddenTarget.Component("com.miui.securitycenter", "com.miui.powercenter.wirelesscharge.WirelessReverseActivity")
            )
        ),
        HiddenSetting(
            "app_battery_saver", HiddenOrigin.XIAOMI, HiddenCategory.BATTERY, R.string.hidden_app_battery_saver, R.string.hidden_app_battery_saver_desc,
            listOf(
                HiddenTarget.Component("com.miui.powerkeeper", "com.miui.powerkeeper.ui.HiddenAppsContainerManagementActivity")
            )
        ),
        HiddenSetting(
            "smart_scenes", HiddenOrigin.XIAOMI, HiddenCategory.BATTERY, R.string.hidden_smart_scenes, R.string.hidden_smart_scenes_desc,
            listOf(
                HiddenTarget.Component("com.miui.powerkeeper", "com.miui.powerkeeper.ui.ScenarioPowerSavingActivity")
            )
        ),
        HiddenSetting(
            "ultra_saver", HiddenOrigin.XIAOMI, HiddenCategory.BATTERY, R.string.hidden_ultra_saver, R.string.hidden_ultra_saver_desc,
            listOf(
                HiddenTarget.Component("com.miui.securitycenter", "com.miui.superpower.SuperPowerSettings")
            )
        ),
        HiddenSetting(
            "scheduled_power", HiddenOrigin.XIAOMI, HiddenCategory.BATTERY, R.string.hidden_scheduled_power, R.string.hidden_scheduled_power_desc,
            listOf(
                HiddenTarget.Component("com.miui.securitycenter", "com.miui.powercenter.bootshutdown.PowerShutdownOnTime")
            )
        ),
        HiddenSetting(
            "battery_info", HiddenOrigin.XIAOMI, HiddenCategory.BATTERY, R.string.hidden_battery_info, R.string.hidden_battery_info_desc,
            listOf(
                HiddenTarget.Component("com.android.settings", "com.android.settings.BatteryInfo")
            )
        ),
        HiddenSetting(
            "agps", HiddenOrigin.XIAOMI, HiddenCategory.NETWORK, R.string.hidden_agps, R.string.hidden_agps_desc,
            listOf(
                HiddenTarget.Component("com.android.settings", "com.android.settings.AgpsSettings")
            )
        ),
        HiddenSetting(
            "firewall", HiddenOrigin.XIAOMI, HiddenCategory.NETWORK, R.string.hidden_firewall, R.string.hidden_firewall_desc,
            listOf(
                HiddenTarget.Component("com.miui.securitycenter", "com.miui.networkassistant.ui.activity.FirewallActivity")
            )
        ),
        HiddenSetting(
            "traffic", HiddenOrigin.XIAOMI, HiddenCategory.NETWORK, R.string.hidden_traffic, R.string.hidden_traffic_desc,
            listOf(
                HiddenTarget.Component("com.miui.securitycenter", "com.miui.networkassistant.ui.activity.TrafficSortedActivity")
            )
        ),
        HiddenSetting(
            "roaming", HiddenOrigin.XIAOMI, HiddenCategory.NETWORK, R.string.hidden_roaming, R.string.hidden_roaming_desc,
            listOf(
                HiddenTarget.Component("com.miui.securitycenter", "com.miui.networkassistant.ui.activity.InternationalRoamingSettingActivity")
            )
        ),
        HiddenSetting(
            "tethering", HiddenOrigin.XIAOMI, HiddenCategory.NETWORK, R.string.hidden_tethering, R.string.hidden_tethering_desc,
            listOf(
                HiddenTarget.Component("com.miui.securitycenter", "com.miui.networkassistant.ui.activity.TetheringStatsSettingActivity")
            )
        ),
        HiddenSetting(
            "autostart", HiddenOrigin.XIAOMI, HiddenCategory.PRIVACY, R.string.hidden_autostart, R.string.hidden_autostart_desc,
            listOf(
                HiddenTarget.Component("com.miui.securitycenter", "com.miui.permcenter.autostart.AutoStartManagementActivity")
            )
        ),
        HiddenSetting(
            "wake_path", HiddenOrigin.XIAOMI, HiddenCategory.PRIVACY, R.string.hidden_wake_path, R.string.hidden_wake_path_desc,
            listOf(
                HiddenTarget.Component("com.miui.securitycenter", "com.miui.permcenter.wakepath.WakePathManagerActivity")
            )
        ),
        HiddenSetting(
            "permissions", HiddenOrigin.XIAOMI, HiddenCategory.PRIVACY, R.string.hidden_permissions, R.string.hidden_permissions_desc,
            listOf(
                HiddenTarget.Component("com.miui.securitycenter", "com.miui.permcenter.permissions.AppPermissionsTabActivity")
            )
        ),
        HiddenSetting(
            "thumbnail_blur", HiddenOrigin.XIAOMI, HiddenCategory.PRIVACY, R.string.hidden_thumbnail_blur, R.string.hidden_thumbnail_blur_desc,
            listOf(
                HiddenTarget.Component("com.miui.securitycenter", "com.miui.permcenter.privacyblur.PrivacyThumbnailBlurSettings")
            )
        ),
        HiddenSetting(
            "invisible_mode", HiddenOrigin.XIAOMI, HiddenCategory.PRIVACY, R.string.hidden_invisible_mode, R.string.hidden_invisible_mode_desc,
            listOf(
                HiddenTarget.Component("com.miui.securitycenter", "com.miui.permcenter.settings.InvisibleModeActivity")
            )
        ),
        HiddenSetting(
            "secure_input", HiddenOrigin.XIAOMI, HiddenCategory.PRIVACY, R.string.hidden_secure_input, R.string.hidden_secure_input_desc,
            listOf(
                HiddenTarget.Component("com.miui.securitycenter", "com.miui.permcenter.settings.PrivacyInputModeActivity")
            )
        ),
        HiddenSetting(
            "virtual_id", HiddenOrigin.XIAOMI, HiddenCategory.PRIVACY, R.string.hidden_virtual_id, R.string.hidden_virtual_id_desc,
            listOf(
                HiddenTarget.Component("com.miui.securitycenter", "com.miui.idprovider.ui.OAIDSettingsActivity"),
                HiddenTarget.Component("com.miui.securitycenter", "com.miui.idprovider.ui.legacy.OAIDAppsActivity"),
                HiddenTarget.Component("com.miui.securitycenter", "com.miui.permcenter.permissions.OAIDAppsActivity")
            )
        ),
        HiddenSetting(
            "risk_detection", HiddenOrigin.XIAOMI, HiddenCategory.PRIVACY, R.string.hidden_risk_detection, R.string.hidden_risk_detection_desc,
            listOf(
                HiddenTarget.Component("com.miui.securitycenter", "com.miui.permcenter.detection.PrivacyRiskDetectionActivity")
            )
        ),
        HiddenSetting(
            "special_permissions", HiddenOrigin.XIAOMI, HiddenCategory.PRIVACY, R.string.hidden_special_permissions, R.string.hidden_special_permissions_desc,
            listOf(
                HiddenTarget.Component("com.miui.securitycenter", "com.miui.permcenter.privacymanager.SpecialPermissionInterceptActivity")
            )
        ),
        HiddenSetting(
            "ad_services", HiddenOrigin.XIAOMI, HiddenCategory.PRIVACY, R.string.hidden_ad_services, R.string.hidden_ad_services_desc,
            listOf(
                HiddenTarget.Component("com.android.settings", "com.android.settings.ad.AdServiceSettings")
            )
        ),
        HiddenSetting(
            "system_ads", HiddenOrigin.XIAOMI, HiddenCategory.PRIVACY, R.string.hidden_system_ads, R.string.hidden_system_ads_desc,
            listOf(
                HiddenTarget.Component("com.xiaomi.account", "com.xiaomi.account.settings.SystemAdActivity")
            )
        ),
        HiddenSetting(
            "shutdown_password", HiddenOrigin.XIAOMI, HiddenCategory.PRIVACY, R.string.hidden_shutdown_password, R.string.hidden_shutdown_password_desc,
            listOf(
                HiddenTarget.Component("com.miui.securitycenter", "com.miui.permcenter.shutdown.ShutDownPasswordActivity"),
                HiddenTarget.Component("com.miui.securitycenter", "com.miui.permcenter.settings.ShutDownPasswordActivity")
            )
        ),
        HiddenSetting(
            "sidebar", HiddenOrigin.XIAOMI, HiddenCategory.SYSTEM, R.string.hidden_sidebar, R.string.hidden_sidebar_desc,
            listOf(
                HiddenTarget.Component("com.miui.securitycenter", "com.miui.dock.settings.DockSettingsActivity")
            )
        ),
        HiddenSetting(
            "bubbles", HiddenOrigin.XIAOMI, HiddenCategory.SYSTEM, R.string.hidden_bubbles, R.string.hidden_bubbles_desc,
            listOf(
                HiddenTarget.Component("com.miui.securitycenter", "com.miui.bubbles.settings.BubbleSettingsActivity")
            )
        ),
        HiddenSetting(
            "floating_notifications", HiddenOrigin.XIAOMI, HiddenCategory.SYSTEM, R.string.hidden_floating_notifications, R.string.hidden_floating_notifications_desc,
            listOf(
                HiddenTarget.Component("com.miui.notification", "miui.notification.management.activity.FloatNotificationsActivity")
            )
        ),
        HiddenSetting(
            "focus_notifications", HiddenOrigin.XIAOMI, HiddenCategory.SYSTEM, R.string.hidden_focus_notifications, R.string.hidden_focus_notifications_desc,
            listOf(
                HiddenTarget.Component("com.miui.notification", "miui.notification.management.activity.FocusNotificationsActivity")
            )
        ),
        HiddenSetting(
            "tasks", HiddenOrigin.XIAOMI, HiddenCategory.SYSTEM, R.string.hidden_tasks, R.string.hidden_tasks_desc,
            listOf(
                HiddenTarget.Component("com.miui.securitycenter", "com.miui.autotask.activity.TaskManagerActivity"),
                HiddenTarget.Component("com.miui.securitycenter", "com.miui.powercenter.autotask.AutoTaskManageActivity")
            )
        ),
        HiddenSetting(
            "gms_core", HiddenOrigin.XIAOMI, HiddenCategory.SYSTEM, R.string.hidden_gms_core, R.string.hidden_gms_core_desc,
            listOf(
                HiddenTarget.Component("com.miui.securitycenter", "com.miui.googlebase.ui.GmsCoreSettings")
            )
        ),
        HiddenSetting(
            "car_sickness", HiddenOrigin.XIAOMI, HiddenCategory.SYSTEM, R.string.hidden_car_sickness, R.string.hidden_car_sickness_desc,
            listOf(
                HiddenTarget.Component("com.miui.securitycenter", "com.miui.carsickness.ui.CarSicknessReliefSettingsActivity")
            )
        ),
        HiddenSetting(
            "dual_apps", HiddenOrigin.XIAOMI, HiddenCategory.SYSTEM, R.string.hidden_dual_apps, R.string.hidden_dual_apps_desc,
            listOf(
                HiddenTarget.Component("com.miui.securitycore", "com.miui.xspace.ui.activity.XSpaceSettingActivity")
            )
        ),
        HiddenSetting(
            "second_space", HiddenOrigin.XIAOMI, HiddenCategory.SYSTEM, R.string.hidden_second_space, R.string.hidden_second_space_desc,
            listOf(
                HiddenTarget.Component("com.miui.securitycore", "com.miui.securityspace.ui.activity.PrivateSpaceMainActivity")
            )
        ),
        HiddenSetting(
            "cit", HiddenOrigin.XIAOMI, HiddenCategory.DIAGNOSTICS, R.string.hidden_cit, R.string.hidden_cit_desc,
            listOf(
                HiddenTarget.Component("com.miui.cit", "com.miui.cit.CitLauncherActivity"),
                HiddenTarget.Component("com.miui.cit", "com.miui.cit.home.HomeActivity")
            )
        ),
        HiddenSetting(
            "speaker_cleaner", HiddenOrigin.XIAOMI, HiddenCategory.DIAGNOSTICS, R.string.hidden_speaker_cleaner, R.string.hidden_speaker_cleaner_desc,
            listOf(
                HiddenTarget.Component("com.android.settings", "com.android.settings.Settings\$SpeakerSettingsActivity")
            )
        ),
        HiddenSetting(
            "mtk_engineer", HiddenOrigin.CHIP, HiddenCategory.DIAGNOSTICS, R.string.hidden_mtk_engineer, R.string.hidden_mtk_engineer_desc,
            listOf(
                HiddenTarget.Component("com.mediatek.engineermode", "com.mediatek.engineermode.EngineerMode")
            )
        ),
        HiddenSetting(
            "modem_test", HiddenOrigin.XIAOMI, HiddenCategory.DIAGNOSTICS, R.string.hidden_modem_test, R.string.hidden_modem_test_desc,
            listOf(
                HiddenTarget.Component("com.xiaomi.mtb", "com.xiaomi.mtb.activity.ModemTestBoxMainActivity")
            )
        )
    ) + AndroidSettingsCatalog.settings

    /** Лише довідкові коди: скидання та коди, що змінюють прошивку, навмисно не додано. */
    val codes: List<ServiceCode> = listOf(
        ServiceCode("*#*#4636#*#*", HiddenOrigin.ANDROID, R.string.hidden_code_4636),
        ServiceCode("*#06#", HiddenOrigin.ANDROID, R.string.hidden_code_06),
        ServiceCode("*#*#225#*#*", HiddenOrigin.ANDROID, R.string.hidden_code_225),
        ServiceCode("*#*#426#*#*", HiddenOrigin.ANDROID, R.string.hidden_code_426),
        ServiceCode("*#*#6484#*#*", HiddenOrigin.XIAOMI, R.string.hidden_code_6484),
        ServiceCode("*#*#6485#*#*", HiddenOrigin.XIAOMI, R.string.hidden_code_6485),
        ServiceCode("*#*#86583#*#*", HiddenOrigin.XIAOMI, R.string.hidden_code_86583),
        ServiceCode("*#*#869434#*#*", HiddenOrigin.XIAOMI, R.string.hidden_code_869434),
        ServiceCode("*#*#726633#*#*", HiddenOrigin.XIAOMI, R.string.hidden_code_726633),
        ServiceCode("*#*#284#*#*", HiddenOrigin.XIAOMI, R.string.hidden_code_284)
    )
}
