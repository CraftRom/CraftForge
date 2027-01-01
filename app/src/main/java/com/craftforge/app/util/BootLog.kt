package com.craftforge.app.util

import com.craftforge.app.shell.PrivilegeLevel
import com.craftforge.app.shell.Privileged
import com.craftforge.app.shell.ShellService

enum class BootCause { USER, UPDATE, POWER_ON, PANIC, WATCHDOG, HEAT, LOW_BATTERY, POWER_LOSS, HARD_RESET, UNKNOWN }

/** Чому телефон востаннє перезавантажився і що про це лишилося в журналах. Викликати поза головним потоком. */
class BootLog internal constructor(
    private val exec: (String) -> RootManager.CmdResult,
    private val level: () -> PrivilegeLevel,
    private val root: String = "",
    private val maxBytes: () -> Int = { ROOT_BYTES }
) {
    data class Event(val time: String, val tag: String)

    /**
     * @param reason причина так, як її назвала система.
     * @param events збої системи, які Android зберіг за останні дні; null — для цього бракує прав.
     * @param hasCrashLog ядро лишило журнал попереднього запуску. Він буває й після звичайного перезавантаження.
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

    /** Що ядро записало перед останнім перезапуском. */
    fun crash(): String {
        val out = exec(
            // Файлів буває кілька, а межа одна на всю відповідь.
            "set -- \$(ls $crashFiles 2>/dev/null); [ \$# -gt 0 ] || exit 0; " +
                "for f in \"\$@\"; do echo \"== \${f##*/} ==\"; tail -c \$((${maxBytes()} / \$#)) \"\$f\"; echo; done"
        ).out
        val names = FILE.findAll(out).toList()
        return clean(names.mapIndexed { index, name ->
            val text = out.substring(name.range.last + 1, names.getOrNull(index + 1)?.range?.first ?: out.length)
            "${name.value}\n${KernelLogText.compact(text, isDamaged = true, isWhole = "dmesg" !in name.value)}"
        }.joinToString("\n\n"))
    }

    /** Повний запис про збій: який процес упав і де саме. */
    fun details(event: Event): String {
        val (date, time) = event.time.split(' ')
        val out = exec("dumpsys dropbox --print $date $time ${RootManager.shellQuote(event.tag)} | head -c ${maxBytes()}").out
        // До роздільника — лише загальні відомості про сховище.
        val text = out.substringAfter(DROPBOX_DIVIDER, "").trimStart('=').trim()
        if (!KERNEL_TAGS.matches(event.tag)) return clean(text)
        // Це той самий журнал ядра, лише збережений системою: так само зіпсований і забитий повторами.
        val log = text.substringAfter('\n', "")
        val isWhole = !event.tag.contains("RECOVERY", ignoreCase = true)
        return clean("${text.substringBefore('\n')}\n${KernelLogText.compact(log, isDamaged = true, isWhole)}")
    }

    /** Останні падіння застосунків. Android тримає їх до перезавантаження. */
    fun appCrashes(): String = clean(exec("logcat -d -b crash -v time | tail -c ${maxBytes()}").out)

    fun kernel(): String {
        val out = exec("dmesg | tail -c ${maxBytes()}").out
        // Перший рядок `tail` міг розрізати посередині.
        val whole = if (out.startsWith("[") || out.startsWith("<")) out else out.substringAfter('\n', out)
        return clean(KernelLogText.compact(whole, isDamaged = false))
    }

    private fun prop(name: String, level: PrivilegeLevel): String =
        SystemProps.get(name).ifBlank { if (level == PrivilegeLevel.NONE) "" else exec("getprop $name").out }.trim()

    companion object {
        val default = BootLog({ Privileged.exec(it) }, Privileged::level, maxBytes = ::answerLimit)

        internal fun answerLimit(): Int = if (RootManager.rootState == true && !RootManager.isRootFromShizuku) ROOT_BYTES else SHIZUKU_BYTES

        internal const val ROOT_BYTES = 2 * 1024 * 1024

        /** Довшу відповідь [ShellService] обріже з кінця, а найважливіше в журналі саме там. Запас — на заголовки файлів. */
        internal const val SHIZUKU_BYTES = ShellService.MAX_CHARS - 4096
        private val FILE = Regex("^== \\S+ ==$", RegexOption.MULTILINE)
        private const val DROPBOX_DIVIDER = "========"
        private const val MAX_EVENTS = 20
        private val REASONS = listOf("sys.boot.reason.last", "sys.boot.reason", "ro.boot.bootreason")

        private val WORD_BREAK = Regex("[^a-z0-9]+")

        /** Перезапуски на прохання людини або програми. */
        private val DELIBERATE = setOf(
            "userrequested", "shell", "adb", "bootloader", "fastboot", "safemode", "quiescent", "deviceowner", "normal", "download"
        )

        private val EVENT = Regex("^(\\d{4}-\\d\\d-\\d\\d \\d\\d:\\d\\d:\\d\\d) (\\S+)")
        private val SYSTEM_TAGS = Regex("SYSTEM_(TOMBSTONE|LAST_KMSG|RECOVERY_KMSG|RESTART|SERVER_.+)|system_server_.+|system_app_crash|KERNEL_PANIC", RegexOption.IGNORE_CASE)

        private val KERNEL_TAGS = Regex("SYSTEM_(LAST|RECOVERY)_KMSG|KERNEL_PANIC", RegexOption.IGNORE_CASE)

        internal fun parseEvents(out: String): List<Event> = out.lineSequence()
            .mapNotNull { EVENT.find(it.trim()) }
            .map { Event(it.groupValues[1], it.groupValues[2]) }
            .filter { SYSTEM_TAGS.matches(it.tag) }
            .sortedByDescending { it.time }.distinct().take(MAX_EVENTS).toList()

        /** Android зводить причини до вигляду `reboot,userrequested`, але завантажувач виробника може назвати їх по-своєму. */
        internal fun causeOf(reason: String?): BootCause {
            val text = reason?.lowercase() ?: return BootCause.UNKNOWN
            val words = text.split(WORD_BREAK)
            fun has(vararg parts: String) = parts.any(text::contains)
            return when {
                has("panic", "oops") -> BootCause.PANIC
                has("watchdog", "wdt", "wdog") || "hang" in words -> BootCause.WATCHDOG
                has("thermal", "overheat") || "tsd" in words -> BootCause.HEAT
                has("undervoltage", "uvlo", "powerloss", "smpl") -> BootCause.POWER_LOSS
                has("battery") -> BootCause.LOW_BATTERY
                has("update", "recovery") || "ota" in words -> BootCause.UPDATE
                has("longkey", "hard", "s3_reset", "ps_hold") -> BootCause.HARD_RESET
                words.any(DELIBERATE::contains) || has("factory_reset") -> BootCause.USER
                // Саме «reboot» нічого не доводить: так Android починає й назву причини, якої не впізнав, зокрема збою живлення.
                "reboot" in words -> BootCause.UNKNOWN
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
