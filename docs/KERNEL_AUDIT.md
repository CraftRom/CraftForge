# Kernel audit

Baseline [20dd15f](https://github.com/CraftRom/CraftForge/tree/20dd15f/app/src/main/java/com/craftforge/app). Line references below refer to this revision, before the fixes. Paths are relative to that package.

| Component | Entry points and findings |
|---|---|
| Root and shell | [util/RootTool.kt](https://github.com/CraftRom/CraftForge/blob/20dd15f/app/src/main/java/com/craftforge/app/util/RootTool.kt) identifies Magisk, KernelSU and APatch. [util/RootManager.kt:118–147](https://github.com/CraftRom/CraftForge/blob/20dd15f/app/src/main/java/com/craftforge/app/util/RootManager.kt#L118-L147),208–273 and [util/RootShell.kt:34–89](https://github.com/CraftRom/CraftForge/blob/20dd15f/app/src/main/java/com/craftforge/app/util/RootShell.kt#L34-L89) manage su, timeouts, stdout, stderr and exit status. execDetached ended with unconditional success. readNodeViaRoot at 478 accepted executable text where callers expected a path. |
| Probing | [util/FeatureSupport.kt:18–84](https://github.com/CraftRom/CraftForge/blob/20dd15f/app/src/main/java/com/craftforge/app/util/FeatureSupport.kt#L18-L84), [util/DataDisk.kt](https://github.com/CraftRom/CraftForge/blob/20dd15f/app/src/main/java/com/craftforge/app/util/DataDisk.kt) and [util/SavedNodeTweaks.kt:22–84](https://github.com/CraftRom/CraftForge/blob/20dd15f/app/src/main/java/com/craftforge/app/util/SavedNodeTweaks.kt#L22-L84) resolve paths for UFS/eMMC, VM/MGLRU, network, uclamp and cpusets. Replay checked existence but lacked range and supported-option checks. [util/DiagnosticsReport.kt:190–229](https://github.com/CraftRom/CraftForge/blob/20dd15f/app/src/main/java/com/craftforge/app/util/DiagnosticsReport.kt#L190-L229) omitted several control paths. |
| Verified writes | [util/NodeValues.kt:39–53](https://github.com/CraftRom/CraftForge/blob/20dd15f/app/src/main/java/com/craftforge/app/util/NodeValues.kt#L39-L53) did not normalize byte units. [util/RootManager.kt:365–404](https://github.com/CraftRom/CraftForge/blob/20dd15f/app/src/main/java/com/craftforge/app/util/RootManager.kt#L365-L404),463–475 could write a group without a readable rollback value. |
| CPU and GPU | [util/KernelControlEngine.kt:218–285](https://github.com/CraftRom/CraftForge/blob/20dd15f/app/src/main/java/com/craftforge/app/util/KernelControlEngine.kt#L218-L285), [util/CpuTopology.kt](https://github.com/CraftRom/CraftForge/blob/20dd15f/app/src/main/java/com/craftforge/app/util/CpuTopology.kt) and [util/GpuController.kt:195–225](https://github.com/CraftRom/CraftForge/blob/20dd15f/app/src/main/java/com/craftforge/app/util/GpuController.kt#L195-L225) handle cpufreq, KGSL, GED, Tensor, Exynos and devfreq. A stale frequency outside the advertised table could look like thermal limiting. Governor tunables were selected by existence alone. |
| ZRAM | [util/ZramManager.kt:95–180](https://github.com/CraftRom/CraftForge/blob/20dd15f/app/src/main/java/com/craftforge/app/util/ZramManager.kt#L95-L180) assumed zram0. Missing swap data meant inactive, missing MemAvailable bypassed OOM protection, and backing_dev and write status were not consistently checked. reset could destroy a non-swap device. [ui/screens/IoConfigScreen.kt:224](https://github.com/CraftRom/CraftForge/blob/20dd15f/app/src/main/java/com/craftforge/app/ui/screens/IoConfigScreen.kt#L224) also assumed zram0. |
| Charge | [util/ChargeLimiter.kt:89–121](https://github.com/CraftRom/CraftForge/blob/20dd15f/app/src/main/java/com/craftforge/app/util/ChargeLimiter.kt#L89-L121) paused charging before starting the watchdog. [service/BatteryHistoryService.kt:261](https://github.com/CraftRom/CraftForge/blob/20dd15f/app/src/main/java/com/craftforge/app/service/BatteryHistoryService.kt#L261) issued writes outside the tweak queue. |
| Profiles, boot and recovery | [receiver/BootReceiver.kt](https://github.com/CraftRom/CraftForge/blob/20dd15f/app/src/main/java/com/craftforge/app/receiver/BootReceiver.kt) and [service/TweaksService.kt:185–212](https://github.com/CraftRom/CraftForge/blob/20dd15f/app/src/main/java/com/craftforge/app/service/TweaksService.kt#L185-L212),282–329,358 start boot application and Keeper. [util/BootGuard.kt](https://github.com/CraftRom/CraftForge/blob/20dd15f/app/src/main/java/com/craftforge/app/util/BootGuard.kt) tracks unstable boots. [util/TweakMonitor.kt:48](https://github.com/CraftRom/CraftForge/blob/20dd15f/app/src/main/java/com/craftforge/app/util/TweakMonitor.kt#L48) and [ui/screens/TweakWriter.kt:49](https://github.com/CraftRom/CraftForge/blob/20dd15f/app/src/main/java/com/craftforge/app/ui/screens/TweakWriter.kt#L49) already use [util/TweakQueue.kt](https://github.com/CraftRom/CraftForge/blob/20dd15f/app/src/main/java/com/craftforge/app/util/TweakQueue.kt). [util/TweakApplier.kt:51–146](https://github.com/CraftRom/CraftForge/blob/20dd15f/app/src/main/java/com/craftforge/app/util/TweakApplier.kt#L51-L146) released it between batches and omitted ZRAM. [util/AutoEngine.kt:87](https://github.com/CraftRom/CraftForge/blob/20dd15f/app/src/main/java/com/craftforge/app/util/AutoEngine.kt#L87) invokes switchAuto. [util/TweakProfiles.kt:62–73](https://github.com/CraftRom/CraftForge/blob/20dd15f/app/src/main/java/com/craftforge/app/util/TweakProfiles.kt#L62-L73) generates Economy. [util/StockValues.kt:90–99](https://github.com/CraftRom/CraftForge/blob/20dd15f/app/src/main/java/com/craftforge/app/util/StockValues.kt#L90-L99) retried conflicting limits without planning their order. [util/TweakTrial.kt:85–145](https://github.com/CraftRom/CraftForge/blob/20dd15f/app/src/main/java/com/craftforge/app/util/TweakTrial.kt#L85-L145),178–218 handles the timed journal and crash recovery. |

## Device checks

Run only on a recoverable test device. Compare the active swap device, algorithm, size, priority, backing device and memory limit before and after a change. Confirm that the guard is armed before swapoff. Exercise missing optional nodes, busy devices and low memory with fake backends. Test Stock, trial expiry, service restart and loss of root independently. Kernel writes are not a filesystem transaction. Recovery depends on the driver accepting restoration and the root service remaining available.

## Controls and boundaries

The root screens, support report and diagnostic export share the additional controls in `util/KernelOptions.kt`. The writer validates again inside the queue. The choices are conservative presets, not claims of optimal values for a specific device.

| Area | Probe and constraints |
|---|---|
| Memory bus | Qualcomm `bus_dcvs/{DDR,LLCC}/boost_freq` only, with a value from `available_frequencies`. It is a floor for the shared vote. No upper limit is offered: the display, camera and modem share the same memory. MediaTek `mtk-dvfsrc-devfreq` is left out: its `userspace` governor can keep the raised frequency after the floor is removed. |
| Mali | `power_policy` accepts only a name the driver lists. |
| Scheduler settings | Write `queue/iosched` after the scheduler. Choosing another scheduler drops them, as the kernel does. |
| Touch boost frequency | Offer 50, 65 and 80% of the top frequency of the efficient cluster, rounded up to its table. `cpu_boost` takes `core:frequency` pairs, WALT takes one number per core. |
| Core parking floor | `core_ctl/min_cpus` of the fastest cluster with several cores only. A single prime core stays with the vendor. |
| Group migration | `sched_group_upmigrate` and `sched_group_downmigrate` are ordered like the common thresholds: the kernel compares them after each write. |
| VM | Limit min_free_kbytes to 1/256 through 1/32 of MemTotal, extra_free_kbytes to at most 1/128. Limit MGLRU min_ttl_ms to 500 ms. Preserve dirty byte mode. |
| Storage | Resolve the physical data queue through device-mapper and partition links. Offer nomerges and rq_affinity values 0, 1 and 2. Offer wbt_lat_usec from 0 to 10000 only when it can be read. |
| ZRAM | Read mm_stat for the compression ratio and memory use. A nonzero mem_limit must leave at least 64 MiB above current use and be between half and all of disksize. Zero removes the cap. A cap can still cause write failures as usage grows. |
| CPU | Select per-policy or global rate limits for the current governor. Offer migration cost presets from 100000 to 1000000 ns. |
| Tasks | Offer uclamp.max for the top-app, foreground and system-background groups and dex2oat uclamp.min when the peer limit is readable. Convert percentages to the 1024 scale only when the reported maximum exceeds 100. Values at or below 100 alone cannot distinguish the scales. |
| Network | Offer tcp_slow_start_after_idle values 0 and 1. Socket buffer ceilings range from 212992 to 4194304 bytes. Preserve unrelated TCP Fast Open flags. Validate congestion control against the live list. |

ZRAM rebuilds require exactly one active ZRAM device. Other swap types can coexist. The app checks available memory with a 64 MiB reserve before swapoff. It refuses an ambiguous device or unreadable required state. The algorithm control preserves the original disk size. The internal resize path rounds up to the kernel page size. The recovery process checks its ownership token, a separate marker set by the swapoff shell, and the live swap status before acting. A device that disappears before swapoff must not be reset. Writeback configuration is restored when present. zsmalloc and writeback statistics are diagnostic only.

The kernel can change between a probe and a write. A device-specific test should include a 4 KiB and a 16 KiB page device, low RAM, a denied root session, an interrupted service, and an OEM charging pause. Verify that background charging resumes after the configured gap, that a firmware pause is left alone, and that an unconfirmed trial is reverted on expiry or restart. Verify non-root screens with root denied. The unit tests use simulated node files and shell processes and do not certify a kernel version or OEM.

## Android Common Kernel compatibility review

The references below are branch snapshots. Vendor kernels may backport individual interfaces. Probe the active policy and the device's own sysfs nodes instead of using the Android API level or release string as a feature test.

### ZRAM

In each of the following drivers, `max_comp_streams_show` returns the online CPU count and `max_comp_streams_store` accepts the input without changing a setting.

| Android Common branch | Driver source |
|---|---|
| deprecated/android-4.9-p | [zram_drv.c line 325](https://android.googlesource.com/kernel/common/+/refs/heads/deprecated/android-4.9-p/drivers/block/zram/zram_drv.c#325) |
| deprecated/android-4.14-p | [zram_drv.c line 625](https://android.googlesource.com/kernel/common/+/refs/heads/deprecated/android-4.14-p/drivers/block/zram/zram_drv.c#625) |
| deprecated/android-4.19-stable | [zram_drv.c line 980](https://android.googlesource.com/kernel/common/+/refs/heads/deprecated/android-4.19-stable/drivers/block/zram/zram_drv.c#980) |
| android11-5.4 | [zram_drv.c line 970](https://android.googlesource.com/kernel/common/+/refs/heads/android11-5.4/drivers/block/zram/zram_drv.c#970) |
| android12-5.10 | [zram_drv.c line 991](https://android.googlesource.com/kernel/common/+/refs/heads/android12-5.10/drivers/block/zram/zram_drv.c#991) |
| android14-6.1 | [zram_drv.c line 1006](https://android.googlesource.com/kernel/common/+/refs/heads/android14-6.1/drivers/block/zram/zram_drv.c#1006) |
| android15-6.6 | [zram_drv.c line 981](https://android.googlesource.com/kernel/common/+/refs/heads/android15-6.6/drivers/block/zram/zram_drv.c#981) |
| android16-6.12 | [zram_drv.c line 1987](https://android.googlesource.com/kernel/common/+/refs/heads/android16-6.12/drivers/block/zram/zram_drv.c#1987) |

CraftForge skips replay when the count matches the online mask. A distinct vendor value still goes through write and readback. This is a heuristic. If a vendor setting happens to equal the online count it may be indistinguishable from the compatibility attribute.

The [4.9 driver](https://android.googlesource.com/kernel/common/+/refs/heads/deprecated/android-4.9-p/drivers/block/zram/zram_drv.c#415) and [6.1 driver](https://android.googlesource.com/kernel/common/+/refs/heads/android14-6.1/drivers/block/zram/zram_drv.c#1094) both expose the limit in bytes in the fourth field of mm_stat. The latter makes mem_limit write-only.

[6.6 resets all compressor slots](https://android.googlesource.com/kernel/common/+/refs/heads/android15-6.6/drivers/block/zram/zram_drv.c#2015). [6.12 also clears compressor parameters](https://android.googlesource.com/kernel/common/+/refs/heads/android16-6.12/drivers/block/zram/zram_drv.c#3262) set via [a write-only attribute](https://android.googlesource.com/kernel/common/+/refs/heads/android16-6.12/drivers/block/zram/zram_drv.c#3445). CraftForge restores the compressors listed in recomp_algorithm after the reset and blocks a rebuild only when that list cannot be read or parsed. algorithm_params exists on every 6.12+ kernel and cannot be read, so its presence alone is not a reason to block. A compression level set by the manufacturer returns to the default until reboot. Statistics and independent controls remain available.

### CPU and block queues

[4.9 schedutil](https://android.googlesource.com/kernel/common/+/refs/heads/deprecated/android-4.9-p/kernel/sched/cpufreq_schedutil.c#486) exposes separate up and down limits. [5.10](https://android.googlesource.com/kernel/common/+/refs/heads/android12-5.10/kernel/sched/cpufreq_schedutil.c#655), [6.1](https://android.googlesource.com/kernel/common/+/refs/heads/android14-6.1/kernel/sched/cpufreq_schedutil.c#586) and [6.6](https://android.googlesource.com/kernel/common/+/refs/heads/android15-6.6/kernel/sched/cpufreq_schedutil.c#605) use one interval. A saved up-only value is never silently applied to a bidirectional interval. Select the shared interval explicitly after upgrading.

The [4.9 queue](https://android.googlesource.com/kernel/common/+/refs/heads/deprecated/android-4.9-p/block/elevator.c#1009) and [6.6 queue](https://android.googlesource.com/kernel/common/+/refs/heads/android15-6.6/block/elevator.c#771) can report a bare none or bracketed active scheduler. Keep the live list as the authority for scheduler selection.

### Device checks

With a recoverable test device, inspect Device Support before attempting writes. Confirm that a protected ZRAM device keeps its original swap entry. On a split-rate policy verify that changing one direction leaves the other unchanged. On a shared-rate policy verify that the shared interval is the only setting shown. Recheck after switching governor. Test thermal CPU hotplug during an algorithm change with a simulated backend first.

## Follow-up safety review

Baseline [af8a9df](https://github.com/CraftRom/CraftForge/tree/af8a9df/app/src/main/java/com/craftforge/app). These are app safeguards, not claims that every vendor kernel implements the same interface.

| Area and source | Finding and mitigation |
|---|---|
| [DataDisk.kt before the fix](https://github.com/CraftRom/CraftForge/blob/af8a9df/app/src/main/java/com/craftforge/app/util/DataDisk.kt#L28) | Picking the first slave or guessing sda could change an unrelated disk. [4.9 device-mapper](https://android.googlesource.com/kernel/common/+/refs/heads/deprecated/android-4.9-p/drivers/md/dm-table.c#480) can use multiple devices. [6.12 block holders](https://android.googlesource.com/kernel/common/+/refs/heads/android16-6.12/block/holder.c#44) expose each dependency in slaves. Follow only a single chain from mounted /data or the userdata link. Resolve the partition parent and verify queue ownership again before writes, including Stock. A missing or ambiguous path disables the operation. |
| [CPU hotplug](https://github.com/CraftRom/CraftForge/blob/af8a9df/app/src/main/java/com/craftforge/app/util/KernelControlEngine.kt#L195) | [4.9](https://android.googlesource.com/kernel/common/+/refs/heads/deprecated/android-4.9-p/kernel/cpu.c#1023) and [6.12](https://android.googlesource.com/kernel/common/+/refs/heads/android16-6.12/kernel/cpu.c#1405) reject removing the last online CPU. For manual changes CraftForge also refuses CPU 0 and requires at least two other online CPUs at the time of the check. External hotplug is outside the app lock. |
| [Interactive governor](https://github.com/CraftRom/CraftForge/blob/af8a9df/app/src/main/java/com/craftforge/app/ui/screens/CpuConfigScreen.kt#L466) | [The 4.9 setter](https://android.googlesource.com/kernel/common/+/refs/heads/deprecated/android-4.9-p/drivers/cpufreq/cpufreq_interactive.c#804) accepts a number without validating membership in the [policy frequency table](https://android.googlesource.com/kernel/common/+/refs/heads/deprecated/android-4.9-p/drivers/cpufreq/freq_table.c#271). The app used the first cluster for every policy. A shared choice now requires a common frequency across active interactive policies. |
| [Thermal control](https://github.com/CraftRom/CraftForge/blob/af8a9df/app/src/main/java/com/craftforge/app/util/CpuTweak.kt#L86) | A vendor module flag cannot establish the state of all thermal zones. Critical temperature handling in [4.9](https://android.googlesource.com/kernel/common/+/refs/heads/deprecated/android-4.9-p/drivers/thermal/thermal_core.c#429) and [5.10](https://android.googlesource.com/kernel/common/+/refs/heads/android12-5.10/drivers/thermal/thermal_core.c#411) can trigger shutdown. Show the raw flag as read-only. Ignore saved_thermal and block writes from old recovery journals. This does not re-enable anything disabled before the upgrade. |
| [ChargeLimiter.kt](https://github.com/CraftRom/CraftForge/blob/af8a9df/app/src/main/java/com/craftforge/app/util/ChargeLimiter.kt#L114) | The detached guard could leave its ownership token after resuming charging. It now rechecks ownership, resumes, verifies readable switches and removes its token. A later firmware pause must survive app restart and release. |

### Regression checks

Simulate ambiguous mapper slaves, an unmounted disk with a plausible name and a live /data remap. Confirm that the previous queue is untouched. Test non-contiguous CPU masks, missing masks and disjoint frequency tables. Load a legacy thermal override and verify that neither the writer nor the trial script applies it. Simulate autonomous charging recovery followed by a vendor pause and a fresh app process.

On real hardware compare the detected disk with the mounted /data chain and check CPU policy membership without changing thermal protection. Device firmware and concurrent kernel events can still change state between checks and writes.

## Kernel source comparison, 4.4 to 6.18

Compared by reading the source, not by running the kernels: mainline 4.4, 4.9, 4.14, 4.19, 5.4, 5.10, 5.15, 6.1, 6.6, 6.12 and 6.18. Android Common 5.10, 5.15, 6.1, 6.6 and 6.12 (GrapheneOS trees). Vendor trees published by LineageOS: Qualcomm 4.4 to 6.6, MediaTek 4.19, Exynos 4.9 and 4.14, Tensor 5.10.

| Interface | Difference between versions | Handling |
|---|---|---|
| zram recomp_algorithm | Since 6.2. Cleared by reset. | Restored before disksize, also by the recovery script. |
| zram recompress | Since 6.2 with CONFIG_ZRAM_MULTI_COMP, write-only. Accepts only an algorithm registered before disksize. The write returns after the whole device is scanned. | Offered only when the node exists and the secondary algorithm differs from the primary. |
| zram algorithm_params | Since 6.12, write-only, always present. Cleared by reset. | Does not block a rebuild. |
| zram max_comp_streams | Absent in 6.18. | Skipped when missing. |
| sched_energy_aware | Since 6.7 reads as empty and refuses writes while a cluster does not use schedutil, unless a vendor hook allows it. | Shown as unavailable, the saved choice is kept. |
| sched_upmigrate, sched_downmigrate | One value on Qualcomm 4.9, one per cluster transition later. Every column is checked after every write. | An intermediate step is written when neither order is valid. |
| sched_early_upmigrate, sched_early_downmigrate | Qualcomm 5.15 to 6.6. Not percentages: 1024 × 100 / percent, at least 1024, and up must be strictly below down. Since 6.1 the lower of the early and common percentages applies. On 6.12 any access turns off the thresholds of task groups. | Shown in percent, written in a valid order. Never read on 6.12. |
| touch_boost/enable | MediaTek since 6.1. Accepts any integer, 0 turns the boost off. | Offered as the TouchBoost switch. |
| ems/ego ratio, ems/energy_step no_work_press_ratio | Exynos 5.10 governors, no range check in the driver. Exynos 850 (4.19) has no such nodes. | Only presets from 0 to 1000 and from 25 to 100 are written, to every cluster. |
| swappiness | Up to 100 before 5.8, up to 200 later. Some Exynos 4.x kernels allow more than 100. | Limited by version unless the current value is already above 100. |
| wb_on | Since 5.12 in mainline, also in Android Common 5.10. May refuse writes. | Probed with the current value. |
| cpuidle current_governor | Before 5.10 only with the cpuidle_sysfs_switch boot parameter. | Offered only when the node is writable. |
| sched_boost | Levels 0 to 3 on Qualcomm up to 5.15, 4 since 6.1, 5 since 6.6. | Levels 0 to 3 are offered, others are shown as custom. |
| wbt_lat_usec | Same accepted values in mainline 4.19, 5.10, 6.1, 6.12 and 6.18. Reading fails while throttling is not set up. Since 6.12 it reads as 0 while the scheduler (BFQ) turns throttling off, and a write may then have no effect. | Hidden when unreadable. The readback check reports an ignored write. |
| nr_requests, rq_affinity, nomerges, read_ahead_kb | Same accepted values in 5.10, 6.12 and 6.18. | No change needed. |
