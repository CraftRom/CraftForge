<p align="center">
  <img src="docs/logo.svg" width="88" alt="">
</p>

<h1 align="center">CraftForge</h1>

<p align="center">
  Inspect your Android hardware, track battery drain and tune supported kernel settings.
</p>

<p align="center">
  <a href="https://github.com/CraftRom/CraftForge/releases/latest"><strong>Download APK</strong></a> ·
  <a href="#getting-started">Getting started</a> ·
  <a href="#access-levels">Access levels</a> ·
  <a href="https://github.com/CraftRom/CraftForge/issues">Report an issue</a>
</p>

<p align="center">Android 12+ &nbsp; · &nbsp; English and Ukrainian &nbsp; · &nbsp; Root optional</p>

## Screenshots

<p align="center">
  <a href="docs/screenshots/home.png"><img src="docs/screenshots/home.png" width="248" alt="Home dashboard with battery, storage, RAM and root status"></a>
  <a href="docs/screenshots/auto.png"><img src="docs/screenshots/auto.png" width="248" alt="Automatic Profiles with rules for charging, screen off and low battery"></a>
  <a href="docs/screenshots/tweaks.png"><img src="docs/screenshots/tweaks.png" width="248" alt="System Tweaks with CPU, task groups, GPU, storage and network controls"></a>
</p>

<details>
<summary><strong>More screenshots — System, Appearance and Profiles</strong></summary>

<p align="center">
  <a href="docs/screenshots/system.png"><img src="docs/screenshots/system.png" width="248" alt="System menu with permissions, hidden settings, apps and diagnostics"></a>
  <a href="docs/screenshots/appearance.png"><img src="docs/screenshots/appearance.png" width="248" alt="Appearance settings for light, dark, OLED black and wallpaper colors"></a>
  <a href="docs/screenshots/profiles.png"><img src="docs/screenshots/profiles.png" width="248" alt="Profiles with Stock selected and two saved configurations"></a>
</p>

</details>

*Tap a screenshot to open it at full size. These captures use the app’s Compose screens in an Android 15 test environment with sample device readings, access states and profiles.*

## Getting started

1. Download the APK from [GitHub Releases](https://github.com/CraftRom/CraftForge/releases/latest) and open it on a device running Android 12 or later.
2. If Android asks, allow the browser or file manager to install this APK. You can revoke that permission afterwards.
3. Open **Device Information** to explore the hardware. You can decline the root prompt and still use device information, battery history and supported Android shortcuts.
4. For kernel tuning, grant root through Magisk, KernelSU or APatch. Open **System Tweaks → What this phone supports** to see which controls the firmware exposes.

## Access levels

| Access | What you can do |
| --- | --- |
| Standard Android access | Inspect hardware and live readings, record battery history, compare performance, see app screen time and traffic, customize the interface and open public [hidden settings](docs/HIDDEN_SETTINGS.md). |
| [Shizuku](https://shizuku.rikka.app/) or root | Disable apps, take away their camera, microphone, location and other access, block their internet (usually Android 14+), choose a private DNS server, change the screen density, inspect app battery use, adjust background restrictions and per-app refresh rates, change supported HyperOS and Android flags, TRIM free storage blocks, stop apps, limit their background mobile data, optimize used apps, see what keeps the phone awake, switch battery saver, animations and dark theme by condition, install updates without the system window, and read thermal sensors, system failures and app crashes. A one-time **System settings** permission keeps simple system flags, battery saver and animation rules, private DNS, and Xiaomi refresh rates working without Shizuku after a restart. |
| Root | Tune CPU, GPU, memory, storage, task groups and networking. Apply kernel profiles, set a supported charge limit and read the kernel log. |

Availability varies by device, firmware and permissions. The app includes a Shizuku connection guide and tells you which enabled features stopped because Shizuku is not running. If Shizuku or Sui itself runs as root, kernel tweaks work through it too. Automatic rules for the foreground app and **App activity** also need Android usage access.

## Explore your device

- **Hardware** — Check CPU instructions, GPU driver limits, memory, storage, display modes, Camera2 capabilities and battery counters. Camera details come from metadata without opening the camera. An ≈ marks estimated RAM.
- **Battery History** — Record up to seven days of charge levels locally and compare screen-on and screen-off drain by profile.
- **App activity** — See screen time, background traffic, size and the approximate battery drain of each app without root. The data is read on demand and never stored.
- **Before and After** — Run a 15-second comparison of CPU, memory, storage and wake-up latency. CraftForge flags changes within the measurement error.
- **System** — Find available Android and Xiaomi settings, review permissions, investigate restarts and restore supported system apps removed for the current user.

## Home screen widgets

Long-press an empty area of the home screen, open **Widgets** and choose **CraftForge**. All six widgets work without root.

| Widget | What it shows |
| --- | --- |
| Phone status | Battery level, battery temperature and RAM in use |
| Available RAM | Memory Android can make available to apps, including reclaimable memory |
| Free storage | Space available to apps on the internal data partition |
| System sleep | Time in suspend and its share of elapsed time since boot. This differs from screen-off time. |
| Charge history | Battery level over the past 24 hours, with charging segments and screen-on intervals |
| Drain by profile | Scroll through up to 20 profiles ranked by time on battery. Compare hourly drain and duration with the screen on and off. |

Tap a history widget heading to open **Battery History**. Enable recording there to collect samples. Adding a widget never turns on recording. Each screen state needs 30 minutes on battery per profile before its drain rate appears.

All copies share one update schedule. CraftForge requests an inexact, non-wakeup refresh every 15 minutes and skips automatic rendering while the phone is asleep. Android may defer updates. Opening CraftForge and changes reported by an already running battery service can refresh the widgets sooner, at most once per minute. Tap the refresh icon for an immediate update.

Live graphs in the app refresh about once a second while visible. Home screen widgets do not run this loop.

## Kernel tuning

> [!WARNING]
> Kernel changes can cause overheating, instability, boot loops or hardware damage. Keep a recovery method available. Test one change at a time and leave **Apply on Boot** off until the device is stable. Recovery depends on root access and driver behavior.

| Area | Supported controls |
| --- | --- |
| CPU and task groups | Governors, frequency limits, scheduler timing, touch boost, core parking, cpusets and utilization clamps. Manual core changes protect CPU 0 and leave at least two cores online. Thermal flags are read-only. |
| GPU | Driver-specific limits for Adreno KGSL, Tensor, Exynos and devfreq devices. MediaTek GED supports the upper limit only. |
| Memory | Swappiness, page clustering, cache pressure, reclaim reserves, MGLRU and dirty ratios. ZRAM shows compression and memory use. On kernels with multiple compressors, data already in ZRAM can be recompressed with a stronger algorithm on request. Rebuilds require one active ZRAM device and restorable settings. |
| Storage | Scheduler, read-ahead, queue depth and supported queue flags after verifying the backing disk for user data. |
| Network | Available TCP congestion algorithms, Fast Open, ECN, socket buffer ceilings and IPv6 settings. |
| Fine tuning | Settings of the mq-deadline, BFQ and Kyber schedulers, the Mali power policy, and lower limits for the memory and system cache frequency on Snapdragon kernels 5.10 and newer. |
| Charging | Hardware charge thresholds where available. For supported charging switches, a separate watchdog can resume charging if the app closes. |
| Apps | Background activity level, background mobile data and force stop. On Android 14 and later, game mode and rendering resolution for games. Root or Shizuku. |

### Profiles and recovery

- **Settings schemes** work out matched sets for memory, ZRAM and the processor from the amount of RAM, kernel, storage type and CPU layout. They show every change first and can be undone. See [how the values are chosen](docs/SCHEMES.md) (in Ukrainian).
- **Stock** attempts to restore recorded values. **Economy** limits performance cores and the GPU where supported. Save, export or import your own profiles and select them from Quick Settings.
- **Automatic Profiles** can respond to charging, battery level, battery temperature, time of day, screen state or the foreground app. Automatic switches skip ZRAM rebuilds.
- **Profile comparison** measures two profiles in turn and brings your tweaks back. It compares speed, not battery drain.
- **Tweak Keeper** checks for changed settings once a minute while the screen is on and stops retrying after three attempts.
- **Risky Change Timer** rolls back selected changes unless you confirm within 15 seconds. **Bootloop Guard** disables automatic boot application after repeated early restarts.
- **Quick access** covers a second Quick Settings tile that toggles one chosen profile, the app icon menu and home screen shortcuts.
- **Storage care** shows the F2FS state of the data partition and asks Android to TRIM free blocks on demand. TRIM also works through Shizuku.

CraftForge probes live controls and checks readable values after writes. If a paired frequency change fails, it attempts to restore the previous limits. See the [kernel audit and device checks](docs/KERNEL_AUDIT.md) for driver differences and recovery limits.

## Diagnostics and updates

Crash logs stay on the phone. You choose whether to share a diagnostics report. Review it before attaching it to a [GitHub issue](https://github.com/CraftRom/CraftForge/issues/new), along with the app version, device model, firmware and steps to reproduce the problem.

The optional daily update check uses GitHub Releases. Before installation, CraftForge checks the APK checksum, package name, version and signing key.

## Build and test

CraftForge uses Kotlin, Jetpack Compose, Material 3 and coroutines. Install JDK 21 and Android SDK Platform 37.1, then run the Gradle wrapper from the repository root.

```bash
./gradlew :app:assembleDebug
./gradlew :app:testDebugUnitTest :app:lintDebug
```

The debug APK is written to `app/build/outputs/apk/debug/app-debug.apk`.

Pull requests also build the release variant with R8 and check it on Android 12 and 16 emulators, including a reboot. To run the instrumented tests on your own device, use `./gradlew :app:connectedDebugAndroidTest`. They stop the CraftForge services of the debug build and clear their rules.

<details>
<summary><strong>Release builds and signing</strong></summary>

Run `./gradlew :app:copyReleaseApk` to copy the versioned APK into `release/`. Without a configured release keystore, local release builds use the debug key. For local signing, create the ignored file `key/release.properties` and keep the keystore and credentials private.

```properties
storeFile=key/release.jks
storePassword=...
keyAlias=...
keyPassword=...
```

Pushing a semantic version tag such as `v0.0.5` triggers the [release workflow](.github/workflows/release.yml). It runs tests, builds and verifies the APK, generates the [changelog](cliff.toml), publishes the GitHub release and notifies Telegram. Suffixed tags such as `v0.1.0-rc.1` produce prereleases. Maintainers can rebuild an existing tag from Actions.

Signing secrets are `SIGNING_KEY` (base64 keystore), `KEY_STORE_PASSWORD`, `ALIAS` and `KEY_PASSWORD`. Optional Telegram secrets are `TG_BOT_TOKEN`, `TG_CHAT_ID` and `TG_CHAT_THREAD_ID`.

</details>

## Contributing

Use [Conventional Commits](https://www.conventionalcommits.org/) for changelog entries. For translations, start with [English strings](app/src/main/res/values/strings.xml) and compare the [Ukrainian translation](app/src/main/res/values-uk/strings.xml). In labels such as `60 (Balanced)`, translate only the text in parentheses. The prefix is written to the kernel.

Licensed under the [Apache License 2.0](LICENSE).
