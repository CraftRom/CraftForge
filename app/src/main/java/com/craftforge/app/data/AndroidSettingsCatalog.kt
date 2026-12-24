package com.craftforge.app.data

import com.craftforge.app.R

/**
 * Екрани самого Android, які є і на Pixel, і на оболонках виробників. Межі версій узято з маніфестів
 * AOSP від Android 12 до 17; чи лишив екран виробник телефона, перевіряє [HiddenSettingsResolver].
 */
object AndroidSettingsCatalog {

    val settings: List<HiddenSetting> = listOf(
        android(
            "extra_dim", HiddenCategory.DISPLAY, R.string.hidden_extra_dim, R.string.hidden_extra_dim_desc,
            HiddenTarget.Component("com.android.settings", "com.android.settings.Settings\$ReduceBrightColorsSettingsActivity"),
            HiddenTarget.Action("android.settings.REDUCE_BRIGHT_COLORS_SETTINGS")
        ),
        android(
            "night_light", HiddenCategory.DISPLAY, R.string.hidden_night_light, R.string.hidden_night_light_desc,
            HiddenTarget.Action("android.settings.NIGHT_DISPLAY_SETTINGS")
        ),
        android(
            "dark_theme", HiddenCategory.DISPLAY, R.string.hidden_dark_theme, R.string.hidden_dark_theme_desc,
            HiddenTarget.Action("android.settings.DARK_THEME_SETTINGS")
        ),
        android(
            "color_mode", HiddenCategory.DISPLAY, R.string.hidden_color_mode, R.string.hidden_color_mode_desc,
            HiddenTarget.Action("android.settings.COLOR_MODE_SETTINGS", minApi = 36)
        ),
        android(
            "adaptive_brightness", HiddenCategory.DISPLAY, R.string.hidden_adaptive_brightness, R.string.hidden_adaptive_brightness_desc,
            HiddenTarget.Action("android.settings.ADAPTIVE_BRIGHTNESS_SETTINGS", minApi = 33)
        ),
        android(
            "color_correction", HiddenCategory.DISPLAY, R.string.hidden_color_correction, R.string.hidden_color_correction_desc,
            HiddenTarget.Action("com.android.settings.ACCESSIBILITY_COLOR_SPACE_SETTINGS")
        ),
        android(
            "color_motion", HiddenCategory.DISPLAY, R.string.hidden_color_motion, R.string.hidden_color_motion_desc,
            HiddenTarget.Action("android.settings.ACCESSIBILITY_COLOR_MOTION_SETTINGS", minApi = 34)
        ),
        android(
            "animation_scale", HiddenCategory.DISPLAY, R.string.hidden_animation_scale, R.string.hidden_animation_scale_desc,
            HiddenTarget.Action("android.settings.APPLICATION_DEVELOPMENT_SETTINGS", key = "window_animation_scale")
        ),
        android(
            "refresh_overlay", HiddenCategory.DISPLAY, R.string.hidden_refresh_overlay, R.string.hidden_refresh_overlay_desc,
            HiddenTarget.Action("android.settings.APPLICATION_DEVELOPMENT_SETTINGS", key = "show_refresh_rate")
        ),
        android(
            "auto_rotate", HiddenCategory.DISPLAY, R.string.hidden_auto_rotate, R.string.hidden_auto_rotate_desc,
            HiddenTarget.Action("android.settings.AUTO_ROTATE_SETTINGS")
        ),
        android(
            "aspect_ratio", HiddenCategory.DISPLAY, R.string.hidden_aspect_ratio, R.string.hidden_aspect_ratio_desc,
            HiddenTarget.Action("android.settings.MANAGE_USER_ASPECT_RATIO_SETTINGS", minApi = 34)
        ),
        android(
            "text_reading", HiddenCategory.DISPLAY, R.string.hidden_text_reading, R.string.hidden_text_reading_desc,
            HiddenTarget.Action("android.settings.TEXT_READING_SETTINGS", minApi = 34)
        ),
        android(
            "screen_saver", HiddenCategory.DISPLAY, R.string.hidden_screen_saver, R.string.hidden_screen_saver_desc,
            HiddenTarget.Component("com.android.settings", "com.android.settings.Settings\$DreamSettingsActivity"),
            HiddenTarget.Action("android.settings.DREAM_SETTINGS")
        ),
        android(
            "memory_info", HiddenCategory.PERFORMANCE, R.string.hidden_memory_info, R.string.hidden_memory_info_desc,
            HiddenTarget.Component("com.android.settings", "com.android.settings.Settings\$RunningServicesActivity")
        ),
        android(
            "app_memory", HiddenCategory.PERFORMANCE, R.string.hidden_app_memory, R.string.hidden_app_memory_desc,
            HiddenTarget.Action("android.settings.APP_MEMORY_USAGE")
        ),
        android(
            "process_limit", HiddenCategory.PERFORMANCE, R.string.hidden_process_limit, R.string.hidden_process_limit_desc,
            HiddenTarget.Action("android.settings.APPLICATION_DEVELOPMENT_SETTINGS", key = "app_process_limit")
        ),
        android(
            "app_freezer", HiddenCategory.PERFORMANCE, R.string.hidden_app_freezer, R.string.hidden_app_freezer_desc,
            HiddenTarget.Action("android.settings.APPLICATION_DEVELOPMENT_SETTINGS", key = "cached_apps_freezer")
        ),
        android(
            "standby_apps", HiddenCategory.PERFORMANCE, R.string.hidden_standby_apps, R.string.hidden_standby_apps_desc,
            HiddenTarget.Action("android.settings.APPLICATION_DEVELOPMENT_SETTINGS", key = "inactive_apps")
        ),
        android(
            "long_tasks", HiddenCategory.PERFORMANCE, R.string.hidden_long_tasks, R.string.hidden_long_tasks_desc,
            HiddenTarget.Action("android.settings.MANAGE_APP_LONG_RUNNING_JOBS", minApi = 34)
        ),
        android(
            "adaptive_battery", HiddenCategory.BATTERY, R.string.hidden_adaptive_battery, R.string.hidden_adaptive_battery_desc,
            HiddenTarget.Action("android.intent.action.POWER_USAGE_SUMMARY", key = "smart_battery_manager")
        ),
        android(
            "battery_usage", HiddenCategory.BATTERY, R.string.hidden_battery_usage, R.string.hidden_battery_usage_desc,
            HiddenTarget.Action("com.android.settings.battery.action.POWER_USAGE_ADVANCED", minApi = 35)
        ),
        android(
            "saver_schedule", HiddenCategory.BATTERY, R.string.hidden_saver_schedule, R.string.hidden_saver_schedule_desc,
            HiddenTarget.Action("com.android.settings.BATTERY_SAVER_SCHEDULE_SETTINGS")
        ),
        android(
            "doze_list", HiddenCategory.BATTERY, R.string.hidden_doze_list, R.string.hidden_doze_list_desc,
            HiddenTarget.Action("android.settings.IGNORE_BATTERY_OPTIMIZATION_SETTINGS")
        ),
        android(
            "exact_alarms", HiddenCategory.BATTERY, R.string.hidden_exact_alarms, R.string.hidden_exact_alarms_desc,
            HiddenTarget.Action("android.settings.REQUEST_SCHEDULE_EXACT_ALARM")
        ),
        android(
            "turn_screen_on", HiddenCategory.BATTERY, R.string.hidden_turn_screen_on, R.string.hidden_turn_screen_on_desc,
            HiddenTarget.Action("android.settings.TURN_SCREEN_ON_SETTINGS", minApi = 33)
        ),
        android(
            "radio_info", HiddenCategory.NETWORK, R.string.hidden_radio_info, R.string.hidden_radio_info_desc,
            HiddenTarget.Component("com.android.phone", "com.android.phone.settings.RadioInfo"),
            HiddenTarget.Component("com.android.phone", "com.android.phone.settings.hiddenmenu.PhoneInformationV2", minApi = 36),
            HiddenTarget.Component("com.android.settings", "com.android.settings.RadioInfo"),
            HiddenTarget.Component("com.android.settings", "com.android.settings.Settings\$TestingSettingsActivity")
        ),
        android(
            "band_mode", HiddenCategory.NETWORK, R.string.hidden_band_mode, R.string.hidden_band_mode_desc,
            HiddenTarget.Component("com.android.settings", "com.android.settings.MiuiBandMode"),
            HiddenTarget.Component("com.android.phone", "com.android.phone.settings.BandMode", maxApi = 33)
        ),
        android(
            "private_dns", HiddenCategory.NETWORK, R.string.hidden_private_dns, R.string.hidden_private_dns_desc,
            HiddenTarget.Action("android.settings.WIRELESS_SETTINGS", key = "private_dns_settings")
        ),
        android(
            "adaptive_connectivity", HiddenCategory.NETWORK, R.string.hidden_adaptive_connectivity, R.string.hidden_adaptive_connectivity_desc,
            HiddenTarget.Component("com.android.settings", "com.android.settings.Settings\$AdaptiveConnectivitySettingsActivity", minApi = 36)
        ),
        android(
            "cellular_security", HiddenCategory.NETWORK, R.string.hidden_cellular_security, R.string.hidden_cellular_security_desc,
            HiddenTarget.Action("android.settings.CELLULAR_NETWORK_SECURITY", minApi = 35)
        ),
        android(
            "apn", HiddenCategory.NETWORK, R.string.hidden_apn, R.string.hidden_apn_desc,
            HiddenTarget.Action("android.settings.APN_SETTINGS")
        ),
        android(
            "data_saver", HiddenCategory.NETWORK, R.string.hidden_data_saver, R.string.hidden_data_saver_desc,
            HiddenTarget.Action("android.settings.DATA_SAVER_SETTINGS")
        ),
        android(
            "wifi_status", HiddenCategory.NETWORK, R.string.hidden_wifi_status, R.string.hidden_wifi_status_desc,
            HiddenTarget.Component("com.android.settings", "com.android.settings.wifi.WifiStatusTest")
        ),
        android(
            "saved_networks", HiddenCategory.NETWORK, R.string.hidden_saved_networks, R.string.hidden_saved_networks_desc,
            HiddenTarget.Action("android.settings.WIFI_SAVED_NETWORK_SETTINGS")
        ),
        android(
            "scanning", HiddenCategory.NETWORK, R.string.hidden_scanning, R.string.hidden_scanning_desc,
            HiddenTarget.Action("android.settings.LOCATION_SCANNING_SETTINGS")
        ),
        android(
            "privacy", HiddenCategory.PRIVACY, R.string.hidden_privacy, R.string.hidden_privacy_desc,
            HiddenTarget.Action("android.settings.PRIVACY_SETTINGS")
        ),
        android(
            "special_access", HiddenCategory.PRIVACY, R.string.hidden_special_access, R.string.hidden_special_access_desc,
            HiddenTarget.Action("android.settings.SPECIAL_ACCESS_SETTINGS", minApi = 36)
        ),
        android(
            "usage_access", HiddenCategory.PRIVACY, R.string.hidden_usage_access, R.string.hidden_usage_access_desc,
            HiddenTarget.Action("android.settings.USAGE_ACCESS_SETTINGS")
        ),
        android(
            "all_files", HiddenCategory.PRIVACY, R.string.hidden_all_files, R.string.hidden_all_files_desc,
            HiddenTarget.Action("android.settings.MANAGE_ALL_FILES_ACCESS_PERMISSION")
        ),
        android(
            "unknown_sources", HiddenCategory.PRIVACY, R.string.hidden_unknown_sources, R.string.hidden_unknown_sources_desc,
            HiddenTarget.Action("android.settings.MANAGE_UNKNOWN_APP_SOURCES")
        ),
        android(
            "overlay", HiddenCategory.PRIVACY, R.string.hidden_overlay, R.string.hidden_overlay_desc,
            HiddenTarget.Action("android.settings.action.MANAGE_OVERLAY_PERMISSION")
        ),
        android(
            "write_settings", HiddenCategory.PRIVACY, R.string.hidden_write_settings, R.string.hidden_write_settings_desc,
            HiddenTarget.Action("android.settings.action.MANAGE_WRITE_SETTINGS")
        ),
        android(
            "notification_access", HiddenCategory.PRIVACY, R.string.hidden_notification_access, R.string.hidden_notification_access_desc,
            HiddenTarget.Action("android.settings.ACTION_NOTIFICATION_LISTENER_SETTINGS")
        ),
        android(
            "device_admin", HiddenCategory.PRIVACY, R.string.hidden_device_admin, R.string.hidden_device_admin_desc,
            HiddenTarget.Component("com.android.settings", "com.android.settings.Settings\$DeviceAdminSettingsActivity")
        ),
        android(
            "premium_sms", HiddenCategory.PRIVACY, R.string.hidden_premium_sms, R.string.hidden_premium_sms_desc,
            HiddenTarget.Component("com.android.settings", "com.android.settings.Settings\$PremiumSmsAccessActivity")
        ),
        android(
            "certificates", HiddenCategory.PRIVACY, R.string.hidden_certificates, R.string.hidden_certificates_desc,
            HiddenTarget.Action("com.android.settings.TRUSTED_CREDENTIALS")
        ),
        android(
            "memory_protection", HiddenCategory.PRIVACY, R.string.hidden_memory_protection, R.string.hidden_memory_protection_desc,
            HiddenTarget.Action("android.settings.ADVANCED_MEMORY_PROTECTION_SETTINGS", minApi = 34),
            requiredProp = "ro.arm64.memtag.bootctl_settings_toggle"
        ),
        android(
            "notification_history", HiddenCategory.SYSTEM, R.string.hidden_notification_history, R.string.hidden_notification_history_desc,
            HiddenTarget.Action("android.settings.NOTIFICATION_HISTORY")
        ),
        android(
            "notification_log", HiddenCategory.SYSTEM, R.string.hidden_notification_log, R.string.hidden_notification_log_desc,
            HiddenTarget.Component("com.android.settings", "com.android.settings.Settings\$NotificationStationActivity")
        ),
        android(
            "notifications", HiddenCategory.SYSTEM, R.string.hidden_notifications, R.string.hidden_notifications_desc,
            HiddenTarget.Action("android.settings.NOTIFICATION_SETTINGS")
        ),
        android(
            "app_notifications", HiddenCategory.SYSTEM, R.string.hidden_app_notifications, R.string.hidden_app_notifications_desc,
            HiddenTarget.Action("android.settings.ALL_APPS_NOTIFICATION_SETTINGS")
        ),
        android(
            "conversations", HiddenCategory.SYSTEM, R.string.hidden_conversations, R.string.hidden_conversations_desc,
            HiddenTarget.Action("android.settings.CONVERSATION_SETTINGS")
        ),
        android(
            "notification_bubbles", HiddenCategory.SYSTEM, R.string.hidden_notification_bubbles, R.string.hidden_notification_bubbles_desc,
            HiddenTarget.Action("android.settings.NOTIFICATION_BUBBLE_SETTINGS", minApi = 36)
        ),
        android(
            "notification_bundles", HiddenCategory.SYSTEM, R.string.hidden_notification_bundles, R.string.hidden_notification_bundles_desc,
            HiddenTarget.Action("android.settings.NOTIFICATION_BUNDLES", minApi = 36)
        ),
        android(
            "modes", HiddenCategory.SYSTEM, R.string.hidden_modes, R.string.hidden_modes_desc,
            HiddenTarget.Action("android.settings.ZEN_MODE_SETTINGS")
        ),
        android(
            "navigation", HiddenCategory.SYSTEM, R.string.hidden_navigation, R.string.hidden_navigation_desc,
            HiddenTarget.Action("com.android.settings.NAVIGATION_MODE_SETTINGS", minApi = 34),
            HiddenTarget.Action("com.android.settings.GESTURE_NAVIGATION_SETTINGS")
        ),
        android(
            "one_handed", HiddenCategory.SYSTEM, R.string.hidden_one_handed, R.string.hidden_one_handed_desc,
            HiddenTarget.Action("android.settings.action.ONE_HANDED_SETTINGS", minApi = 33),
            requiredProp = "ro.support_one_handed_mode"
        ),
        android(
            "double_tap_power", HiddenCategory.SYSTEM, R.string.hidden_double_tap_power, R.string.hidden_double_tap_power_desc,
            HiddenTarget.Action("android.settings.action.DOUBLE_TAP_POWER_SETTINGS", minApi = 36)
        ),
        android(
            "power_menu", HiddenCategory.SYSTEM, R.string.hidden_power_menu, R.string.hidden_power_menu_desc,
            HiddenTarget.Action("android.settings.ACTION_POWER_MENU_SETTINGS")
        ),
        android(
            "app_links", HiddenCategory.SYSTEM, R.string.hidden_app_links, R.string.hidden_app_links_desc,
            HiddenTarget.Action("android.settings.MANAGE_DOMAIN_URLS")
        ),
        android(
            "cloned_apps", HiddenCategory.SYSTEM, R.string.hidden_cloned_apps, R.string.hidden_cloned_apps_desc,
            HiddenTarget.Action("android.settings.MANAGE_CLONED_APPS_SETTINGS", minApi = 34)
        ),
        android(
            "accessibility", HiddenCategory.SYSTEM, R.string.hidden_accessibility, R.string.hidden_accessibility_desc,
            HiddenTarget.Action("android.settings.ACCESSIBILITY_SETTINGS")
        ),
        android(
            "flash_notifications", HiddenCategory.SYSTEM, R.string.hidden_flash_notifications, R.string.hidden_flash_notifications_desc,
            HiddenTarget.Action("android.settings.FLASH_NOTIFICATIONS_SETTINGS", minApi = 36)
        ),
        android(
            "tts", HiddenCategory.SYSTEM, R.string.hidden_tts, R.string.hidden_tts_desc,
            HiddenTarget.Action("com.android.settings.TTS_SETTINGS")
        ),
        android(
            "regional", HiddenCategory.SYSTEM, R.string.hidden_regional, R.string.hidden_regional_desc,
            HiddenTarget.Action("android.settings.REGIONAL_PREFERENCES_SETTINGS", minApi = 34)
        ),
        android(
            "users", HiddenCategory.SYSTEM, R.string.hidden_users, R.string.hidden_users_desc,
            HiddenTarget.Component("com.android.settings", "com.android.settings.Settings\$UserSettingsActivity"),
            HiddenTarget.Action("android.settings.USER_SETTINGS")
        ),
        android(
            "developer", HiddenCategory.DIAGNOSTICS, R.string.hidden_developer, R.string.hidden_developer_desc,
            HiddenTarget.Action("android.settings.APPLICATION_DEVELOPMENT_SETTINGS")
        ),
        android(
            "webview", HiddenCategory.DIAGNOSTICS, R.string.hidden_webview, R.string.hidden_webview_desc,
            HiddenTarget.Action("android.settings.WEBVIEW_SETTINGS")
        ),
        android(
            "demo_mode", HiddenCategory.DIAGNOSTICS, R.string.hidden_demo_mode, R.string.hidden_demo_mode_desc,
            HiddenTarget.Action("android.settings.APPLICATION_DEVELOPMENT_SETTINGS", key = "demo_mode")
        ),
        android(
            "usage_stats", HiddenCategory.DIAGNOSTICS, R.string.hidden_usage_stats, R.string.hidden_usage_stats_desc,
            HiddenTarget.Component("com.android.settings", "com.android.settings.UsageStatsActivity")
        )
    )

    private fun android(id: String, category: HiddenCategory, title: Int, description: Int, vararg targets: HiddenTarget, requiredProp: String? = null) =
        HiddenSetting(id, HiddenOrigin.ANDROID, category, title, description, targets.toList(), requiredProp)
}
