package com.craftforge.app.data

import android.content.ActivityNotFoundException
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.ActivityInfo
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import com.craftforge.app.R
import com.craftforge.app.shell.Privileged
import com.craftforge.app.util.RootManager
import com.craftforge.app.util.SystemProps

enum class HiddenAccess { DIRECT, ROOT }

/**
 * @param action дія, за якою знайдено екран, і [key] пункту на ньому.
 * @param worksWithShell екран захищено дозволом, який має й shell, тож вистачить Shizuku.
 */
data class ResolvedHiddenSetting(
    val setting: HiddenSetting, val component: ComponentName, val access: HiddenAccess, val worksWithShell: Boolean = false,
    val action: String? = null, val key: String? = null
)

/**
 * Шукає приховані екрани на самому пристрої. Номер прошивки ненадійний: той самий екран у різних
 * збірках буває відкритим, захищеним дозволом або відсутнім.
 */
class HiddenSettingsResolver(
    context: Context,
    private val sdk: Int = Build.VERSION.SDK_INT,
    isXiaomi: Boolean? = null,
    private val prop: (String) -> String = SystemProps::get
) {
    private val appContext = context.applicationContext
    private val packageManager = appContext.packageManager

    /** Чи встановлено MIUI або HyperOS: телефон Xiaomi з LineageOS чи Pixel сюди не належить. */
    val isXiaomi: Boolean by lazy {
        isXiaomi ?: DeviceFacts.isXiaomiRom(DeviceFacts.detectRom(SystemProps::get)) { XIAOMI_PACKAGES.any(::isSystemPackage) }
    }

    val codes: List<ServiceCode> get() = HiddenSettingsCatalog.codes.filter { isAllowed(it.origin) }

    fun resolve(catalog: List<HiddenSetting> = HiddenSettingsCatalog.settings): List<ResolvedHiddenSetting> =
        catalog.filter { isAllowed(it.origin) && isSupported(it) }.mapNotNull { setting ->
            val found = setting.targets.filter { sdk in it.minApi..it.maxApi }.flatMap { target -> find(setting, target) }
            found.firstOrNull { it.access == HiddenAccess.DIRECT } ?: found.firstOrNull()
        }.distinctBy { it.component to it.key } // Деякі оболонки ведуть кілька дій на той самий екран.

    /** Повертає null у разі успіху або причину невдачі. Для root-екранів викликати поза головним потоком. */
    fun open(target: ResolvedHiddenSetting): String? = when (target.access) {
        HiddenAccess.DIRECT -> try {
            appContext.startActivity(intentFor(target))
            null
        } catch (_: ActivityNotFoundException) {
            appContext.getString(R.string.hidden_error_missing)
        } catch (_: SecurityException) {
            appContext.getString(R.string.hidden_error_denied)
        } catch (error: RuntimeException) {
            error.message ?: error.javaClass.simpleName
        }

        HiddenAccess.ROOT -> {
            val action = target.action?.let { " -a ${RootManager.shellQuote(it)}" }.orEmpty()
            val key = target.key?.let { " --es $EXTRA_KEY ${RootManager.shellQuote(it)}" }.orEmpty()
            val name = RootManager.shellQuote(target.component.flattenToString())
            val result = Privileged.exec("am start -f 0x10000000$action$key -n $name 2>&1")
            // am повертає 0 навіть тоді, коли екран не відкрився.
            val error = result.out.lineSequence().firstOrNull { "Error" in it || "Exception" in it }
            error?.trim() ?: result.err.ifBlank { result.out }.takeIf { !result.ok }
        }
    }

    private fun isSupported(setting: HiddenSetting) =
        setting.requiredProp == null || prop(setting.requiredProp).lowercase() in setOf("1", "true", "y", "yes", "on")

    private fun isAllowed(origin: HiddenOrigin) = origin != HiddenOrigin.XIAOMI || isXiaomi

    private fun intentFor(target: ResolvedHiddenSetting): Intent {
        val intent = Intent(target.action).setComponent(target.component).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        target.key?.let { key ->
            intent.putExtra(EXTRA_KEY, key).putExtra(EXTRA_ARGUMENTS, Bundle().apply { putString(EXTRA_KEY, key) })
        }
        return intent
    }

    private fun find(setting: HiddenSetting, target: HiddenTarget): List<ResolvedHiddenSetting> {
        val action = target as? HiddenTarget.Action
        return findActivities(target).map { info ->
            ResolvedHiddenSetting(
                setting, ComponentName(info.packageName, info.name), accessTo(info), isOpenToShell(info), action?.action, action?.key
            )
        }
    }

    private fun findActivities(target: HiddenTarget): List<ActivityInfo> = when (target) {
        is HiddenTarget.Component -> listOfNotNull(
            runCatching { packageManager.getActivityInfo(ComponentName(target.packageName, target.className), 0) }.getOrNull()
        )
        // Ту саму дію може оголосити й сторонній застосунок, а нам потрібен екран системи.
        is HiddenTarget.Action -> packageManager
            .queryIntentActivities(Intent(target.action), PackageManager.MATCH_DEFAULT_ONLY)
            .mapNotNull { it.activityInfo }
            .filter { it.applicationInfo.isSystem }
            // Пункт є лише на сторінці самих «Налаштувань»; HyperOS веде дію батареї до «Безпеки», де його немає.
            .filter { target.key == null || it.packageName == SETTINGS_PACKAGE }
    }

    private fun isSystemPackage(name: String): Boolean =
        runCatching { packageManager.getApplicationInfo(name, 0) }.getOrNull().isSystem

    private val ApplicationInfo?.isSystem: Boolean get() = this != null && flags and ApplicationInfo.FLAG_SYSTEM != 0

    private fun isOpenToShell(info: ActivityInfo): Boolean =
        info.exported && packageManager.checkPermission(info.permission.orEmpty(), "com.android.shell") == PackageManager.PERMISSION_GRANTED

    private fun accessTo(info: ActivityInfo): HiddenAccess {
        val permission = info.permission
        val allowed = permission.isNullOrEmpty() ||
            appContext.checkSelfPermission(permission) == PackageManager.PERMISSION_GRANTED
        return if (info.exported && allowed) HiddenAccess.DIRECT else HiddenAccess.ROOT
    }

    private companion object {
        const val SETTINGS_PACKAGE = "com.android.settings"
        val XIAOMI_PACKAGES = listOf("com.miui.securitycenter", "com.miui.securitycore")

        /** Так «Налаштування» Android передають пункт, який треба підсвітити; решта оболонок це ігнорує. */
        const val EXTRA_KEY = ":settings:fragment_args_key"
        const val EXTRA_ARGUMENTS = ":settings:show_fragment_args"
    }
}
