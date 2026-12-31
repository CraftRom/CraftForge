package com.craftforge.app.util

/**
 * На MediaTek із ядрами 4.14–4.19 (Helio G95, Dimensity 1100) межі CPU зводить докупи модуль PPM і сам переписує
 * `scaling_*_freq`, тож записане туди зникає. Щоб межа лишалася, задаємо її і в PPM. Обмеження від нагріву й
 * батареї там важать більше за користувацькі, тому захист діє й далі.
 */
internal object PpmLimits {
    private val LIMIT = Regex("(.*)/sys/devices/system/cpu/cpufreq/policy(\\d+)/scaling_(min|max)_freq")
    private const val NO_LIMIT = "-1"
    private const val SPLIT = "--"

    /** Кластер, як його описує cpufreq або сам PPM. */
    private data class Range(val id: Int, val min: Long, val max: Long)

    private fun node(root: String, bound: String) = "$root/proc/ppm/policy/hard_userlimit_${bound}_cpu_freq"

    fun controls(path: String): Boolean = LIMIT.matchEntire(path)?.let { match ->
        val (root, _, bound) = match.destructured
        RootManager.nodeExists(node(root, bound))
    } == true

    /** Команда для PPM; null, якщо його немає або не можна певно сказати, котрий там цей кластер. */
    fun command(path: String, value: String): String? {
        if (!controls(path)) return null
        val (root, policy, bound) = LIMIT.matchEntire(path)?.destructured ?: return null
        val (policies, clusters) = ranges(root)
        val index = policies.indexOfFirst { it.id == policy.toInt() }
        // Номери йдуть за порядком ядер, але з вимкненим кластером порядок зсувається, тож звіряємо й частоти.
        if (index < 0 || policies.size != clusters.size) return null
        val own = policies[index]
        val cluster = clusters[index]
        if (own.min != cluster.min || own.max != cluster.max) return null
        // Край таблиці означає, що користувач нічого не обмежує.
        val edge = if (bound == "max") own.max else own.min
        val limit = if (value.toLongOrNull() == edge) NO_LIMIT else value
        return "printf %s ${RootManager.shellQuote("${cluster.id} $limit")} > ${RootManager.shellQuote(node(root, bound))}"
    }

    private fun ranges(root: String): Pair<List<Range>, List<Range>> {
        val cpufreq = RootManager.shellQuote("$root/sys/devices/system/cpu/cpufreq")
        val ppm = RootManager.shellQuote("$root/proc/ppm")
        val out = RootManager.execRoot(
            "for d in $cpufreq/policy*; do echo \"\${d##*/policy} \$(cat \"\$d/cpuinfo_min_freq\") \$(cat \"\$d/cpuinfo_max_freq\")\"; done; echo $SPLIT; " +
                "for f in $ppm/dump_cluster_*_dvfs_table; do n=\${f##*/dump_cluster_}; echo \"\${n%%_*} \$(cat \"\$f\")\"; done"
        ).out
        fun parse(text: String) = text.lines().mapNotNull { line ->
            val numbers = NodeValues.options(line).mapNotNull(String::toLongOrNull)
            val frequencies = numbers.drop(1)
            if (frequencies.isEmpty()) null else Range(numbers[0].toInt(), frequencies.min(), frequencies.max())
        }.sortedBy { it.id }
        return parse(out.substringBefore(SPLIT)) to parse(out.substringAfter(SPLIT, ""))
    }
}
