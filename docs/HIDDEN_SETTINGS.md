# Приховані налаштування MIUI та HyperOS

Перелік екранів, які CraftForge шукає в розділі «Приховані налаштування». Xiaomi їх не документує й змінює
від версії до версії, тому застосунок не покладається на номер прошивки: він перевіряє кожен екран на
самому пристрої.

- **Без root** потрапляє екран, який система дозволяє відкрити іншим застосункам (`exported`, без закритого дозволу).
- **Лише з root** потрапляє екран, який у цій прошивці є, але закритий. Він запускається через `am start` від root.
- Якщо екрана в прошивці немає, його не показано. Той самий пункт на різних версіях може бути в різних розділах.

Стовпець «Де помічено» показує, у якій версії екран згадує джерело. Це не гарантія, що він є в кожній збірці.
**На реальних пристроях перелік ще не перевірено.**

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
| Додаткове затемнення | `com.android.settings/com.android.settings.Settings$ReduceBrightColorsSettingsActivity` | Android 12+ |
| Стилі Always-on display | `com.miui.aod/com.miui.aod.settings.AodStyleCategoriesActivity` | MIUI 12–12.5 |
| Заставка | `com.android.settings/com.android.settings.Settings$DreamSettingsActivity` | MIUI 12–12.5, Android |

## Продуктивність

| Налаштування | Компонент (від нового до старого) | Де помічено |
|---|---|---|
| Режим продуктивності | `com.android.settings/com.android.settings.fuelgauge.PowerModeSettings` | MIUI 12–12.5, HyperOS |
| Game Turbo | `com.miui.securitycenter/com.miui.gamebooster.ui.GameBoosterMainActivity` | MIUI 12 – HyperOS 4 |
| Продуктивність Game Turbo | `com.miui.securitycenter/com.miui.gamebooster.ui.PerformanceTabActivity` | HyperOS 4 |
| Загальні налаштування Game Turbo | `com.miui.securitycenter/com.miui.gamebooster.ui.SettingsActivity` | HyperOS 4 |
| Запущені служби | `com.android.settings/com.android.settings.Settings$RunningServicesActivity` | Android |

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
| Оптимізація батареї Android | `android.settings.IGNORE_BATTERY_OPTIMIZATION_SETTINGS` | Android |
| Відомості про батарею | `com.android.settings/com.android.settings.BatteryInfo` | MIUI 12–12.5 |

## Мережа

| Налаштування | Компонент (від нового до старого) | Де помічено |
|---|---|---|
| Відомості про телефон (4636) | `com.android.phone/com.android.phone.settings.RadioInfo`<br>`com.android.settings/com.android.settings.RadioInfo`<br>`com.android.settings/com.android.settings.Settings$TestingSettingsActivity` | Android, MIUI, HyperOS |
| Вибір діапазонів | `com.android.settings/com.android.settings.MiuiBandMode`<br>`com.android.phone/com.android.phone.settings.BandMode` | MIUI, HyperOS (Coolapk) |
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
| Рекламні служби | `com.android.settings/com.android.settings.ad.AdServiceSettings` | HyperOS 1–3 |
| Пароль для вимкнення | `com.miui.securitycenter/com.miui.permcenter.shutdown.ShutDownPasswordActivity`<br>`com.miui.securitycenter/com.miui.permcenter.settings.ShutDownPasswordActivity` | MIUI 12.5; HyperOS 4 |

## Система

| Налаштування | Компонент (від нового до старого) | Де помічено |
|---|---|---|
| Бічна панель | `com.miui.securitycenter/com.miui.dock.settings.DockSettingsActivity` | MIUI 12.5 – HyperOS 4 |
| Спливні бульбашки | `com.miui.securitycenter/com.miui.bubbles.settings.BubbleSettingsActivity` | MIUI 13 – HyperOS 4 |
| Плаваючі сповіщення | `com.miui.notification/miui.notification.management.activity.FloatNotificationsActivity` | HyperOS (Hyper120) |
| Фокус-сповіщення | `com.miui.notification/miui.notification.management.activity.FocusNotificationsActivity` | HyperOS 2+ (Hyper120) |
| Історія сповіщень | `android.settings.NOTIFICATION_HISTORY`<br>`com.android.settings/com.android.settings.Settings$NotificationStationActivity` | Android 11+ |
| Автоматичні завдання | `com.miui.securitycenter/com.miui.autotask.activity.TaskManagerActivity`<br>`com.miui.securitycenter/com.miui.powercenter.autotask.AutoTaskManageActivity` | MIUI 13 – HyperOS 4 |
| Базові служби Google | `com.miui.securitycenter/com.miui.googlebase.ui.GmsCoreSettings` | MIUI 12 – HyperOS 4 |
| Допомога від заколисування | `com.miui.securitycenter/com.miui.carsickness.ui.CarSicknessReliefSettingsActivity` | HyperOS 4 |
| Кілька користувачів | `com.android.settings/com.android.settings.Settings$UserSettingsActivity` | MIUI 12–12.5, Android |
| Клони застосунків | `com.miui.securitycore/com.miui.xspace.ui.activity.XSpaceSettingActivity` | MIUI, HyperOS (Hyper120) |
| Другий простір | `com.miui.securitycore/com.miui.securityspace.ui.activity.PrivateSpaceMainActivity` | MIUI, HyperOS (Hyper120) |

## Діагностика

| Налаштування | Компонент (від нового до старого) | Де помічено |
|---|---|---|
| Тест обладнання (CIT) | `com.miui.cit/com.miui.cit.CitLauncherActivity`<br>`com.miui.cit/com.miui.cit.home.HomeActivity` | MIUI, HyperOS 1–4 |
| Очищення динаміка | `com.android.settings/com.android.settings.Settings$SpeakerSettingsActivity` | MIUI 12–12.5 |
| Інженерний режим MediaTek | `com.mediatek.engineermode/com.mediatek.engineermode.EngineerMode` | MIUI 12+, MediaTek |
| Тест модема | `com.xiaomi.mtb/com.xiaomi.mtb.activity.ModemTestBoxMainActivity` | MIUI, HyperOS |
| Статистика використання | `com.android.settings/com.android.settings.UsageStatsActivity` | Android |

## Системні прапорці (root)

| Прапорець | Ключі | Версії |
|---|---|---|
| Сховати смужку жестів | `settings global hide_gesture_line = 1` | HyperOS 1+ (не працює на прошивках EEA) |
| Недавні стосом | `settings global task_stack_view_layout_style = 2` | HyperOS 3+, залежить від робочого столу |
| Розширені текстури | `persist.sys.background_blur_supported`, `…background_blur_status_default` = `true`, `…background_blur_version = 2`, `…advanced_visual_release = 4`, `…bionic_material_supported = true` | HyperOS 3+ |
| Візуальний рівень флагмана | `persist.sys.computility.cpulevel`, `…gpulevel` = `6` | HyperOS 2+ |

Перед зміною застосунок запам'ятовує попередні значення, а після — перечитує їх. Якщо прошивка не прийняла
хоча б одне, повертаються всі попередні.

Прапорці, які є звичайними системними налаштуваннями (смуга жестів, складені останні застосунки), працюють і через Shizuku.

## Системні застосунки

Розділ «Системні застосунки» виконує `pm disable-user`, `pm enable`, `pm uninstall -k` та `cmd package install-existing`
для поточного користувача. Файл застосунку лишається в системному розділі, тож його можна повернути.

Заблоковано застосунки, без яких телефон може не запуститися: системні процеси (uid до 10000), постійні служби,
поточні робочий стіл, клавіатура, WebView і телефон, а також перелік `SystemApps.PROTECTED`. Його складено за
позначками Unsafe та Expert із [Universal Android Debloater](https://github.com/Universal-Debloater-Alliance/universal-android-debloater-next-generation).

Якщо щось пішло не так, застосунок можна повернути з комп'ютера:
`adb shell cmd package install-existing --user 0 <пакет>` або `adb shell pm enable <пакет>`.

## Сервісні коди

`*#*#4636#*#*`, `*#*#6484#*#*`, `*#*#6485#*#*`, `*#*#86583#*#*`, `*#*#869434#*#*`, `*#*#726633#*#*`, `*#*#284#*#*`.
Коди скидання та прошивання навмисно не додано.

## Джерела

- Маніфест «Безпеки» з HyperOS 4: [FAQQAQ/HyperOS4-XSOF-Analysis](https://github.com/FAQQAQ/HyperOS4-XSOF-Analysis);
  з MIUI 12: [Fklearn/XiaomiFramework](https://github.com/Fklearn/XiaomiFramework);
  версія 7.3.6 (кінець 2022 року, часи MIUI 13–14): [reiryuki/Miui-Security-Magisk-Module](https://github.com/reiryuki/Miui-Security-Magisk-Module)
- MIUI 12 і 12.5: [ios7jbpro/miui_hidden_libs](https://github.com/ios7jbpro/miui_hidden_libs)
- HyperOS 1–4: [Rohan-Reyes/Hyper120](https://github.com/Rohan-Reyes/Hyper120), [lacassef/MIUI_Settings](https://github.com/lacassef/MIUI_Settings),
  [rddmwmddr/android-ad-cleaner](https://github.com/rddmwmddr/android-ad-cleaner), [LIghtJUNction/coolapk-skills](https://github.com/LIghtJUNction/coolapk-skills)
- Прапорці: [Enki013/hyperosunfcker](https://github.com/Enki013/hyperosunfcker), [yudharn/Porting-HyperOS-Marble](https://github.com/yudharn/Porting-HyperOS-Marble),
  [xiaomifirmware.com](https://xiaomifirmware.com/guides-and-tips/hyperos-hidden-settings-gesture-bar-control-center/)
- Визначення прошивок: [getActivity/DeviceCompat](https://github.com/getActivity/DeviceCompat)
