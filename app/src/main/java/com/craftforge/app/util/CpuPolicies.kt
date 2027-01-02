package com.craftforge.app.util

/**
 * Кластер очима cpufreq.
 *
 * @param id номер policy: під ним застосунок зберігає межі частоти.
 * @param speed потужність для порівняння; найменша — в ощадного кластера.
 * @param frequencies у кГц за зростанням; порожньо, якщо ядро таблиці не показує.
 */
data class CpuPolicy(val id: Int, val cores: List<Int>, val speed: Long, val frequencies: List<Long>)

/** Кластери від найощаднішого. Викликати поза головним потоком. */
internal fun cpuPolicies(root: String = ""): List<CpuPolicy> {
    val cpu = "$root/sys/devices/system/cpu"
    val folders = RootManager.execRoot("ls -d ${RootManager.shellQuote("$cpu/cpufreq")}/policy*").out.lines().filter { POLICY.containsMatchIn(it) }
    val found = folders.mapNotNull { folder ->
        fun read(path: String) = RootManager.readNode(path)?.trim()
        val cores = NodeValues.parseCpuList(read("$folder/related_cpus").orEmpty()).ifEmpty { return@mapNotNull null }
        val frequencies = NodeValues.options(read("$folder/scaling_available_frequencies").orEmpty()).mapNotNull { it.toLongOrNull() }.filter { it > 0 }.distinct().sorted()
        val highest = read("$folder/cpuinfo_max_freq")?.toLongOrNull() ?: frequencies.lastOrNull() ?: 0L
        val id = folder.substringAfterLast("policy").toInt()
        CpuPolicy(id, cores, highest, frequencies) to read("$cpu/cpu${cores.first()}/cpu_capacity")?.toLongOrNull()
    }
    // Однакова потужність означає, що ядро її не знає: тоді порівнюємо за найвищою частотою.
    val capacities = found.map { it.second }
    val isKnown = capacities.all { it != null && it > 0 } && capacities.distinct().size > 1
    return found.map { (policy, capacity) -> if (isKnown && capacity != null) policy.copy(speed = capacity) else policy }
        .sortedWith(compareBy({ it.speed }, { it.cores.first() }))
}

/**
 * Значення твіка для вузла: пара «ощадний решта» дає кожному кластеру своє. Спільному вузлу дістається
 * перше, бо від нього залежать і ощадні ядра.
 */
internal fun valueFor(node: String, value: String, policies: () -> List<CpuPolicy>): String {
    val (little, rest) = value.split(' ').takeIf { it.size == 2 } ?: return value
    val policy = POLICY_ID.find(node)?.groupValues?.get(1)?.toIntOrNull() ?: return little
    val known = policies()
    return if (known.size < 2 || policy in known.first().cores) little else rest
}

private val POLICY_ID = Regex("/policy(\\d+)/")
private val POLICY = Regex("/policy\\d+$")

/** Прискорення від дотику стосується лише ощадних ядер: так роблять і самі виробники. */
internal object InputBoost {
    /** Заводські значення Snapdragon лежать між половиною й чотирма п'ятими найвищої частоти. */
    private val SHARES = listOf(50, 65, 80)

    /** @param percent частка найвищої частоти; береться найближча доступна, не нижча. */
    fun frequency(policies: List<CpuPolicy>, percent: Int): Long? =
        policies.firstOrNull()?.frequencies?.let { table -> table.firstOrNull { it * 100 >= table.last() * percent } }

    /** `cpu_boost` приймає пари «ядро:частота», WALT — по числу на кожне ядро. */
    fun value(frequency: Long, current: String, policies: List<CpuPolicy>): String? {
        val isPairs = ':' in current
        if (frequency == 0L && isPairs) return "0"
        val little = policies.firstOrNull()?.cores ?: return null
        if (isPairs) return "${little.first()}:$frequency"
        val columns = NodeValues.options(current).size.takeIf { it > 1 } ?: return null
        return (0 until columns).joinToString(" ") { if (it in little) "$frequency" else "0" }
    }

    fun choices(path: String): List<String> {
        val current = RootManager.readNode(path) ?: return emptyList()
        val policies = cpuPolicies(path.substringBefore(if ("/proc/" in path) "/proc/" else "/sys/"))
        return (listOf(0L) + SHARES.mapNotNull { frequency(policies, it) }).distinct().mapNotNull { value(it, current, policies) }
    }

    /** Найвища частота з будь-якого вигляду. */
    fun frequencyOf(raw: String): Long? = NodeValues.options(raw).mapNotNull { it.substringAfter(':').toLongOrNull() }.maxOrNull()
}
