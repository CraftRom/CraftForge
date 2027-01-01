# Приховані налаштування

Перелік екранів, які CraftForge шукає в розділі «Приховані налаштування»: спершу MIUI та HyperOS, далі —
[сам Android](#екрани-android). Xiaomi своїх екранів не документує й змінює від версії до версії,
тому застосунок не покладається на номер прошивки: він перевіряє кожен екран на самому пристрої.

- **Без root** потрапляє екран, який система дозволяє відкрити іншим застосункам (`exported`, без закритого дозволу).
- **Лише з root** потрапляє екран, який у цій прошивці є, але закритий. Він запускається через `am start` від root.
- Якщо екрана в прошивці немає, його не показано. Той самий пункт на різних версіях може бути в різних розділах.

Стовпець «Де помічено» показує, у якій версії екран згадує джерело. Це не гарантія, що він є в кожній збірці.
**На реальних пристроях перелік ще майже не перевірено.**

Що показувати, вирішують три умови:

1. **Прошивка.** Екрани Xiaomi видно лише на MIUI та HyperOS. Їх впізнають за `ro.miui.ui.version.name`, `ro.mi.os.version.*`,
   а якщо жодної оболонки не впізнано — за системними `com.miui.securitycenter` і `com.miui.securitycore`. Телефон Xiaomi з LineageOS
   чи іншою кастомною прошивкою до них не належить.
2. **Версія Android.** Кожен варіант екрана має межі `minApi` і `maxApi`.
3. **Сам пристрій.** `PackageManager` має знайти екран у системному застосунку.

## Екран

| Налаштування | Компонент (від нового до старого) | Де помічено |
|---|---|---|
| Частота оновлення екрана | `com.xiaomi.misettings/com.xiaomi.misettings.display.RefreshRate.RefreshRateActivity`<br>`com.android.settings/com.android.settings.display.ScreenFpsActivity` | HyperOS 1–4 (Hyper120) |
| Розширене керування кольором | `com.xiaomi.misettings/com.xiaomi.misettings.display.ScreenExpertActivity` | MIUI 13+ / HyperOS (Coolapk) |
| Режим без мерехтіння | `com.xiaomi.misettings/com.xiaomi.misettings.display.AntiFlickerMode.AntiFlickerActivity` | MIUI 12–12.5, HyperOS |
| ШІ-рушій зображення | `com.android.settings/com.android.settings.display.ScreenEnhanceEngineActivity` | MIUI 12.5, HyperOS |
| Плавність відео (MEMC) | `com.android.settings/com.android.settings.display.ScreenEnhanceEngineMemcActivity` | MIUI 12.5, HyperOS |
| SDR у HDR | `com.android.settings/com.android.settings.display.ScreenEnhanceEngineS2hActivity` | MIUI 12.5, HyperOS |
| Суперроздільність | `com.android.settings/com.android.settings.display.ScreenEnhanceEngineSrActivity` | MIUI 12.5, HyperOS |
| Режим читання «Папір» | `com.android.settings/com.android.settings.display.PaperProtectionActivity`<br>`com.android.settings/com.android.settings.display.ClassicProtectionActivity` | MIUI 12–12.5 |
| Стилі Always-on display | `com.miui.aod/com.miui.aod.settings.AodStyleCategoriesActivity` | MIUI 12–12.5 |

## Продуктивність

| Налаштування | Компонент (від нового до старого) | Де помічено |
|---|---|---|
| Режим продуктивності | `com.android.settings/com.android.settings.fuelgauge.PowerModeSettings` | MIUI 12–12.5, HyperOS |
| Game Turbo | `com.miui.securitycenter/com.miui.gamebooster.ui.GameBoosterMainActivity` | MIUI 12 – HyperOS 4 |
| Продуктивність Game Turbo | `com.miui.securitycenter/com.miui.gamebooster.ui.PerformanceTabActivity` | HyperOS 4 |
| Загальні налаштування Game Turbo | `com.miui.securitycenter/com.miui.gamebooster.ui.SettingsActivity` | HyperOS 4 |

## Батарея

| Налаштування | Компонент (від нового до старого) | Де помічено |
|---|---|---|
| Функції заряджання | `com.miui.securitycenter/com.miui.powercenter.charge.ChargeFeatureActivity`<br>`com.miui.securitycenter/com.miui.powercenter.fastCharge.FastChargeActivity` | HyperOS 4; MIUI 13 |
| Захист батареї | `com.miui.securitycenter/com.miui.powercenter.nightcharge.ChargerProtectActivity`<br>`com.miui.securitycenter/com.miui.powercenter.nightcharge.NightChargeSettings` | HyperOS 4; MIUI 12.5 |
| Зворотне бездротове заряджання | `com.miui.securitycenter/com.miui.powercenter.wirelesscharge.WirelessReverseActivity` | MIUI 12–13 |
| Економія батареї для застосунків | `com.miui.powerkeeper/com.miui.powerkeeper.ui.HiddenAppsContainerManagementActivity` | MIUI 12+, HyperOS |
| Розумні сценарії економії | `com.miui.powerkeeper/com.miui.powerkeeper.ui.ScenarioPowerSavingActivity` | MIUI 12–12.5 |
| Ультраекономія | `com.miui.securitycenter/com.miui.superpower.SuperPowerSettings` | MIUI 12 – HyperOS 4 |
| Увімкнення за розкладом | `com.miui.securitycenter/com.miui.powercenter.bootshutdown.PowerShutdownOnTime` | MIUI 12 – HyperOS 4 |
| Відомості про батарею | `com.android.settings/com.android.settings.BatteryInfo` | MIUI 12–12.5 |

## Мережа

| Налаштування | Компонент (від нового до старого) | Де помічено |
|---|---|---|
| A-GPS | `com.android.settings/com.android.settings.AgpsSettings` | MIUI 12–12.5 |
| Доступ застосунків до мережі | `com.miui.securitycenter/com.miui.networkassistant.ui.activity.FirewallActivity` | MIUI 12 – HyperOS 4 |
| Рейтинг трафіку | `com.miui.securitycenter/com.miui.networkassistant.ui.activity.TrafficSortedActivity` | MIUI 12 – HyperOS 4 |
| Міжнародний роумінг | `com.miui.securitycenter/com.miui.networkassistant.ui.activity.InternationalRoamingSettingActivity` | MIUI 12 – HyperOS 4 |
| Ліміт точки доступу | `com.miui.securitycenter/com.miui.networkassistant.ui.activity.TetheringStatsSettingActivity` | MIUI 12 – HyperOS 4 |

## Приватність і безпека

| Налаштування | Компонент (від нового до старого) | Де помічено |
|---|---|---|
| Автозапуск | `com.miui.securitycenter/com.miui.permcenter.autostart.AutoStartManagementActivity` | MIUI 12 – HyperOS 4 |
| Запуск застосунків один одним | `com.miui.securitycenter/com.miui.permcenter.wakepath.WakePathManagerActivity` | HyperOS 4 |
| Дозволи MIUI | `com.miui.securitycenter/com.miui.permcenter.permissions.AppPermissionsTabActivity` | MIUI 12 – HyperOS 4 |
| Розмиття в недавніх | `com.miui.securitycenter/com.miui.permcenter.privacyblur.PrivacyThumbnailBlurSettings` | MIUI 13 – HyperOS 4 |
| Режим «Інкогніто» | `com.miui.securitycenter/com.miui.permcenter.settings.InvisibleModeActivity` | MIUI 12.5 – HyperOS 4 |
| Захищена клавіатура | `com.miui.securitycenter/com.miui.permcenter.settings.PrivacyInputModeActivity` | MIUI 13 – HyperOS 4 |
| Віртуальний ID (OAID) | `com.miui.securitycenter/com.miui.idprovider.ui.OAIDSettingsActivity`<br>`com.miui.securitycenter/com.miui.idprovider.ui.legacy.OAIDAppsActivity`<br>`com.miui.securitycenter/com.miui.permcenter.permissions.OAIDAppsActivity` | MIUI 12+ – HyperOS 4 |
| Перевірка приватності | `com.miui.securitycenter/com.miui.permcenter.detection.PrivacyRiskDetectionActivity` | MIUI 13 – HyperOS 4 |
| Авторизація та відкликання | `com.miui.securitycenter/com.miui.permcenter.privacymanager.SpecialPermissionInterceptActivity` | HyperOS (Hyper120) |
| Рекламні служби | `com.android.settings/com.android.settings.ad.AdServiceSettings` | HyperOS 1–4 |
| Реклама в системних застосунках | `com.xiaomi.account/com.xiaomi.account.settings.SystemAdActivity` | HyperOS 4 |
| Пароль для вимкнення | `com.miui.securitycenter/com.miui.permcenter.shutdown.ShutDownPasswordActivity`<br>`com.miui.securitycenter/com.miui.permcenter.settings.ShutDownPasswordActivity` | MIUI 12.5; HyperOS 4 |

## Система

| Налаштування | Компонент (від нового до старого) | Де помічено |
|---|---|---|
| Бічна панель | `com.miui.securitycenter/com.miui.dock.settings.DockSettingsActivity` | MIUI 12.5 – HyperOS 4 |
| Спливні бульбашки | `com.miui.securitycenter/com.miui.bubbles.settings.BubbleSettingsActivity` | MIUI 13 – HyperOS 4 |
| Плаваючі сповіщення | `com.miui.notification/miui.notification.management.activity.FloatNotificationsActivity` | HyperOS (Hyper120) |
| Фокус-сповіщення | `com.miui.notification/miui.notification.management.activity.FocusNotificationsActivity` | HyperOS 2+ (Hyper120) |
| Автоматичні завдання | `com.miui.securitycenter/com.miui.autotask.activity.TaskManagerActivity`<br>`com.miui.securitycenter/com.miui.powercenter.autotask.AutoTaskManageActivity` | MIUI 13 – HyperOS 4 |
| Базові служби Google | `com.miui.securitycenter/com.miui.googlebase.ui.GmsCoreSettings` | MIUI 12 – HyperOS 4 |
| Допомога від заколисування | `com.miui.securitycenter/com.miui.carsickness.ui.CarSicknessReliefSettingsActivity` | HyperOS 4 |
| Клони застосунків | `com.miui.securitycore/com.miui.xspace.ui.activity.XSpaceSettingActivity` | MIUI, HyperOS (Hyper120) |
| Другий простір | `com.miui.securitycore/com.miui.securityspace.ui.activity.PrivateSpaceMainActivity` | MIUI, HyperOS (Hyper120) |

## Діагностика

| Налаштування | Компонент (від нового до старого) | Де помічено |
|---|---|---|
| Тест обладнання (CIT) | `com.miui.cit/com.miui.cit.CitLauncherActivity`<br>`com.miui.cit/com.miui.cit.home.HomeActivity` | MIUI, HyperOS 1–4 |
| Очищення динаміка | `com.android.settings/com.android.settings.Settings$SpeakerSettingsActivity` | MIUI 12–12.5 |
| Інженерний режим MediaTek | `com.mediatek.engineermode/com.mediatek.engineermode.EngineerMode` | MIUI 12+, MediaTek |
| Тест модема | `com.xiaomi.mtb/com.xiaomi.mtb.activity.ModemTestBoxMainActivity` | MIUI, HyperOS |

## Екрани Android

Працюють і на чистому Android, і на оболонках виробників, якщо виробник їх не прибрав. Версії взято з маніфестів AOSP від
Android 12 до 17. Пункти «параметрів розробника» відкриють потрібне місце, лише коли ці параметри ввімкнено.
`BandMode` з «Телефону» прибрано в Android 14.

### Екран

| Налаштування | Дія або компонент | Версії |
|---|---|---|
| Додаткове затемнення | `com.android.settings/com.android.settings.Settings$ReduceBrightColorsSettingsActivity`<br>`android.settings.REDUCE_BRIGHT_COLORS_SETTINGS` | Android 12+ |
| Нічне світло | `android.settings.NIGHT_DISPLAY_SETTINGS` | Android 12+ |
| Темна тема | `android.settings.DARK_THEME_SETTINGS` | Android 12+ |
| Режим кольорів | `android.settings.COLOR_MODE_SETTINGS` | Android 16+ |
| Адаптивна яскравість | `android.settings.ADAPTIVE_BRIGHTNESS_SETTINGS` | Android 13+ |
| Корекція кольорів | `com.android.settings.ACCESSIBILITY_COLOR_SPACE_SETTINGS` | Android 12+ |
| Колір і рух | `android.settings.ACCESSIBILITY_COLOR_MOTION_SETTINGS` | Android 14+ |
| Швидкість анімацій | `android.settings.APPLICATION_DEVELOPMENT_SETTINGS` (пункт `window_animation_scale`) | Android 12+ |
| Показ частоти екрана | `android.settings.APPLICATION_DEVELOPMENT_SETTINGS` (пункт `show_refresh_rate`) | Android 12+ |
| Автоповорот | `android.settings.AUTO_ROTATE_SETTINGS` | Android 12+ |
| Пропорції застосунків | `android.settings.MANAGE_USER_ASPECT_RATIO_SETTINGS` | Android 14+ |
| Розмір екрана й тексту | `android.settings.TEXT_READING_SETTINGS` | Android 14+ |
| Заставка | `com.android.settings/com.android.settings.Settings$DreamSettingsActivity`<br>`android.settings.DREAM_SETTINGS` | Android 12+ |

### Продуктивність

| Налаштування | Дія або компонент | Версії |
|---|---|---|
| Запущені служби | `com.android.settings/com.android.settings.Settings$RunningServicesActivity` | Android 12+ |
| Пам'ять застосунків | `android.settings.APP_MEMORY_USAGE` | Android 12+ |
| Обмеження фонових процесів | `android.settings.APPLICATION_DEVELOPMENT_SETTINGS` (пункт `app_process_limit`) | Android 12+ |
| Заморожування застосунків | `android.settings.APPLICATION_DEVELOPMENT_SETTINGS` (пункт `cached_apps_freezer`) | Android 12+ |
| Застосунки в режимі очікування | `android.settings.APPLICATION_DEVELOPMENT_SETTINGS` (пункт `inactive_apps`) | Android 12+ |
| Тривалі фонові завдання | `android.settings.MANAGE_APP_LONG_RUNNING_JOBS` | Android 14+ |

### Батарея

| Налаштування | Дія або компонент | Версії |
|---|---|---|
| Адаптивний заряд | `android.intent.action.POWER_USAGE_SUMMARY` (пункт `smart_battery_manager`) | Android 12+ |
| Витрата батареї | `com.android.settings.battery.action.POWER_USAGE_ADVANCED` | Android 15+ |
| Розклад енергозбереження | `com.android.settings.BATTERY_SAVER_SCHEDULE_SETTINGS` | Android 12+ |
| Оптимізація батареї Android | `android.settings.IGNORE_BATTERY_OPTIMIZATION_SETTINGS` | Android 12+ |
| Будильники й нагадування | `android.settings.REQUEST_SCHEDULE_EXACT_ALARM` | Android 12+ |
| Вмикання екрана | `android.settings.TURN_SCREEN_ON_SETTINGS` | Android 13+ |

### Мережа

| Налаштування | Дія або компонент | Версії |
|---|---|---|
| Відомості про телефон (4636) | `com.android.phone/com.android.phone.settings.RadioInfo`<br>`com.android.phone/com.android.phone.settings.hiddenmenu.PhoneInformationV2`<br>`com.android.settings/com.android.settings.RadioInfo`<br>`com.android.settings/com.android.settings.Settings$TestingSettingsActivity` | Android 12+ |
| Вибір діапазонів | `com.android.settings/com.android.settings.MiuiBandMode`<br>`com.android.phone/com.android.phone.settings.BandMode` | Android 12+ |
| Приватний DNS | `android.settings.WIRELESS_SETTINGS` (пункт `private_dns_settings`) | Android 12+ |
| Адаптивне з'єднання | `com.android.settings/com.android.settings.Settings$AdaptiveConnectivitySettingsActivity` | Android 16+ |
| Безпека мобільної мережі | `android.settings.CELLULAR_NETWORK_SECURITY` | Android 15+ |
| Точки доступу (APN) | `android.settings.APN_SETTINGS` | Android 12+ |
| Заощадження трафіку | `android.settings.DATA_SAVER_SETTINGS` | Android 12+ |
| Стан Wi-Fi | `com.android.settings/com.android.settings.wifi.WifiStatusTest` | Android 12+ |
| Збережені мережі Wi-Fi | `android.settings.WIFI_SAVED_NETWORK_SETTINGS` | Android 12+ |
| Пошук Wi-Fi і Bluetooth | `android.settings.LOCATION_SCANNING_SETTINGS` | Android 12+ |

### Приватність і безпека

| Налаштування | Дія або компонент | Версії |
|---|---|---|
| Приватність | `android.settings.PRIVACY_SETTINGS` | Android 12+ |
| Спеціальний доступ | `android.settings.SPECIAL_ACCESS_SETTINGS` | Android 16+ |
| Доступ до історії використання | `android.settings.USAGE_ACCESS_SETTINGS` | Android 12+ |
| Доступ до всіх файлів | `android.settings.MANAGE_ALL_FILES_ACCESS_PERMISSION` | Android 12+ |
| Встановлення з невідомих джерел | `android.settings.MANAGE_UNKNOWN_APP_SOURCES` | Android 12+ |
| Поверх інших застосунків | `android.settings.action.MANAGE_OVERLAY_PERMISSION` | Android 12+ |
| Зміна системних налаштувань | `android.settings.action.MANAGE_WRITE_SETTINGS` | Android 12+ |
| Доступ до сповіщень | `android.settings.ACTION_NOTIFICATION_LISTENER_SETTINGS` | Android 12+ |
| Адміністратори пристрою | `com.android.settings/com.android.settings.Settings$DeviceAdminSettingsActivity` | Android 12+ |
| Платні SMS | `com.android.settings/com.android.settings.Settings$PremiumSmsAccessActivity` | Android 12+ |
| Довірені сертифікати | `com.android.settings.TRUSTED_CREDENTIALS` | Android 12+ |
| Розширений захист пам'яті | `android.settings.ADVANCED_MEMORY_PROTECTION_SETTINGS` | Android 14+ |

### Система

| Налаштування | Дія або компонент | Версії |
|---|---|---|
| Історія сповіщень | `android.settings.NOTIFICATION_HISTORY` | Android 12+ |
| Журнал сповіщень | `com.android.settings/com.android.settings.Settings$NotificationStationActivity` | Android 12+ |
| Усі параметри сповіщень | `android.settings.NOTIFICATION_SETTINGS` | Android 12+ |
| Сповіщення й канали застосунків | `android.settings.ALL_APPS_NOTIFICATION_SETTINGS` | Android 12+ |
| Розмови | `android.settings.CONVERSATION_SETTINGS` | Android 12+ |
| Бульбашки Android | `android.settings.NOTIFICATION_BUBBLE_SETTINGS` | Android 16+ |
| Групування сповіщень | `android.settings.NOTIFICATION_BUNDLES` | Android 16+ |
| Режими й «Не турбувати» | `android.settings.ZEN_MODE_SETTINGS` | Android 12+ |
| Навігація | `com.android.settings.NAVIGATION_MODE_SETTINGS`<br>`com.android.settings.GESTURE_NAVIGATION_SETTINGS` | Android 12+ |
| Керування однією рукою | `android.settings.action.ONE_HANDED_SETTINGS` | Android 13+ |
| Подвійне натискання живлення | `android.settings.action.DOUBLE_TAP_POWER_SETTINGS` | Android 16+ |
| Кнопка живлення | `android.settings.ACTION_POWER_MENU_SETTINGS` | Android 12+ |
| Відкривання посилань | `android.settings.MANAGE_DOMAIN_URLS` | Android 12+ |
| Клони Android | `android.settings.MANAGE_CLONED_APPS_SETTINGS` | Android 14+ |
| Спеціальні можливості | `android.settings.ACCESSIBILITY_SETTINGS` | Android 12+ |
| Сповіщення спалахом | `android.settings.FLASH_NOTIFICATIONS_SETTINGS` | Android 16+ |
| Синтез мовлення | `com.android.settings.TTS_SETTINGS` | Android 12+ |
| Регіональні параметри | `android.settings.REGIONAL_PREFERENCES_SETTINGS` | Android 14+ |
| Кілька користувачів | `com.android.settings/com.android.settings.Settings$UserSettingsActivity`<br>`android.settings.USER_SETTINGS` | Android 12+ |

### Діагностика

| Налаштування | Дія або компонент | Версії |
|---|---|---|
| Параметри розробника | `android.settings.APPLICATION_DEVELOPMENT_SETTINGS` | Android 12+ |
| Реалізація WebView | `android.settings.WEBVIEW_SETTINGS` | Android 12+ |
| Демо-режим рядка стану | `android.settings.APPLICATION_DEVELOPMENT_SETTINGS` (пункт `demo_mode`) | Android 12+ |
| Статистика використання | `com.android.settings/com.android.settings.UsageStatsActivity` | Android 12+ |

## Системні прапорці (root)

| Прапорець | Ключі | Версії |
|---|---|---|
| Сховати смужку жестів | `settings global hide_gesture_line = 1` | HyperOS 1+ (не працює на прошивках EEA) |
| Недавні стосом | `settings global task_stack_view_layout_style = 2` | HyperOS 3+, залежить від робочого столу |
| Розширені текстури | `persist.sys.background_blur_supported`, `…background_blur_status_default` = `true`, `…background_blur_version = 2`, `…advanced_visual_release = 4` (на HyperOS 4 — `6`), `…bionic_material_supported = true` | HyperOS 3+ |
| Без реклами за акаунтом Xiaomi | `settings global passport_ad_status = OFF` | HyperOS 4 |
| Візуальний рівень флагмана | `persist.sys.computility.cpulevel`, `…gpulevel` = `6` | HyperOS 2+ |

Перед зміною застосунок запам'ятовує попередні значення, а після — перечитує їх. Якщо прошивка не прийняла
хоча б одне, повертаються всі попередні.

Прапорці, які є звичайними системними налаштуваннями (смуга жестів, складені останні застосунки), працюють і через Shizuku.

## Керування застосунками

Розділ «Керування застосунками» виконує `pm disable-user`, `pm enable`, `pm uninstall -k` та `cmd package install-existing`
для поточного користувача. Файл застосунку лишається в системному розділі, тож його можна повернути.
Для застосунків, які встановив користувач, доступне лише вимкнення: після `pm uninstall` повертати було б нічого.

Заблоковано застосунки, без яких телефон може не запуститися: системні процеси (uid до 10000), постійні служби,
поточні робочий стіл, клавіатура, WebView, телефон, встановлювач, керування дозволами й вибір файлів, а також перелік `SystemApps.PROTECTED`. Його складено за
позначками Unsafe та Expert із [Universal Android Debloater](https://github.com/Universal-Debloater-Alliance/universal-android-debloater-next-generation).

Готові набори (`AppSet`) містять лише службу реклами, аналітику, звіти про помилки та фонові служби Facebook. Якщо
HyperOS забороняє `pm disable-user`, застосунок прибирається через `pm uninstall -k`. HyperOS 4 без root не дає зробити й цього із
застосунками системного розділу, тож їм забороняється робота у фоні: `cmd appops set <пакет> RUN_IN_BACKGROUND | RUN_ANY_IN_BACKGROUND |
START_FOREGROUND | WAKE_LOCK ignore`; повертає `default`. «Повернути все» повертає те, що
вимкнено саме через CraftForge.

Якщо щось пішло не так, застосунок можна повернути з комп'ютера:
`adb shell cmd package install-existing --user 0 <пакет>` або `adb shell pm enable <пакет>`.

## Сервісні коди

Будь-який Android: `*#*#4636#*#*`, `*#06#`, `*#*#225#*#*`, `*#*#426#*#*` (сервіси Google Play).
Лише MIUI та HyperOS: `*#*#6484#*#*`, `*#*#6485#*#*`, `*#*#86583#*#*`, `*#*#869434#*#*`, `*#*#726633#*#*`, `*#*#284#*#*`.
Коди скидання та прошивання навмисно не додано.

## Джерела

- Екрани Android: маніфести [Settings](https://github.com/LineageOS/android_packages_apps_Settings) і [Telephony](https://github.com/LineageOS/android_packages_services_Telephony), гілки 19.0–24.0 (AOSP з доповненнями LineageOS)
- Маніфест «Безпеки» з HyperOS 4: [FAQQAQ/HyperOS4-XSOF-Analysis](https://github.com/FAQQAQ/HyperOS4-XSOF-Analysis);
  з MIUI 12: [Fklearn/XiaomiFramework](https://github.com/Fklearn/XiaomiFramework);
  версія 7.3.6 (кінець 2022 року, часи MIUI 13–14): [reiryuki/Miui-Security-Magisk-Module](https://github.com/reiryuki/Miui-Security-Magisk-Module)
- MIUI 12 і 12.5: [ios7jbpro/miui_hidden_libs](https://github.com/ios7jbpro/miui_hidden_libs)
- HyperOS 1–4: [Rohan-Reyes/Hyper120](https://github.com/Rohan-Reyes/Hyper120), [lacassef/MIUI_Settings](https://github.com/lacassef/MIUI_Settings),
  [rddmwmddr/android-ad-cleaner](https://github.com/rddmwmddr/android-ad-cleaner), [LIghtJUNction/coolapk-skills](https://github.com/LIghtJUNction/coolapk-skills)
- Прапорці: [Enki013/hyperosunfcker](https://github.com/Enki013/hyperosunfcker), [yudharn/Porting-HyperOS-Marble](https://github.com/yudharn/Porting-HyperOS-Marble),
  [xiaomifirmware.com](https://xiaomifirmware.com/guides-and-tips/hyperos-hidden-settings-gesture-bar-control-center/)
- Визначення прошивок: [getActivity/DeviceCompat](https://github.com/getActivity/DeviceCompat)
- HyperOS 4 (Android 17) без root на Xiaomi 15 Pro: [PopeYang/HyperOS4-Debloat-Guide](https://github.com/PopeYang/HyperOS4-Debloat-Guide)
- Візуальні властивості HyperOS 4 на POCO X7 Pro: [como-cuando-que/POCO-X7-Pro-HyperOS4-KSU-Modules](https://github.com/como-cuando-que/POCO-X7-Pro-HyperOS4-KSU-Modules)
