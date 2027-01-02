package com.craftforge.app.util

import android.content.SharedPreferences

/**
 * Єдиний опис твіків планувальника: де лежить вузол і під яким ключем збережено вибір. Екран, рушій та
 * служба беруть усе звідси.
 *
 * @param nodes шляхи за пріоритетом; працює перший, у який можна записати. На ядрах Qualcomm 5.10+
 * параметри WALT переїхали з `/proc/sys/kernel` до `/proc/sys/walt`.
 * @param prefKeys перший ключ чинний, решта лишилися від старих версій застосунку.
 * @param governorNodes файли в каталозі активного governor-а кожного кластера. Назви governor-ів не
 * перелічуємо: ті самі затримки мають і `walt`, `sched_pixel`, `sugov_ext`, і саморобні в кастомних ядрах.
 */
enum class CpuTweak(
    val prefKeys: List<String>,
    val nodes: List<String> = emptyList(),
    val governorNodes: List<String> = emptyList()
) {
    EAS(
        prefKeys = listOf("saved_eas_enable"),
        nodes = listOf("/proc/sys/kernel/sched_energy_aware", "/proc/sys/kernel/sched_energy_aware_enabled")
    ),
    SCHED_BOOST(
        prefKeys = listOf("saved_sched_boost"),
        nodes = listOf("/proc/sys/kernel/sched_boost", "/proc/sys/walt/sched_boost", "/proc/sys/kernel/sched_boost_enabled")
    ),
    UP_MIGRATE(
        prefKeys = listOf("saved_up_migrate", "saved_sched_upmigrate"),
        nodes = listOf("/proc/sys/kernel/sched_upmigrate", "/proc/sys/walt/sched_upmigrate", "/proc/sys/kernel/sched_upmigrate_pct")
    ),
    DOWN_MIGRATE(
        prefKeys = listOf("saved_down_migrate", "saved_sched_downmigrate"),
        nodes = listOf("/proc/sys/kernel/sched_downmigrate", "/proc/sys/walt/sched_downmigrate", "/proc/sys/kernel/sched_downmigrate_pct")
    ),
    /** WALT від 5.15: окремі пороги для пов'язаних потоків застосунку. Це не відсотки: 1024 — усе ядро, більше число — нижчий поріг. */
    EARLY_UP_MIGRATE(
        prefKeys = listOf("saved_early_up_migrate"),
        nodes = listOf("/proc/sys/walt/sched_early_upmigrate")
    ),
    EARLY_DOWN_MIGRATE(
        prefKeys = listOf("saved_early_down_migrate"),
        nodes = listOf("/proc/sys/walt/sched_early_downmigrate")
    ),
    /** WALT: коли на швидкі ядра переходить уся група потоків активного застосунку. Понад 100 означає кілька ядер разом. */
    GROUP_UP_MIGRATE(
        prefKeys = listOf("saved_group_up_migrate"),
        nodes = listOf("/proc/sys/kernel/sched_group_upmigrate", "/proc/sys/walt/sched_group_upmigrate")
    ),
    GROUP_DOWN_MIGRATE(
        prefKeys = listOf("saved_group_down_migrate"),
        nodes = listOf("/proc/sys/kernel/sched_group_downmigrate", "/proc/sys/walt/sched_group_downmigrate")
    ),
    /** `/proc/sys/walt/sched_init_task_load` сюди не належить: він приймає пару «PID значення» для однієї задачі. */
    INIT_TASK_UTIL(
        prefKeys = listOf("saved_init_task_util_raw", "saved_init_task_util"),
        nodes = listOf(
            "/proc/sys/kernel/sched_initial_task_util",
            "/proc/sys/kernel/sched_init_task_load"
        )
    ),
    AUTOGROUP(
        prefKeys = listOf("saved_autogroup"),
        nodes = listOf("/proc/sys/kernel/sched_autogroup_enabled")
    ),
    CAPACITY_MARGIN(
        prefKeys = listOf("saved_capacity_margin"),
        nodes = listOf("/proc/sys/kernel/sched_capacity_margin_up")
    ),
    UP_RATE_LIMIT(
        prefKeys = listOf("saved_schedutil_up_rate", "saved_sched_uprate"),
        nodes = listOf("/sys/devices/system/cpu/cpufreq/schedutil/up_rate_limit_us"),
        governorNodes = listOf("up_rate_limit_us")
    ),
    SHARED_RATE_LIMIT(
        prefKeys = listOf("saved_schedutil_shared_rate"),
        nodes = listOf("/sys/devices/system/cpu/cpufreq/schedutil/rate_limit_us"),
        governorNodes = listOf("rate_limit_us")
    ),
    DOWN_RATE_LIMIT(
        prefKeys = listOf("saved_schedutil_down_rate"),
        nodes = listOf("/sys/devices/system/cpu/cpufreq/schedutil/down_rate_limit_us"),
        governorNodes = listOf("down_rate_limit_us")
    ),
    INTERACTIVE_HISPEED(
        prefKeys = listOf("saved_interactive_hispeed_khz", "saved_interactive_hispeed"),
        nodes = listOf(
            "/sys/devices/system/cpu/cpufreq/interactive/hispeed_freq",
            "/sys/devices/system/cpu/cpufreq/policy0/interactive/hispeed_freq",
            "/sys/devices/system/cpu/cpufreq/policy4/interactive/hispeed_freq",
            "/sys/devices/system/cpu/cpufreq/policy6/interactive/hispeed_freq",
            "/sys/devices/system/cpu/cpu0/cpufreq/interactive/hispeed_freq"
        )
    ),
    TOUCH_BOOST(
        prefKeys = listOf("saved_touchboost"),
        nodes = listOf(
            "/sys/module/msm_performance/parameters/touchboost",
            "/sys/module/performance/parameters/touchboost",
            "/sys/module/cpu_boost/parameters/input_boost_enabled",
            "/sys/module/cpu_input_boost/parameters/enabled",
            "/proc/sys/kernel/pnpmgr/touch_boost_enabled",
            // MediaTek від 6.1.
            "/proc/touch_boost/enable"
        )
    ),
    THERMAL(
        prefKeys = listOf("saved_thermal"),
        nodes = listOf(
            "/sys/module/msm_thermal/core_control/enabled",
            "/sys/module/msm_thermal/parameters/enabled",
            "/sys/module/thermal_core/parameters/enabled",
            "/sys/module/msm_thermal/parameters/core_control"
        )
    );

    /** Поріг переходу між кластерами: вузол має по стовпчику на кожен перехід. */
    val isThreshold: Boolean get() = ThresholdPair.entries.any { this == it.low || this == it.high }

    /**
     * Ядро 6.12 (Snapdragon 8 Elite Gen 5) має або загальні пороги, або окремі для груп задач: перше ж звернення до
     * одних, навіть читання, закриває інші до перезавантаження. Тому загальних там не чіпаємо взагалі.
     */
    internal fun usableNodes(root: String = ""): List<String> =
        if (isThreshold && RootManager.nodeExists(root + GROUP_THRESHOLDS)) emptyList() else nodes

    /** Існує, лише поки активний відповідний governor. */
    val dependsOnGovernor: Boolean get() = governorNodes.isNotEmpty() || this == INTERACTIVE_HISPEED

    internal fun activePaths(clusters: List<CpuCluster>, root: String = ""): List<String> {
        val active = clusters.mapNotNull { cluster ->
            val governor = cluster.govPath?.let { RootManager.readNode(it, true) } ?: return@mapNotNull null
            val matching = if (this == INTERACTIVE_HISPEED) {
                listOf("interactive/hispeed_freq").filter { governor == "interactive" }
            } else {
                governorNodes.map { "$governor/$it" }
            }
            if (matching.isEmpty()) return@mapNotNull null
            val local = matching.map { "${cluster.policyPath}/$it" }.firstOrNull { RootManager.nodeExists(it, true) }
            local ?: matching.map { "$root/sys/devices/system/cpu/cpufreq/$it" }.firstOrNull { RootManager.nodeExists(it) }
        }
        return active.distinct()
    }

    fun saved(prefs: SharedPreferences): String? =
        if (this == THERMAL) null else prefKeys.firstNotNullOfOrNull { key -> prefs.getString(key, null)?.trim()?.takeIf { it.isNotEmpty() } }

    fun save(editor: SharedPreferences.Editor, value: String) {
        editor.putString(prefKeys.first(), value)
    }

    companion object {
        internal const val GROUP_THRESHOLDS = "/proc/sys/walt/cluster0/sched_topapp_updownmigrate"
    }
}

/**
 * Два пороги, які ядро звіряє між собою після кожного запису: у кожному стовпчику [low] + [gap] <= [high].
 * Ранні пороги записані оберненим числом, тож там меншим є саме поріг переходу вгору, і рівними вони бути не можуть.
 */
internal enum class ThresholdPair(val low: CpuTweak, val high: CpuTweak, val gap: Int) {
    COMMON(low = CpuTweak.DOWN_MIGRATE, high = CpuTweak.UP_MIGRATE, gap = 0),
    EARLY(low = CpuTweak.EARLY_UP_MIGRATE, high = CpuTweak.EARLY_DOWN_MIGRATE, gap = 1),
    GROUP(low = CpuTweak.GROUP_DOWN_MIGRATE, high = CpuTweak.GROUP_UP_MIGRATE, gap = 0);

    companion object {
        private const val FULL = 1024

        /** 95 % -> 1077: так само округлює ядро у своїх типових значеннях. */
        fun margin(percent: Int): String = (FULL * 100 / percent).toString()

        /** `1077 1077` -> `95 95`. */
        fun percents(raw: String): String = NodeValues.options(raw).joinToString(" ") { margin ->
            margin.toIntOrNull()?.takeIf { it > 0 }?.let { ((FULL * 100 + it / 2) / it).toString() } ?: margin
        }
    }
}
