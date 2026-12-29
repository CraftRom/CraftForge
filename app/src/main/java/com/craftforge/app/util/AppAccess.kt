package com.craftforge.app.util

import android.Manifest
import android.content.Context
import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import android.os.Build
import android.os.Process
import com.craftforge.app.shell.Privileged

enum class AccessGroup(internal val permissions: Set<String>) {
    CAMERA(setOf(Manifest.permission.CAMERA)),
    MICROPHONE(setOf(Manifest.permission.RECORD_AUDIO)),
    LOCATION(setOf(Manifest.permission.ACCESS_BACKGROUND_LOCATION, Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION)),
    CONTACTS(setOf(Manifest.permission.READ_CONTACTS, Manifest.permission.WRITE_CONTACTS)),
    SMS(setOf(Manifest.permission.READ_SMS, Manifest.permission.RECEIVE_SMS, Manifest.permission.SEND_SMS)),
    CALLS(setOf(Manifest.permission.READ_CALL_LOG, Manifest.permission.WRITE_CALL_LOG))
}

/**
 * @param granted дозволи з [AccessGroup], які застосунок має зараз.
 * @param isProtected без нього телефон не працює як слід, тож дозволів не забираємо.
 */
data class AppAccess(val packageName: String, val name: String, val granted: Set<String>, val isProtected: Boolean) {
    fun has(group: AccessGroup) = group.permissions.any(granted::contains)

    /** Бачить розташування, навіть коли його не відкрито. */
    val seesLocationInBackground: Boolean get() = Manifest.permission.ACCESS_BACKGROUND_LOCATION in granted
}

/** Хто має доступ до камери, мікрофона та особистих даних. Викликати поза головним потоком. */
class AppAccessList internal constructor(private val app: Context, private val exec: (String) -> RootManager.CmdResult) {
    private val packages = app.packageManager

    fun read(): List<AppAccess> {
        val found = installed().mapNotNull { info -> granted(info).takeIf { it.isNotEmpty() }?.let { info to it } }
        val needed = SystemApps(app).protectedAmong(found.map { it.first.packageName })
        return found.map { (info, granted) ->
            val name = info.applicationInfo?.loadLabel(packages)?.toString() ?: info.packageName
            AppAccess(info.packageName, name, granted, info.packageName in needed)
        }.sortedBy { it.name.lowercase() }
    }

    /**
     * Застосунок зможе попросити дозвіл знову. Android його при цьому закриє.
     *
     * @param backgroundOnly лише розташування у фоні.
     * @return null у разі успіху або причину відмови.
     */
    fun revoke(target: AppAccess, group: AccessGroup, backgroundOnly: Boolean = false): String? {
        if (SystemApps(app).protectedAmong(listOf(target.packageName)).isNotEmpty()) return "protected"
        val wanted = if (backgroundOnly) setOf(Manifest.permission.ACCESS_BACKGROUND_LOCATION) else group.permissions
        val names = wanted.filter { has(target.packageName, it) }
        if (names.isEmpty()) return null
        val user = Process.myUid() / SystemApps.USER_RANGE
        val result = exec(names.joinToString("; ") { "pm revoke --user $user ${RootManager.shellQuote(target.packageName)} $it 2>&1" })
        if (names.none { has(target.packageName, it) }) return null
        return result.out.lineSequence().firstOrNull { it.isNotBlank() }?.trim()?.take(200) ?: result.err.ifBlank { "code ${result.code}" }
    }

    private fun has(name: String, permission: String) = packages.checkPermission(permission, name) == PackageManager.PERMISSION_GRANTED

    private fun granted(info: PackageInfo): Set<String> {
        val flags = info.requestedPermissionsFlags ?: return emptySet()
        return info.requestedPermissions.orEmpty().filterIndexedTo(mutableSetOf()) { index, name ->
            name in KNOWN && flags[index] and PackageInfo.REQUESTED_PERMISSION_GRANTED != 0
        }
    }

    private fun installed(): List<PackageInfo> =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            packages.getInstalledPackages(PackageManager.PackageInfoFlags.of(PackageManager.GET_PERMISSIONS.toLong()))
        } else {
            packages.getInstalledPackages(PackageManager.GET_PERMISSIONS)
        }

    companion object {
        private val KNOWN = AccessGroup.entries.flatMapTo(mutableSetOf()) { it.permissions }

        fun open(context: Context) = AppAccessList(context.applicationContext) { Privileged.exec(it) }
    }
}
