package com.craftforge.app.util

import android.content.Context

/**
 * Інструмент, який надав root.
 *
 * @param managers встановлені застосунки-менеджери. KernelSU та його відгалуження відповідають однаково,
 * тож назву відгалуження видно лише за ними.
 */
data class RootTool(val name: String, val version: String, val code: String, val managers: List<Manager>) {

    data class Manager(val name: String, val packageName: String, val version: String)

    companion object {
        internal const val SHIZUKU = "Shizuku"

        private enum class Kind(val title: String, val mark: String) {
            MAGISK("Magisk", "magisk"), KERNELSU("KernelSU", "kernelsu"), APATCH("APatch", "apatch"), SUPERSU("SuperSU", "supersu")
        }

        private class Known(val kind: Kind, val name: String, vararg val packages: String)

        private val KNOWN = listOf(
            Known(Kind.MAGISK, "Magisk", "com.topjohnwu.magisk"),
            Known(Kind.MAGISK, "Kitsune Mask", "io.github.huskydg.magisk"),
            Known(Kind.MAGISK, "Magisk Alpha", "io.github.vvb2060.magisk"),
            Known(Kind.KERNELSU, "KernelSU", "me.weishu.kernelsu"),
            Known(Kind.KERNELSU, "KernelSU Next", "com.rifsxd.ksunext"),
            Known(Kind.KERNELSU, "SukiSU Ultra", "com.sukisu.ultra", "com.sukisu.nova"),
            Known(Kind.APATCH, "APatch", "me.bmax.apatch"),
            Known(Kind.SUPERSU, "SuperSU", "eu.chainfire.supersu")
        )

        private fun installed(context: Context, name: String): String? =
            runCatching { context.packageManager.getPackageInfo(name, 0).versionName.orEmpty() }.getOrNull()

        /** Менеджер, у якому можна дозволити доступ. */
        fun managerPackage(context: Context): String? = KNOWN.flatMap { it.packages.toList() }.firstOrNull { installed(context, it) != null }

        /** Викликати поза головним потоком. @return null, якщо root немає. */
        fun detect(context: Context): RootTool? {
            val path = RootManager.resolveSu() ?: return null
            if (path == RootManager.SHIZUKU) return RootTool(SHIZUKU, "", "", emptyList())
            val su = RootManager.shellQuote(path)
            val answer = RootManager.execRoot("$su -v 2>/dev/null; echo '@'; $su -V 2>/dev/null", timeoutSec = 6).out
            return parse(answer.substringBefore('@').trim(), answer.substringAfter('@', "").trim()) { installed(context, it) }
        }

        /**
         * @param answer відповідь `su -v`: «27.0:MAGISKSU», «1.0.5:KernelSU», «11039:APatch».
         * @param installed версія встановленого пакета або null.
         */
        internal fun parse(answer: String, code: String, installed: (String) -> String?): RootTool {
            val line = answer.lineSequence().first()
            val kind = Kind.entries.firstOrNull { it.mark in line.lowercase() }
            val managers = KNOWN.filter { kind == null || it.kind == kind }.flatMap { known ->
                known.packages.mapNotNull { name -> installed(name)?.let { Manager(known.name, name, it) } }
            }
            // Кілька менеджерів одразу не дають зрозуміти, чий саме root.
            val name = managers.singleOrNull()?.takeIf { kind != null }?.name ?: kind?.title ?: line.substringAfter(':', "").ifBlank { "su" }
            return RootTool(name, line.substringBefore(':').trim(), code.lineSequence().first(), managers)
        }
    }
}

/** Чому root не надано; на телефоні без root — [NONE]. */
enum class RootProblem {
    NONE, NO_ANSWER, REFUSED,

    /** KernelSU та APatch ховають su й запиту не показують. */
    HIDDEN;

    companion object {
        fun of(failures: List<String>, hasManager: Boolean): RootProblem = when {
            failures.any { RootManager.NO_ANSWER in it } -> NO_ANSWER
            failures.any { RootManager.REFUSED in it } -> REFUSED
            hasManager -> HIDDEN
            else -> NONE
        }
    }
}
