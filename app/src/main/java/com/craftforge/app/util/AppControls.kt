package com.craftforge.app.util

import android.content.Context
import android.os.Process
import com.craftforge.app.shell.Privileged

/** Як часто система дозволяє застосункові прокидатися у фоні. Число — рівень, яким його називає Android. */
enum class StandbyBucket(val level: Int, internal val argument: String) {
    ACTIVE(10, "active"), WORKING_SET(20, "working_set"), FREQUENT(30, "frequent"), RARE(40, "rare"), RESTRICTED(45, "restricted")
}

/**
 * @param bucket null — рівень невідомий або система звільнила застосунок від обмежень.
 * @param isDataRestricted null — прошивка про обмеження мобільних даних не повідомила.
 */
data class AppControlState(val bucket: StandbyBucket?, val isDataRestricted: Boolean?)

/** Дії над застосунками, для яких вистачає прав shell. Викликати поза головним потоком. */
class AppControls internal constructor(private val app: Context, private val exec: (String) -> RootManager.CmdResult) {
    private val user = Process.myUid() / SystemApps.USER_RANGE

    /** @return null, якщо змінювати ці застосунки не можна: без них телефон не працює як слід. */
    fun read(packages: List<String>): AppControlState? {
        if (packages.isEmpty() || isProtected(packages)) return null
        return AppControlState(buckets(packages)?.firstOrNull(), uid(packages)?.let { id -> restrictedUids()?.contains(id) })
    }

    /** Кожна дія повертає null у разі успіху або причину відмови. */
    fun stop(packages: List<String>): String? = guarded(packages) {
        val result = exec(packages.joinToString(" && ") { "am force-stop --user $user ${RootManager.shellQuote(it)} 2>&1" })
        if (result.ok) null else reason(result)
    }

    fun setBucket(packages: List<String>, bucket: StandbyBucket): String? = guarded(packages) {
        val result = exec(packages.joinToString("; ") { "am set-standby-bucket --user $user ${RootManager.shellQuote(it)} ${bucket.argument} 2>&1" })
        if (buckets(packages)?.all { it == bucket } == true) null else reason(result)
    }

    /** Діє на тарифіковані мережі, тобто передусім на мобільну, і лише поки застосунок закрито. */
    fun setDataRestricted(packages: List<String>, on: Boolean): String? = guarded(packages) {
        val id = uid(packages) ?: return@guarded "package not found"
        val result = exec("cmd netpolicy ${if (on) "add" else "remove"} $DATA_LIST $id 2>&1")
        if (restrictedUids()?.contains(id) == on) null else reason(result)
    }

    private fun guarded(packages: List<String>, action: () -> String?): String? =
        if (packages.isEmpty() || isProtected(packages)) "protected" else action()

    private fun isProtected(packages: List<String>) = SystemApps(app).protectedAmong(packages).isNotEmpty()

    /** Застосунки зі списку мають спільний номер. */
    private fun uid(packages: List<String>): Int? = runCatching { app.packageManager.getPackageUid(packages.first(), 0) }.getOrNull()

    /** @return null, якщо відповіді немає хоча б для одного застосунку. */
    private fun buckets(packages: List<String>): List<StandbyBucket?>? {
        val levels = exec(packages.joinToString("; ") { "am get-standby-bucket --user $user ${RootManager.shellQuote(it)}" })
            .out.lines().mapNotNull { it.trim().toIntOrNull() }
        return if (levels.size != packages.size) null else levels.map { level -> StandbyBucket.entries.firstOrNull { it.level == level } }
    }

    private fun restrictedUids(): Set<Int>? = exec("cmd netpolicy list $DATA_LIST").let { if (it.ok) parseUids(it.out) else null }

    private fun reason(result: RootManager.CmdResult) =
        result.out.lineSequence().firstOrNull { it.isNotBlank() }?.trim()?.take(200) ?: result.err.ifBlank { "code ${result.code}" }

    companion object {
        private const val DATA_LIST = "restrict-background-blacklist"
        private val UIDS = Regex("UIDs: *(none|[\\d ]+)", RegexOption.IGNORE_CASE)

        /** `Restrict background blacklisted UIDs: 10123 10200` або `none`. */
        internal fun parseUids(out: String): Set<Int>? {
            val list = UIDS.find(out)?.groupValues?.get(1) ?: return null
            return list.split(' ').mapNotNull { it.toIntOrNull() }.toSet()
        }

        fun open(context: Context) = AppControls(context.applicationContext) { Privileged.exec(it) }
    }
}
