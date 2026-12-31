# Device compatibility checks

CraftForge targets Android 12 and newer (API 31+). Kernel interfaces vary even between firmware builds for the same model. The cases below are a test plan, not a list of certified devices.

Run `./gradlew :app:testDebugUnitTest :app:assembleDebug` with JDK 21 and Android SDK 37.1. The unit tests use synthetic readings. Robolectric tests exercise Android UI and simulated kernel files.

| Device or configuration | What to verify |
| --- | --- |
| Entry-level phone, Android 12, no root | Open device details. Missing CPU readings stay unavailable. With no battery level, automatic profiles and notifications must ignore percentage thresholds. |
| Mid-range Snapdragon or Exynos with offline cores | Compare the core count with `/sys/devices/system/cpu/present` when readable. Missing frequencies must not shift the next core’s graph. Repeat after the cores come online. |
| Multi-cluster device with only BIG, LITTLE or cluster sensors | Compare the displayed temperature with the hottest valid cluster reading. A disabled sensor reporting −273 must be ignored. |
| MediaTek GED | Compare the current limit with the explicit OPP index in the driver table. Test missing rows, duplicate indices and writes using GpuDriversTest and MediaTekOppTest, without changing hardware limits. |
| Dimensity 9400 | The GED limit node returns a journal line after the OPP index. Set a GPU limit and confirm that it is reported as applied and survives a refresh. |
| MediaTek with PPM (Helio G95, Dimensity 1100) | `/proc/ppm` overwrites `scaling_max_freq`. Set a CPU limit, load the CPU for a minute and confirm that the limit stays. Then return to Stock and check that `hard_userlimit_max_cpu_freq` shows `-1`. |
| MediaTek with kernel 6.1 or newer (Dimensity 9300, 9400) | `/proc/touch_boost/enable` turns the touch boost on and off. Set 0, touch the screen and confirm that the value stays 0: the vendor service may write it back. |
| Snapdragon 8 Gen 2 to 8 Elite | Early migration thresholds are stored as 1024 × 100 / percent. The node must show 1077 for 95% and 1204 for 85%. Try each preset in both directions. |
| Exynos with the energy_aware or energy_step governor | Additional controls write `/sys/kernel/ems/*/coregroup*/` for every cluster. Confirm that all clusters show the chosen value. |
| Snapdragon 8 Elite Gen 5 | The kernel accepts either global or per-group migration thresholds until reboot, and even a read picks one. The app must not offer or read the global ones. |
| Samsung | `batt_full_capacity` holds the charge limit. Compare it with battery protection in the phone settings, which stays in force when it is stricter. Its mode label cannot be read, so set the protection again after using a stricter limit. |
| Exynos 2200 or newer (Xclipse) | The GPU table is in kHz, while Mali on Exynos uses MHz. Compare the listed clocks with the chip’s specification. |
| OnePlus, OPPO or realme | The charge switch is in `/sys/class/oplus_chg/battery`. Set a limit just above the current level, check that charging stops there and resumes 5% lower. |
| Narrow phone or split screen | At 320 dp and 150% font size, check that the confirmation question, countdown and both actions fit. TrialUiTest shows the banner without applying a tweak. |
| Tablet or unfolded phone | Resize the window and rotate. Verify centered content, accessible navigation and no overlap with system bars or cutouts. |
| Widgets at the smallest and a wide size | Check both themes, a 150% font and TalkBack. No label may be cut. Switch the phone theme without refreshing the widget: the chart must stay readable. WidgetLookTest covers the layout, not the launcher. |
| Any device without a reading | The row must name the reason, never show zero. Compare the frequency source and the time of the last reading with the open tab. |

## Results on hardware

No configuration has been checked on hardware for the current plan yet. Replace the status only with a report as described below.

| Device | Status |
| --- | --- |
| Redmi 15 5G, HyperOS 3, Android 16, no root | Not checked |
| Google Pixel | Not checked |
| Samsung | Not checked |
| Xiaomi or Realme with MediaTek | Not checked |
| Android 12 device with little RAM | Not checked |
| Recoverable rooted device: swap state and return to Stock | Not checked |

For hardware reports, record Android version, model, SoC, kernel version, root status, expected and observed readings. Leave apply-on-boot disabled during hardware checks.
