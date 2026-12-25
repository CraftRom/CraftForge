package com.craftforge.app.util

import com.craftforge.app.shell.PrivilegeLevel
import com.craftforge.app.shell.Privileged

enum class BootCause { USER, UPDATE, POWER_ON, PANIC, WATCHDOG, HEAT, LOW_BATTERY, HARD_RESET, UNKNOWN }

/** Чому телефон востаннє перезавантажився і що про це лишилося в журналах. Викликати поза головним потоком. */
class BootLog internal constructor(
    private val exec: (String) -> RootManager.CmdResult,
    private val level: () -> PrivilegeLevel,
    private val root: String = ""
) {
    data class Event(val time: String, val tag: String)

    /**
     * @param reason причина так, як її назвала система.
     * @param events збої системи, які Android зберіг за останні дні; null — для цього бракує прав.
     * @param hasCrashLog ядро лишило журнал перед збоєм.
     */
    data class Report(val cause: BootCause, val reason: String?, val events: List<Event>?, val hasCrashLog: Boolean, val canReadKernel: Boolean)

    fun read(): Report {
        val level = level()
        val reason = REASONS.firstNotNullOfOrNull { name -> prop(name, level).takeIf { it.isNotEmpty() } }
        return Report(
            cause = causeOf(reason),
            reason = reason,
            events = if (level == PrivilegeLevel.NONE) null else parseEvents(exec("dumpsys dropbox").out),
            hasCrashLog = level == PrivilegeLevel.ROOT && exec("ls $crashFiles 2>/dev/null | head -n 1").out.isNotBlank(),
            canReadKernel = level == PrivilegeLevel.ROOT
        )
    }

    private val crashFiles get() = "$root/sys/fs/pstore/console-ramoops* $root/sys/fs/pstore/dmesg-ramoops* $root/proc/last_kmsg"

    /** Журнал ядра перед останнім збоєм. */
    fun crash(): String = clean(exec("for f in $crashFiles; do [ -f \"\$f\" ] && { echo \"== \${f##*/} ==\"; tail -c $MAX_BYTES \"\$f\"; echo; }; done; true").out)

    fun kernel(): String = clean(exec("dmesg | tail -c $MAX_BYTES").out)

    private fun prop(name: String, level: PrivilegeLevel): String =
        SystemProps.get(name).ifBlank { if (level == PrivilegeLevel.NONE) "" else exec("getprop $name").out }.trim()

    companion object {
        val default = BootLog({ Privileged.exec(it) }, Privileged::level)

        private const val MAX_BYTES = 256 * 1024
        private const val MAX_EVENTS = 20
        private val REASONS = listOf("sys.boot.reason.last", "sys.boot.reason", "ro.boot.bootreason")

        private val EVENT = Regex("^(\\d{4}-\\d\\d-\\d\\d \\d\\d:\\d\\d:\\d\\d) (\\S+)")
        private val SYSTEM_TAGS = Regex("SYSTEM_(TOMBSTONE|LAST_KMSG|RECOVERY_KMSG|RESTART|SERVER_.+)|system_server_.+|system_app_crash|KERNEL_PANIC", RegexOption.IGNORE_CASE)

        internal fun parseEvents(out: String): List<Event> = out.lineSequence()
            .mapNotNull { EVENT.find(it.trim()) }
            .map { Event(it.groupValues[1], it.groupValues[2]) }
            .filter { SYSTEM_TAGS.matches(it.tag) }
            .sortedByDescending { it.time }.distinct().take(MAX_EVENTS).toList()

        /** Android зводить причини до вигляду `reboot,userrequested`, але завантажувач виробника може назвати їх по-своєму. */
        internal fun causeOf(reason: String?): BootCause {
            val text = reason?.lowercase() ?: return BootCause.UNKNOWN
            fun has(vararg words: String) = words.any(text::contains)
            return when {
                has("panic", "oops", "kernel_") -> BootCause.PANIC
                has("watchdog", "wdt", "wdog", "hang") -> BootCause.WATCHDOG
                has("thermal", "overheat") -> BootCause.HEAT
                has("battery") -> BootCause.LOW_BATTERY
                has("ota", "update", "recovery") -> BootCause.UPDATE
                has("longkey", "hard", "s3_reset", "ps_hold") -> BootCause.HARD_RESET
                has("userrequested", "shell", "adb", "reboot") -> BootCause.USER
                has("cold", "powerkey", "power_key", "usb", "charger") -> BootCause.POWER_ON
                else -> BootCause.UNKNOWN
            }
        }

        /** Журнал ядра надсилатимуть іншим, а в ньому бувають серійний номер і адреси. */
        internal fun clean(text: String): String = text
            .replace(Regex("((?:serialno|serial|cpuid|imei\\d?|meid)\\s*[=:]\\s*)\\S+", RegexOption.IGNORE_CASE), "$1***")
            .replace(Regex("\\b(?:[0-9a-fA-F]{2}:){5}[0-9a-fA-F]{2}\\b"), "**:**:**:**:**:**")
            .replace(Regex("\\b\\d{15}\\b"), "***")
            .trim()
    }
}
