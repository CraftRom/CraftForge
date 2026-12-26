<img src="docs/logo.svg" width="112" alt="CraftForge logo">

# CraftForge 🛠️

![Android](https://img.shields.io/badge/Android-12.0%2B-3DDC84?style=flat-square&logo=android)
![Kotlin](https://img.shields.io/badge/Kotlin-2.3-7F52FF?style=flat-square&logo=kotlin)
![Jetpack Compose](https://img.shields.io/badge/Jetpack_Compose-UI-4285F4?style=flat-square&logo=android)
![Root](https://img.shields.io/badge/Root-Kernel_tweaks_only-orange?style=flat-square)

**CraftForge** is an advanced, modern Android system tweaking and kernel optimization tool...

**CraftForge** is an advanced, modern Android system tweaking and kernel optimization tool. Built entirely with Kotlin and Jetpack Compose, it acts as a "Swiss Army knife" for power users looking to squeeze maximum performance or battery life out of their devices.

## ✨ Features

- **Smart Probing Engine**: Checks kernel controls on the phone. Device Support distinguishes missing, read-only and unverifiable controls. Availability varies by driver, firmware and root permissions. See the [kernel audit and device checks](docs/KERNEL_AUDIT.md).
- **CPU Engineering**: Adjust governors, frequency limits and supported scheduler tunables. Manual core changes protect CPU 0 and keep at least two cores online. Thermal driver flags are read-only.
- **GPU Tuning**: Governor and frequency limits for Qualcomm Adreno (KGSL), Google Tensor, Samsung Exynos, MediaTek (upper limit only) and other GPUs exposed through devfreq, plus Adreno Boost and Adreno Idler where the kernel supports them.
- **Tweak Keeper**: While the screen is on, the background service checks saved tweaks once a minute and restores the ones the system has changed, giving up after three attempts.
- **Advanced Memory & I/O**: View ZRAM compression and RAM usage, adjust the memory limit and switch algorithms on a single active ZRAM swap device. Tune swappiness, reclaim reserves, MGLRU, dirty ratios and storage queue settings when the data disk can be verified.
- **Profiles**: Save sets of tweaks, switch between them from the app or a Quick Settings tile, and export or import them as files. *Stock* returns the original values without a reboot, *Economy* limits the performance cores and the GPU.
- **Network Optimization**: Fine-tune TCP Congestion Algorithms (BBR, Westwood), TCP Fast Open, ECN, socket buffer ceilings and IPv6 settings.
- **Hidden Settings**: Opens stock Android (12–17) screens and, on Xiaomi firmware only, MIUI / HyperOS screens that the system menus do not show. Each screen is looked up on the device itself and listed as *No root needed* or *Root only*. See [docs/HIDDEN_SETTINGS.md](docs/HIDDEN_SETTINGS.md).
- **HyperOS Flags** (root): Advanced textures, flagship visual level, stacked recents and the gesture bar, with the previous values restored when switched off.
- **In-App Updates**: Checks GitHub releases once a day (can be switched off), shows what changed since your version, downloads the APK and installs it. The checksum, package name, version and signing key are verified first. The app connects to nothing else.
- **Access and Permissions**: Asks for root at launch, explains why it was not granted, and shows every system permission with a way to grant it.
- **Root Detection**: Names the tool that granted root (Magisk, KernelSU, APatch and their forks) and its version.
- **Shizuku Support**: Without root, [Shizuku](https://shizuku.rikka.app/) is enough to manage system apps, allow background work and change some HyperOS flags. Kernel tweaks still need root. A connection guide is in the app.
- **System Apps**: Lists preinstalled apps, including the ones HyperOS hides, and disables, removes for the current user or restores them. Apps the phone cannot start without are locked.
- **Diagnostics Export**: Shares a text report about the kernel nodes of the device, without personal data, so that new chips can be supported.
- **Silent Boot Service**: A lightweight, invisible background service that seamlessly reapplies your custom configurations on every device reboot.
- **Bootloop Guard**: If the device restarts repeatedly right after tweaks are applied, *Apply on Boot* is switched off automatically and you get a notification.
- **Risky Change Timer**: CPU, GPU, task group and selected memory changes are undone unless you confirm them within 15 seconds, even if the app is closed. An unconfirmed change is also dropped when the phone freezes and restarts.
- **Device details without root**: Inspect CPU instructions, graphics driver limits, memory, storage, display modes, Camera2 capabilities and battery counters. The app reads camera metadata without opening cameras. Available details depend on the firmware. RAM estimates carry an ≈ mark, and the data partition is shown separately from total storage.
- **Device Support Page**: Lists every tweak and explains why the kernel of your phone does not offer some of them.
- **Local Crash Log**: Crashes stay on the phone and are added to the diagnostics file, which only you can share.
- **Live Home**: Battery, storage, RAM and CPU temperature in real time, together with the root state and the active profile.
- **Appearance**: System, light or dark theme, colors from the wallpaper (Material You) and a pure black background for OLED.
- **Automatic Profiles**: Switch profiles by charging, battery level, screen state or the app on screen, and get your own tweaks back afterwards. App rules need the system usage access permission; this data does not leave the phone.
- **Before and After**: A 15 second test of the CPU, memory, storage and wake-up delay. Differences within the measurement error are not presented as gains.
- **Battery History**: Charge level for up to 7 days and the drain of each profile with the screen on and off. Recorded by its own service, without root. Stored only on the phone.
- **Charge Limit** (root): Stops charging at the chosen level where the kernel allows it. If the app is closed while charging is off, a separate guard process switches it back on.
- **Recommended Settings** (root): Checks the current kernel settings again before applying each recommendation. Background CPU suggestions require a distinct lower-performance tier with at least two online cores. The swap read-ahead suggestion requires all active swap devices to be ZRAM.
- **Task Groups** (root): Processor share (uclamp) and cores (cpuset) for the visible app and the background.
- **Battery Use by Apps**: What each app has drained since the last full charge, as calculated by Android, and a reversible ban on its background work. Needs Shizuku or root; apps the phone needs are locked.
- **Refresh Rate for Apps**: Its own screen refresh rate for each chosen app through Shizuku or root, with a check of whether the firmware obeys. Some HyperOS versions may ignore it.
- **Restarts and Kernel Log**: Why the phone restarted, recent system failures (Shizuku or root) and the kernel log (root).
- **Verified Writes**: Every change is read back from the kernel. For paired CPU and GPU frequency limits, CraftForge stops on the first error and attempts to restore previous limits in reverse order. A rollback can fail if the driver stops responding or another service changes the limits.

## ⚠️ Disclaimer

**Kernel tweaks require root access (Magisk / KernelSU / APatch).** Device information and part of the hidden settings work without it. Modifying kernel parameters can lead to system instability, bootloops, or hardware degradation if used incorrectly. The developers are not responsible for any damage caused to your device. Use at your own risk!

## 🚀 Installation

1. Download the latest `.apk` from the [Releases](#) tab.
2. Install the app on your rooted Android device.
3. Grant Superuser (Root) permissions when prompted.
4. Tweak your system and enjoy!

## 🛠 Tech Stack

- **UI**: Jetpack Compose, Material Design 3
- **Language**: Kotlin
- **Asynchrony**: Kotlin Coroutines & Dispatchers
- **Architecture**: Smart Feature Probing & Background Services

## 🧪 Building & Testing

Requires JDK 21 and the Android SDK (platform 36).

```bash
./gradlew :app:assembleDebug
./gradlew :app:testDebugUnitTest :app:lintDebug
./gradlew :app:copyReleaseApk   # release/CraftForge-<version>.apk
```

To sign release builds locally, create `key/release.properties` (ignored by git); without it they get the debug key:

```properties
storeFile=key/release.jks
storePassword=...
keyAlias=...
keyPassword=...
```

### Releases

Push a semantic tag; everything else is automatic:

```bash
git tag v0.0.5 && git push origin v0.0.5
```

The [Release](.github/workflows/release.yml) workflow tests and builds the APK, verifies its signature, generates the changelog with [git-cliff](cliff.toml), publishes the GitHub release and notifies Telegram. The version comes from the tag (`v0.0.5-build1`). Tags with a suffix (`v0.1.0-rc.1`) are published as prereleases. An existing tag can be rebuilt from the Actions tab.

Commit messages follow [Conventional Commits](https://www.conventionalcommits.org): `feat`, `fix`, `perf`, `refactor` and `chore` appear in the changelog.

Repository secrets: `SIGNING_KEY` (base64 keystore), `KEY_STORE_PASSWORD`, `ALIAS`, `KEY_PASSWORD`; optional `TG_BOT_TOKEN`, `TG_CHAT_ID`, `TG_CHAT_THREAD_ID`.

## 🌍 Localization

The app ships in English (`res/values`) and Ukrainian (`res/values-uk`). To add a language, translate `strings.xml` into `res/values-<lang>`; it then appears in Android's per-app language settings. In option labels such as `60 (Balanced)` keep the part before the bracket: it is the value written to the kernel.

## 🤝 Contributing

Contributions, issues, and feature requests are welcome! Feel free to check the [issues page](#).

## 📄 License

This project is licensed under the Apache License 2.0 - see the [LICENSE](LICENSE) file for details.
