# Device compatibility checks

CraftForge targets Android 12 and newer (API 31+). Kernel interfaces vary even between firmware builds for the same model. The cases below are a test plan, not a list of certified devices.

Run `./gradlew :app:testDebugUnitTest :app:assembleDebug` with JDK 21 and Android SDK 36. The unit tests use synthetic readings. Robolectric tests exercise Android UI and simulated kernel files.

| Device or configuration | What to verify |
| --- | --- |
| Entry-level phone, Android 12, no root | Open device details. Missing CPU readings stay unavailable. With no battery level, automatic profiles and notifications must ignore percentage thresholds. |
| Mid-range Snapdragon or Exynos with offline cores | Compare the core count with `/sys/devices/system/cpu/present` when readable. Missing frequencies must not shift the next core’s graph. Repeat after the cores come online. |
| Multi-cluster device with only BIG, LITTLE or cluster sensors | Compare the displayed temperature with the hottest valid cluster reading. A disabled sensor reporting −273 must be ignored. |
| MediaTek GED | Compare the current limit with the explicit OPP index in the driver table. Test missing rows, duplicate indices and writes using GpuDriversTest and MediaTekOppTest, without changing hardware limits. |
| Narrow phone or split screen | At 320 dp and 150% font size, check that the confirmation question, countdown and both actions fit. TrialUiTest shows the banner without applying a tweak. |
| Tablet or unfolded phone | Resize the window and rotate. Verify centered content, accessible navigation and no overlap with system bars or cutouts. |

For hardware reports, record Android version, model, SoC, kernel version, root status, expected and observed readings. Leave apply-on-boot disabled during hardware checks.
