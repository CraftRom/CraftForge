package com.craftforge.app.util

import android.content.Context
import android.os.Process
import com.craftforge.app.shell.Privileged
import java.util.Locale
import kotlin.math.roundToInt

/** Як часто система дозволяє застосункові прокидатися у фоні. Число — рівень, яким його називає Android. */
enum class StandbyBucket(val level: Int, internal val argument: String) {
    ACTIVE(10, "active"), WORKING_SET(20, "working_set"), FREQUENT(30, "frequent"), RARE(40, "rare"), RESTRICTED(45, "restricted")
}

/** Режим гри, як його називає `cmd game`. */
enum class GameMode(internal val argument: String) {
    STANDARD("standard"), PERFORMANCE("performance"), BATTERY("battery"), CUSTOM("custom")
}

/**
 * @param available режими, які для цієї гри дозволяє прошивка; [GameMode.CUSTOM] є лише носієм роздільності.
 * @param scalePercent роздільність, з якою гра малює зараз; 100 — повна.
 */
data class GameState(val mode: GameMode, val available: Set<GameMode>, val scalePercent: Int)

/**
 * @param bucket null — рівень невідомий або система звільнила застосунок від обмежень.
 * @param isDataRestricted null — прошивка про обмеження мобільних даних не повідомила.
 * @param game null — не гра або Android до 14: там система не каже, який режим зараз діє.
 */
data class AppControlState(val bucket: StandbyBucket?, val isDataRestricted: Boolean?, val game: GameState? = null)

/** Дії над застосунками, для яких вистачає прав shell. Викликати поза головним потоком. */
class AppControls internal constructor(private val app: Context, private val exec: (String) -> RootManager.CmdResult) {
    private val user = Process.myUid() / SystemApps.USER_RANGE

    /** @return null, якщо змінювати ці застосунки не можна: без них телефон не працює як слід. */
    fun read(packages: List<String>): AppControlState? {
        if (packages.isEmpty() || isProtected(packages)) return null
        return AppControlState(buckets(packages)?.firstOrNull(), uid(packages)?.let { id -> restrictedUids()?.contains(id) }, game(packages))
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

    fun setGameMode(packages: List<String>, mode: GameMode): String? = guarded(packages) {
        val result = exec("cmd game mode --user $user ${mode.argument} ${RootManager.shellQuote(packages.first())} 2>&1")
        if (game(packages)?.mode == mode) null else reason(result)
    }

    /** Меншу роздільність Android дозволяє лише у власному режимі, тож він замінює продуктивний чи ощадний. */
    fun setGameScale(packages: List<String>, percent: Int): String? = guarded(packages) {
        val name = RootManager.shellQuote(packages.first())
        // Без цього ігрова служба скинула б частоту кадрів, задану в системній панелі.
        val fps = customConfig(packages.first())?.fps?.takeIf { it > 0 }?.let { " --fps $it" }.orEmpty()
        val scale = if (percent >= FULL) "disable" else "0.%02d".format(Locale.ROOT, percent)
        val leave = if (percent >= FULL && fps.isEmpty()) " && cmd game mode --user $user ${GameMode.STANDARD.argument} $name 2>&1" else ""
        val result = exec("cmd game set --user $user --downscale $scale$fps $name 2>&1$leave")
        if (game(packages)?.scalePercent == percent) null else reason(result)
    }

    private fun game(packages: List<String>): GameState? {
        val name = packages.singleOrNull() ?: return null
        val (mode, available) = parseGameModes(exec("cmd game list-modes ${RootManager.shellQuote(name)} 2>&1").out) ?: return null
        val scale = if (mode == GameMode.CUSTOM) customConfig(name)?.scalePercent else null
        return GameState(mode, available, scale ?: FULL)
    }

    private fun customConfig(name: String) = parseCustomConfig(exec("cmd game list-configs ${RootManager.shellQuote(name)} 2>&1").out)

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

    internal data class CustomGameConfig(val scalePercent: Int, val fps: Int)

    companion object {
        private const val FULL = 100
        private val GAME_MODES = Regex("current mode: (\\w+), available game modes: \\[([\\w,]*)]")
        private val CUSTOM_CONFIG = Regex("\\[Game Mode:4,Scaling:(-?[\\d.]+),[^]]*?Fps:(\\d+)")

        /** `x.game current mode: standard, available game modes: [standard,performance,custom]`; до Android 14 такої команди немає. */
        internal fun parseGameModes(out: String): Pair<GameMode, Set<GameMode>>? {
            val (current, available) = GAME_MODES.find(out)?.destructured ?: return null
            fun mode(name: String) = GameMode.entries.firstOrNull { it.argument == name }
            // Для решти застосунків режим завжди unsupported.
            return (mode(current) ?: return null) to available.split(',').mapNotNull(::mode).toSet()
        }

        /** `4=[Game Mode:4,Scaling:0.7,Use Angle:false,Fps:0,Loading Boost Duration:-1]`; від'ємне значення — повна роздільність. */
        internal fun parseCustomConfig(out: String): CustomGameConfig? {
            val (scale, fps) = CUSTOM_CONFIG.find(out)?.destructured ?: return null
            val ratio = scale.toFloatOrNull() ?: return null
            return CustomGameConfig(if (ratio > 0) (ratio * FULL).roundToInt().coerceAtMost(FULL) else FULL, fps.toIntOrNull() ?: 0)
        }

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
