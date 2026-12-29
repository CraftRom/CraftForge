package com.craftforge.app.util

import android.content.Context
import android.content.pm.PackageManager
import android.os.Process
import com.craftforge.app.shell.Privileged
import java.util.Locale

/**
 * @param packages застосунки зі спільним номером: система рахує їх разом, тож і обмежуємо разом. Порожньо для самої системи.
 * @param mah витрачено від останнього заряджання; null — система про застосунок не повідомила.
 * @param isProtected без нього телефон не працює як слід, тож обмежувати не даємо.
 */
data class AppPower(
    val name: String?, val packages: List<String>, val mah: Double?, val share: Double?, val isRestricted: Boolean, val isProtected: Boolean
) {
    val key: String get() = packages.firstOrNull().orEmpty()
}

/**
 * Скільки батареї витрачають застосунки, за підрахунками самого Android, і заборона їхньої фонової роботи — та сама,
 * що й «Обмежено» в налаштуваннях системи. Потрібні права shell. Викликати поза головним потоком.
 */
class AppPowerStats internal constructor(private val app: Context, private val exec: (String) -> RootManager.CmdResult) {
    private val packages: PackageManager = app.packageManager
    private val user = Process.myUid() / SystemApps.USER_RANGE

    /** @return null, якщо система не віддала даних. */
    fun list(): List<AppPower>? {
        val usage = USAGE_COMMANDS.firstNotNullOfOrNull { command -> parse(exec("$command | grep -iE '^ *(uid |capacity)'").out).takeIf { it.byUid.isNotEmpty() } }
        val restricted = restricted() ?: return null
        val total = usage?.total ?: 0.0
        fun share(mah: Double) = if (total > 0) mah / total else null

        val (system, apps) = usage?.byUid.orEmpty().entries.partition { it.key < Process.FIRST_APPLICATION_UID }
        val found = apps.filter { it.key / SystemApps.USER_RANGE == user }.mapNotNull { (uid, mah) ->
            val names = packages.getPackagesForUid(uid)?.sorted().orEmpty()
            // Витрату видаленого застосунку система ще пам'ятає, але назвати його вже не може.
            if (names.isEmpty()) null else (if (names.size > 1) names.sortedBy { packages.getLaunchIntentForPackage(it) == null } else names) to mah
        }
        // Один раз на весь список: що зараз потрібне телефону, з'ясовує десяток запитів до системи.
        val needed = SystemApps(app).protectedAmong(found.flatMap { it.first } + restricted)
        val own = found.map { (names, mah) -> describe(names, mah, share(mah), restricted, needed) }
        val listed = own.flatMap { it.packages }.toSet()
        val others = restricted.filter { it !in listed && label(it) != null }.map { describe(listOf(it), null, null, restricted, needed) }
        val systemMah = system.sumOf { it.value }
        val android = if (systemMah > 0) listOf(AppPower(null, emptyList(), systemMah, share(systemMah), isRestricted = false, isProtected = true)) else emptyList()
        return (own + others.sortedBy { it.name } + android).sortedByDescending { it.mah ?: -1.0 }
    }

    private fun describe(names: List<String>, mah: Double?, share: Double?, restricted: Set<String>, needed: Set<String>) = AppPower(
        name = label(names.first()) ?: names.first(), packages = names, mah = mah, share = share,
        isRestricted = names.any(restricted::contains), isProtected = names.any(needed::contains)
    )

    private fun label(name: String): String? = runCatching { packages.getApplicationInfo(name, 0).loadLabel(packages).toString() }.getOrNull()

    /** @return null у разі успіху або причину відмови. */
    fun setRestricted(target: AppPower, on: Boolean): String? {
        if (on && (target.packages.isEmpty() || SystemApps(app).protectedAmong(target.packages).isNotEmpty())) return "protected"
        val mode = if (on) "ignore" else "default"
        val result = exec(target.packages.joinToString("; ") { "cmd appops set --user $user ${RootManager.shellQuote(it)} $OP $mode 2>&1" })
        val now = restricted() ?: return result.err.ifBlank { "code ${result.code}" }
        if (target.packages.all { (it in now) == on }) return null
        return result.out.lineSequence().firstOrNull { it.isNotBlank() }?.take(200) ?: "code ${result.code}"
    }

    private fun restricted(): Set<String>? {
        val result = exec("cmd appops query-op --user $user $OP ignore")
        if (!result.ok) return null
        return result.out.lines().map { it.trim() }.filterTo(mutableSetOf()) { PACKAGE.matches(it) }
    }

    internal data class Usage(val byUid: Map<Int, Double>, val total: Double)

    companion object {
        private const val OP = "RUN_ANY_IN_BACKGROUND"
        private val PACKAGE = Regex("[A-Za-z0-9_]+(\\.[A-Za-z0-9_]+)+")

        /** Короткий підсумок є з Android 12, але прошивка може його не знати; тоді беремо його з повного звіту. */
        private val USAGE_COMMANDS = listOf("dumpsys batterystats --usage", "dumpsys batterystats --charged")

        private val UID = Regex("^\\s*uid (?:u(\\d+)a(\\d+)|(\\d+)): ([\\d.]+)(?=\\s|$)", RegexOption.IGNORE_CASE)
        private val DRAIN = Regex("computed drain: ([\\d.]+)", RegexOption.IGNORE_CASE)

        fun open(context: Context) = AppPowerStats(context.applicationContext) { Privileged.execLong(it, timeoutSec = 30) }

        /** `UID u0a123: 45.6 fg: 12 ...`; той самий номер далі в звіті вже про інше, тож діє перший рядок. */
        internal fun parse(out: String): Usage {
            val byUid = linkedMapOf<Int, Double>()
            for (line in out.lineSequence()) {
                val (user, id, plain, value) = UID.find(line)?.destructured ?: continue
                val uid = if (plain.isNotEmpty()) plain.toIntOrNull() else {
                    val base = user.toIntOrNull() ?: continue
                    id.toIntOrNull()?.let { base * SystemApps.USER_RANGE + Process.FIRST_APPLICATION_UID + it }
                } ?: continue
                byUid.putIfAbsent(uid, value.toDoubleOrNull() ?: continue)
            }
            val sum = byUid.values.sum()
            // Обчислена витрата містить ще й екран та зв'язок, яких не приписано жодному застосунку.
            return Usage(byUid, maxOf(DRAIN.find(out)?.groupValues?.get(1)?.toDoubleOrNull() ?: 0.0, sum))
        }

        fun format(mah: Double): String = if (mah < 10) "%.1f".format(Locale.getDefault(), mah) else "%.0f".format(Locale.getDefault(), mah)
    }
}
