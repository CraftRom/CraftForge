package com.craftforge.app.util

import android.content.ClipData
import android.content.Context
import android.content.Intent
import android.os.Build
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.FileProvider
import com.craftforge.app.BuildConfig
import com.craftforge.app.data.DeviceFacts
import com.craftforge.app.data.GlInfoReader
import com.craftforge.app.data.HiddenSettingsResolver
import com.craftforge.app.service.BatteryHistoryService
import com.craftforge.app.service.TweaksService
import com.craftforge.app.shell.PrivilegeLevel
import com.craftforge.app.shell.Privileged
import com.craftforge.app.shell.ShizukuAccess
import com.craftforge.app.shell.ShizukuState
import java.io.File
import java.time.Instant
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Текстовий звіт про вузли ядра цього пристрою. Назви вузлів у виробників різні, і без такого звіту
 * підтримку нового SoC довелося б вгадувати.
 *
 * Збираємо лише явно перелічені шляхи. Серійного номера, IMEI, адрес, імені пристрою, облікових записів
 * і списку застосунків серед них немає.
 */
class DiagnosticsReport internal constructor(private val root: String) {

    /** Викликати поза головним потоком. */
    fun build(context: Context): String = buildString {
        // Спершу root: без нього частину властивостей системи не видно.
        val isRooted = RootManager.hasRoot(retryNow = true)
        runCatching { SystemProps.loadHidden() }
        val prefs = TweakPrefs.open(context)
        val rom = DeviceFacts.detectRom(SystemProps::get)
        section("CraftForge ${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE})") {
            appendLine("device: ${Build.MANUFACTURER} ${Build.MODEL} (${Build.DEVICE})")
            appendLine("soc: ${Build.SOC_MANUFACTURER} ${Build.SOC_MODEL}, board ${Build.BOARD}, hardware ${Build.HARDWARE}")
            appendLine("android: ${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT}), patch ${Build.VERSION.SECURITY_PATCH}")
            appendLine("rom: ${rom?.let { "${it.name} ${it.version}" } ?: "-"}, build ${Build.DISPLAY}")
            appendLine("kernel: ${System.getProperty("os.version")}")
            val gl = runCatching { GlInfoReader.read() }.getOrNull()
            appendLine("gpu: ${gl?.let { "${it.renderer} | ${it.vendor} | ${it.version}" } ?: "-"}")
        }

        section("Root") {
            appendLine(if (isRooted) "granted" else "no root access")
            RootTool.detect(context)?.let { tool ->
                appendLine("tool: ${tool.name} ${tool.version} (${tool.code})")
                tool.managers.forEach { appendLine("manager: ${it.name} ${it.version}") }
            }
            appendLine("shizuku: ${ShizukuAccess.state.value}, uid ${ShizukuAccess.uid ?: "-"}")
            RootManager.suFailures.forEach(::appendLine)
            // Без розблокованого завантажувача root на телефоні бути не може.
            listOf("ro.boot.flash.locked", "ro.boot.vbmeta.device_state", "ro.boot.verifiedbootstate").forEach { name ->
                appendLine("$name = ${SystemProps.get(name).ifBlank { shellOrOwn("getprop $name") }}")
            }
        }

        section("Background") {
            appendLine("service: ${if (TweaksService.isRunning) "running" else "stopped"}")
            appendLine("battery history: ${if (BatteryHistoryService.isRunning) "running" else "stopped"}, enabled ${BatteryHistoryService.isEnabled(context)}, failure ${BatteryHistoryService.startFailure.value}")
            appendLine("apply on boot: ${prefs.getBoolean(BootGuard.KEY_RUN_ON_BOOT, false)}")
            appendLine("limited by the system: ${BackgroundAccess(context).isLimited(Privileged.level() != PrivilegeLevel.NONE)}")
            appendLine("notifications: ${NotificationManagerCompat.from(context).areNotificationsEnabled()}")
            appendLine("usage access: ${ForegroundApp.hasAccess(context)}")
            appendLine("usage data: ${AppUsageStats.open(context).describe()}")
        }

        section("Saved tweaks") {
            TweakPrefs.saved(prefs).toSortedMap().map { (key, value) -> "$key = $value" }.ifEmpty { listOf("-") }.forEach(::appendLine)
            TweakApplier.scheduledZram(prefs)?.let { appendLine("zram after a restart: $it") }
        }

        section("Detected") {
            val disk = DataDisk.detect(root)
            appendLine("data disk: ${disk?.let { "${it.name}, layers ${it.layers}" } ?: if (isRooted) "-" else "needs root"}")
            // З цього рахуються схеми: за звітом видно, чи правильно застосунок зрозумів телефон.
            appendLine("schemes: ${DeviceTraits.detect(root) ?: "-"}")
            appendLine("gpu driver: ${GpuController(root).detect()?.let { "${it.driver}, ${it.path}".removeRootPrefix() } ?: "-"}")
        }

        section("Memory daemon") {
            Mmd.PROPS.forEach { name -> appendLine("$name = ${SystemProps.get(name).ifBlank { shellOrOwn("getprop $name") }}") }
        }

        section("Crashes") {
            CrashLog.describe(CrashLog.open(context).list()).ifEmpty { listOf("-") }.forEach(::appendLine)
        }

        section("Service problems") {
            ServiceLog.open(context).list().ifEmpty { listOf("-") }.forEach(::appendLine)
        }

        section("Process exits") {
            CrashLog.processExits(context).ifEmpty { listOf("-") }.forEach(::appendLine)
        }

        section("Hidden settings") {
            val hidden = HiddenSettingsResolver(context)
            appendLine("MIUI / HyperOS: ${hidden.isXiaomi}")
            hidden.resolve().forEach {
                appendLine("${it.setting.origin} ${it.access} ${it.setting.id} ${it.component.flattenToShortString()}")
            }
        }

        section("Refresh rate") {
            val rates = RefreshRates.get(context)
            appendLine("supported ${RefreshRates.supported(context)}, rules ${rates.rules.value.apps.size}, enabled ${rates.rules.value.enabled}, changed ${rates.isChanged}")
            appendLine(refreshRate())
        }

        // Лише кількість: перелік застосунків — особисті дані.
        section("Internet blocks") { appendLine("apps ${NetBlocks.get(context).blocked().size}") }

        section("System modes") {
            val modes = SystemModes.get(context)
            appendLine("rules ${modes.rules.value}, changed ${SystemMode.entries.filter(modes::isChanged)}")
        }

        section("Battery control") {
            appendLine("charge limit: ${BatteryHistoryService.chargeLimit(BatteryHistoryService.prefs(context))}, rejected ${BatteryHistoryService.limitRejected.value}, unrestored ${BatteryHistoryService.limitUnrestored.value}")
            // Лише числа: за номерами видно формат, а назв застосунків тут немає.
            appendLine("use by apps:" + if (isRooted || canUseShell()) "\n" + shellOrOwn("dumpsys batterystats --usage | grep -iE '^ *(uid |capacity)' | head -n 5") else " needs root or Shizuku")
        }

        section("Firmware") {
            appendLine(shellOrOwn("getprop | grep -E '^\\[ro\\.(modversion|build\\.(flavor|type)|product\\.first_api_level|[a-z0-9_]+\\.([a-z_]+\\.)?version)\\]' | head -n 60"))
        }

        if (!isRooted) {
            section("Kernel nodes") {
                appendLine("read without root${if (canUseShell()) ", as shell and as the app" else ""}: some values are missing")
            }
        }
        SECTIONS.forEach { (title, paths) ->
            section(title) {
                appendLine(readNodes(paths))
            }
        }
        section("Block devices") {
            appendLine(blockDevices())
        }
    }

    /** `режим шлях = значення`. Час на вузол обмежено: читання деяких службових файлів може зависнути. */
    private fun readNodes(patterns: List<String>): String {
        val globs = patterns.joinToString(" ") { "$root$it" }
        return nodes(
            // Саме читання загальних порогів закрило б групові: див. CpuTweak.usableNodes.
            "for f in $globs; do case \$f in */sched_*migrate*) [ -e $root${CpuTweak.GROUP_THRESHOLDS} ] && { echo \"- \$f: skipped\"; continue; };; esac; [ -f \"\$f\" ] || { " +
                // Заборонений вузол не можна сплутати з відсутнім: від цього залежить, чи потрібна його підтримка.
                "case \"\$(LC_ALL=C stat \"\$f\" 2>&1)\" in *'ermission denied'*) echo \"- \$f: denied\"; continue;; esac; " +
                // Зірочка лишилася б і тоді, коли каталог є, але переглянути його не дозволено.
                "case \$f in *\\**) d=\${f%%\\**}; d=\${d%/*}; [ -d \"\$d\" ] && { ls \"\$d\" >/dev/null 2>&1 || echo \"- \$f: not listed\"; };; esac; continue; }; " +
                "m=\$(stat -L -c %a \"\$f\"); " +
                "[ -r \"\$f\" ] || { echo \"\$m \$f: denied\"; continue; }; " +
                "v=\$(timeout 1 head -c $MAX_VALUE \"\$f\" 2>/dev/null | tr '\\n\\t' '; '); " +
                "echo \"\$m \$f = \$v\"; done"
        )
    }

    /** Який диск насправді зберігає /data: на різних пристроях це sda, sdc, mmcblk0 чи шар dm поверх них. */
    private fun blockDevices(): String = shellOrOwn(
        "grep ' /data ' $root/proc/mounts; " +
            "u=\$(readlink -f $root/dev/block/by-name/userdata); echo \"userdata -> \${u:-not readable}\"; " +
            "closed=; for d in $root/sys/block/*; do n=\${d##*/}; case \$n in '*') echo \"$root/sys/block: nothing to list\"; break;; loop*|ram*) continue;; esac; " +
            // SELinux закриває диски поодинці: недоступний не повинен обривати перелік.
            "size=\$(cat \"\$d/size\") || { closed=\"\$closed \$n\"; continue; }; " +
            "echo \"\$n sectors=\$size removable=\$(cat \$d/removable) slaves=\$(ls \$d/slaves | tr '\\n' ' ')\"; done; " +
            "[ -z \"\$closed\" ] || echo \"denied:\$closed\""
    )

    /** Ключі частоти екрана в кожній оболонці свої, і назвати їх може лише сам телефон. */
    private fun refreshRate(): String = shellOrOwn(
        "for t in system secure global; do settings list \$t | grep -iE '^[a-z_.]*(refresh_rate|fps|smart_dfps)[a-z_.]*=' | sed \"s/^/\$t /\"; done; " +
            "getprop | grep -iE 'refresh_rate|dfps|fps_switch'"
    )

    private fun canUseShell() = RootManager.rootState != true && ShizukuAccess.state.value == ShizukuState.READY

    /** SELinux відкриває shell і застосунку різні вузли, тож із Shizuku читаємо двічі й беремо краще. */
    private fun nodes(command: String): String {
        val own = output(command)
        if (!canUseShell()) return own
        val shell = ShizukuAccess.exec("{ $command; } 2>/dev/null", SECTION_TIMEOUT_SEC).out.removeRootPrefix()
        val best = linkedMapOf<String, String>()
        // Нерозкрита зірочка означає лише те, що каталог закрито для застосунку: у shell доступ інший.
        (own.lines().filter { '*' !in it.substringBefore(" = ") } + shell.lines()).mapNotNull { line -> NODE.find(line)?.let { it.groupValues[1] to line } }.forEach { (path, line) ->
            val known = best[path]
            if (known == null || known.isEmptyNode()) best[path] = line
        }
        return if (best.isEmpty()) own else best.values.joinToString("\n")
    }

    /** Диски застосунку зазвичай не видно взагалі. */
    private fun shellOrOwn(command: String): String =
        (if (canUseShell()) ShizukuAccess.exec("{ $command; } 2>/dev/null", SECTION_TIMEOUT_SEC).out.removeRootPrefix() else "")
            .ifBlank { output(command) }

    private fun String.isEmptyNode() = endsWith(": denied") || endsWith(": not listed") || endsWith(" = ")

    private fun output(command: String): String {
        val quiet = "{ $command; } 2>/dev/null"
        val result =
            if (RootManager.rootState == true) RootManager.execRootIsolated(quiet, SECTION_TIMEOUT_SEC)
            else RootManager.execPlain(quiet, SECTION_TIMEOUT_SEC)
        return result.out.ifBlank { if (result.err == RootManager.ERR_TIMEOUT) "timeout" else "-" }.removeRootPrefix()
    }

    private fun String.removeRootPrefix() = if (root.isEmpty()) this else replace(root, "")

    /** Звіт потрібен саме тоді, коли щось зламалося, тож помилка в одному розділі не забирає решти. */
    private fun StringBuilder.section(title: String, content: StringBuilder.() -> Unit) {
        if (isNotEmpty()) appendLine()
        appendLine("== $title ==")
        // Повідомлення помилки може містити чужі назви, тож лишаємо тільки її вид.
        runCatching { content() }.onFailure { appendLine("failed: ${it.javaClass.simpleName}") }
    }

    companion object {
        val default = DiagnosticsReport(root = "")

        /** Режим, шлях, а далі значення або відмова. */
        private val NODE = Regex("^\\S+ (/.+?)(?: = |: denied$|: not listed$|: skipped$)")

        private const val MAX_VALUE = 600
        private const val SECTION_TIMEOUT_SEC = 40L
        private const val FILE_NAME = "craftforge-diagnostics.txt"

        private const val CPU = "/sys/devices/system/cpu"
        private const val KGSL = "/sys/class/kgsl/kgsl-3d0"

        private val SECTIONS = listOf(
            "CPU" to listOf(
                "$CPU/possible", "$CPU/online", "$CPU/cpu[0-9]*/online", "$CPU/cpu[0-9]*/cpu_capacity",
                "$CPU/cpufreq/policy*/related_cpus", "$CPU/cpufreq/policy*/cpuinfo_m*_freq",
                "$CPU/cpufreq/policy*/scaling_*", "$CPU/cpufreq/policy*/*/*rate_limit_us",
                "$CPU/cpufreq/policy*/*/hispeed*", "$CPU/cpufreq/boost",
                "/proc/ppm/enabled", "/proc/ppm/policy_status", "/proc/ppm/policy/hard_userlimit_max_cpu_freq", "/proc/ppm/dump_cluster_*_dvfs_table"
            ),
            "Scheduler" to listOf(
                "/proc/sys/kernel/sched_*", "/proc/sys/walt/*", "/proc/sys/walt/input_boost/*",
                "/sys/module/msm_performance/parameters/*", "/sys/module/cpu_boost/parameters/*", "$CPU/cpu_boost/*",
                "/sys/module/cpu_input_boost/parameters/*", "/proc/touch_boost/*",
                "/sys/kernel/ems/ego/coregroup*/*", "/sys/kernel/ems/energy_step/coregroup*/*", "/sys/module/msm_thermal/parameters/*"
            ),
            "GPU" to listOf(
                "/sys/class/devfreq/*/governor", "/sys/class/devfreq/*/available_*",
                "/sys/class/devfreq/*/*_freq",
                "$KGSL/gpu_model", "$KGSL/gpu_busy_percentage", "$KGSL/*pwrlevel*", "$KGSL/*_mhz", "$KGSL/idle_timer",
                "$KGSL/devfreq/adrenoboost", "/sys/module/adreno_idler/parameters/*",
                "/proc/gpufreq/*", "/proc/gpufreqv2/*", "/sys/kernel/gpu/*", "/sys/kernel/ged/hal/*", "/sys/class/misc/mali0/device/*governor*",
                "/sys/class/misc/mali0/device/*clock*", "/sys/class/misc/mali0/device/*freq*",
                "/sys/class/misc/mali0/device/power_policy"
            ),
            "Additional controls" to (kernelOptions.flatMap {
                when {
                    it.path.startsWith("queue/") -> listOf("/sys/block/sd*/${it.path}", "/sys/block/mmcblk*/${it.path}")
                    it.path.startsWith("zram/") -> listOf("/sys/block/zram*/${it.leaf}")
                    it.path == CORE_CTL -> listOf("$CPU/cpu[0-9]*/core_ctl/*")
                    // Уже є в переліку всього каталогу.
                    it.path == CORE_CTL_MIN -> emptyList()
                    it.path == WRITE_BOOSTER -> listOf("/sys/class/scsi_host/host*/device/../wb_on")
                    it.path == IDLE_GOVERNOR -> listOf("$CPU/cpuidle/*")
                    else -> it.allPaths
                }
            } + listOf("$CPU/cpufreq/schedutil/*rate_limit_us", "$BUS_DCVS/*/*_freq", "$BUS_DCVS/*/available_frequencies",
                "/sys/block/zram*/max_comp_streams",
                "/sys/kernel/debug/zsmalloc/zram*/classes", "/sys/block/zram*/bd_stat",
                "/proc/sys/net/ipv6/conf/*/disable_ipv6", "/dev/cpuset/*/cpuset.cpus")),
            "Storage queues" to listOf(
                "/sys/block/sd*/queue/scheduler", "/sys/block/sd*/queue/read_ahead_kb", "/sys/block/sd*/queue/nr_requests",
                "/sys/block/mmcblk*/queue/scheduler", "/sys/block/mmcblk*/queue/read_ahead_kb",
                "/sys/block/mmcblk*/queue/nr_requests", "/sys/block/dm-*/queue/read_ahead_kb"
            ),
            "Memory" to listOf(
                "/sys/block/zram*/comp_algorithm", "/sys/block/zram*/disksize", "/sys/block/zram*/mm_stat", "/sys/block/zram*/mem_used_total",
                "/sys/block/zram*/recomp_algorithm", "/sys/block/zram*/algorithm_params",
                "/sys/block/zram*/writeback_limit*", "/sys/block/zram*/backing_dev", "/proc/swaps", "/proc/meminfo", "/sys/kernel/mm/lru_gen/enabled",
                "/sys/block/zram*/use_dedup", "/dev/memcg/memory.swappiness", "/dev/memcg/*/memory.swappiness", "/sys/module/process_reclaim/parameters/*",
                "/proc/sys/vm/swappiness", "/proc/sys/vm/page-cluster", "/proc/sys/vm/vfs_cache_pressure",
                "/proc/sys/vm/watermark_scale_factor", "/proc/sys/vm/dirty_*"
            ),
            "Network" to listOf(
                "/proc/sys/net/ipv4/tcp_congestion_control", "/proc/sys/net/ipv4/tcp_available_congestion_control", "/proc/sys/net/ipv4/tcp_fastopen",
                "/proc/sys/net/ipv4/tcp_ecn", "/proc/sys/net/ipv4/tcp_window_scaling"
            ),
            "Thermal" to listOf("/sys/class/thermal/thermal_zone*/type", "/sys/class/thermal/thermal_zone*/temp"),
            "Battery" to listOf(
                "/sys/class/power_supply/*/type", "/sys/class/power_supply/*/current_now",
                "/sys/class/power_supply/*/voltage_now", "/sys/class/power_supply/*/charge_full*",
                "/sys/class/power_supply/*/cycle_count"
            ),
            "Charging control" to ChargeLimiter.PATHS,
            "Task groups" to listOf("/dev/cpuctl/*/cpu.uclamp.*", "/dev/cpuset/*/cpus", "/dev/stune/*/schedtune.*")
        )

        /** Створює звіт і повертає намір, яким користувач сам обирає, куди його надіслати. */
        suspend fun shareIntent(context: Context): Intent = withContext(Dispatchers.IO) {
            shareText(context, FILE_NAME, default.build(context))
        }

        /** Текст файлом: у саме повідомлення довгий журнал не вміщується. */
        fun shareText(context: Context, name: String, text: String): Intent {
            val folder = File(context.cacheDir, "diagnostics").apply { mkdirs() }
            val file = File(folder, name).apply { writeText(text) }
            val uri = FileProvider.getUriForFile(context, "${context.packageName}.files", file)
            val send = Intent(Intent.ACTION_SEND)
                .setType("text/plain")
                .putExtra(Intent.EXTRA_STREAM, uri)
                .putExtra(Intent.EXTRA_SUBJECT, "CraftForge: ${Build.MODEL}")
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            // Дозвіл на читання система передає обраному застосунку саме через clipData.
            send.clipData = ClipData.newRawUri("", uri)
            return Intent.createChooser(send, null).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
    }
}
