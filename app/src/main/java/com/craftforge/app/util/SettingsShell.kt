package com.craftforge.app.util

import android.Manifest
import android.content.ContentResolver
import android.content.Context
import android.net.Uri
import android.provider.Settings
import com.craftforge.app.shell.PrivilegeLevel
import com.craftforge.app.shell.Privileged

/**
 * Виконує команди `settings get|put|delete`. З дозволом WRITE_SECURE_SETTINGS, який досить надати один раз, таблиці
 * `secure` і `global` змінює сам застосунок, тож Shizuku після перезавантаження не потрібна. Приховані ключі таблиці
 * `system` Android міняти застосункам не дає, тому такі команди, як і всі інші, йдуть до [shell].
 */
class SettingsShell internal constructor(
    private val resolver: ContentResolver,
    private val isGranted: () -> Boolean,
    private val shell: (String) -> RootManager.CmdResult
) : (String) -> RootManager.CmdResult {
    private data class Step(val action: String, val table: String, val name: String, val value: String)

    override fun invoke(command: String): RootManager.CmdResult {
        if (!isGranted()) return shell(command)
        val steps = command.split("; ").map { parse(it) ?: return shell(command) }
        if (steps.any { it.action != "get" && it.table == "system" }) return shell(command)
        // Прошивка може відмовити й тут, тоді лишається shell.
        return runCatching { RootManager.CmdResult(0, steps.mapNotNull(::run).joinToString("\n"), "", used = "settings") }.getOrElse { shell(command) }
    }

    private fun run(step: Step): String? = when (step.action) {
        "get" -> read(step.table, step.name) ?: "null"
        "put" -> null.also { check(write(step.table, step.name, step.value)) { "not saved" } }
        else -> null.also { resolver.delete(uri(step.table, step.name), null, null) }
    }

    private fun read(table: String, name: String): String? = when (table) {
        "secure" -> Settings.Secure.getString(resolver, name)
        "global" -> Settings.Global.getString(resolver, name)
        else -> Settings.System.getString(resolver, name)
    }

    private fun write(table: String, name: String, value: String): Boolean =
        if (table == "secure") Settings.Secure.putString(resolver, name, value) else Settings.Global.putString(resolver, name, value)

    private fun uri(table: String, name: String): Uri =
        if (table == "secure") Settings.Secure.getUriFor(name) else Settings.Global.getUriFor(name)

    companion object {
        private const val PERMISSION = Manifest.permission.WRITE_SECURE_SETTINGS
        private val COMMAND = Regex("settings (?:(get|delete) (secure|global|system) ([\\w.]+)|put (secure|global|system) ([\\w.]+) (?:'([^']*)'|([\\w.]+)))")

        private fun parse(command: String): Step? {
            val (action, table, name, putTable, putName, quoted, plain) = COMMAND.matchEntire(command)?.destructured ?: return null
            return if (action.isNotEmpty()) Step(action, table, name, "") else Step("put", putTable, putName, quoted + plain)
        }

        fun open(context: Context): SettingsShell {
            val app = context.applicationContext
            return SettingsShell(app.contentResolver, { isGranted(app) }) { Privileged.exec(it) }
        }

        fun isGranted(context: Context): Boolean = PermissionManager.hasPermission(context, PERMISSION)

        /**
         * Лише на прохання користувача й поза головним потоком.
         *
         * @param permission один із тих, які Android дозволяє надавати через `pm grant`.
         * @return null у разі успіху або причину відмови.
         */
        fun grant(context: Context, permission: String): String? {
            if (Privileged.level() == PrivilegeLevel.NONE) return "no_shizuku"
            val result = Privileged.exec("pm grant ${context.packageName} $permission 2>&1")
            if (PermissionManager.hasPermission(context, permission)) return null
            return result.out.lineSequence().firstOrNull { it.isNotBlank() }?.trim()?.take(200) ?: result.err.ifBlank { "code ${result.code}" }
        }
    }
}

/**
 * Значення кількох ключів вигляду `secure name`, кожне — окремим рядком відповіді. Відсутній і порожній ключ — null.
 *
 * @return null, якщо команда не виконалася.
 */
internal fun readSettings(keys: List<String>, exec: (String) -> RootManager.CmdResult): List<String?>? {
    fun lines(command: String): List<String>? {
        val result = exec(command)
        return if (result.ok) result.out.lines().map { it.trim() }.filter { it.isNotEmpty() } else null
    }
    fun known(value: String) = value.takeIf { it != "null" }

    val all = lines(keys.joinToString("; ") { "settings get $it" }) ?: return null
    if (all.size == keys.size) return all.map(::known)
    // Порожнє значення друкується порожнім рядком, і вже не видно, котрому ключу він належав. Тоді питаємо по одному.
    return keys.map { key ->
        val own = lines("settings get $key") ?: return null
        if (own.size > 1) return null
        own.firstOrNull()?.let(::known)
    }
}
