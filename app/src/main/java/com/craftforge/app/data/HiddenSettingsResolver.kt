package com.craftforge.app.data

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.ActivityInfo
import android.content.pm.PackageManager
import com.craftforge.app.shell.Privileged
import com.craftforge.app.util.RootManager

enum class HiddenAccess { DIRECT, ROOT }

/** @param worksWithShell екран захищено дозволом, який має й shell, тож вистачить Shizuku. */
data class ResolvedHiddenSetting(
    val setting: HiddenSetting, val component: ComponentName, val access: HiddenAccess, val worksWithShell: Boolean = false
)

/**
 * Шукає приховані екрани на самому пристрої. Номер прошивки ненадійний: той самий екран у різних
 * збірках буває відкритим, захищеним дозволом або відсутнім.
 */
class HiddenSettingsResolver(context: Context) {
    private val appContext = context.applicationContext
    private val packageManager = appContext.packageManager

    fun resolve(catalog: List<HiddenSetting> = HiddenSettingsCatalog.settings): List<ResolvedHiddenSetting> =
        catalog.mapNotNull { setting ->
            val found = setting.targets.mapNotNull(::findActivity).map { info ->
                ResolvedHiddenSetting(setting, ComponentName(info.packageName, info.name), accessTo(info), isOpenToShell(info))
            }
            found.firstOrNull { it.access == HiddenAccess.DIRECT } ?: found.firstOrNull()
        }

    /** Повертає null у разі успіху або причину невдачі. Для root-екранів викликати поза головним потоком. */
    fun open(target: ResolvedHiddenSetting): String? = when (target.access) {
        HiddenAccess.DIRECT -> runCatching {
            appContext.startActivity(Intent().setComponent(target.component).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        }.exceptionOrNull()?.let { it.message ?: it.javaClass.simpleName }

        HiddenAccess.ROOT -> {
            val name = RootManager.shellQuote(target.component.flattenToString())
            val result = Privileged.exec("am start -f 0x10000000 -n $name 2>&1")
            // am повертає 0 навіть тоді, коли екран не відкрився.
            val error = result.out.lineSequence().firstOrNull { "Error" in it || "Exception" in it }
            error?.trim() ?: result.err.ifBlank { result.out }.takeIf { !result.ok }
        }
    }

    private fun findActivity(target: HiddenTarget): ActivityInfo? = when (target) {
        is HiddenTarget.Component -> runCatching {
            packageManager.getActivityInfo(ComponentName(target.packageName, target.className), 0)
        }.getOrNull()
        is HiddenTarget.Action -> packageManager
            .resolveActivity(Intent(target.action), PackageManager.MATCH_DEFAULT_ONLY)?.activityInfo
    }

    private fun isOpenToShell(info: ActivityInfo): Boolean =
        info.exported && packageManager.checkPermission(info.permission.orEmpty(), "com.android.shell") == PackageManager.PERMISSION_GRANTED

    private fun accessTo(info: ActivityInfo): HiddenAccess {
        val permission = info.permission
        val allowed = permission.isNullOrEmpty() ||
            appContext.checkSelfPermission(permission) == PackageManager.PERMISSION_GRANTED
        return if (info.exported && allowed) HiddenAccess.DIRECT else HiddenAccess.ROOT
    }
}
