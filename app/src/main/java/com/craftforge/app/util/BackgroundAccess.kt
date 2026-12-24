package com.craftforge.app.util

import android.app.ActivityManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.os.PowerManager
import android.provider.Settings
import androidx.core.net.toUri
import com.craftforge.app.shell.Privileged

/**
 * Обмеження, через які система зупиняє службу або не запускає її після завантаження. MIUI та HyperOS
 * без дозволу на автозапуск узагалі не повідомляють застосунку, що телефон завантажився.
 */
class BackgroundAccess(context: Context) {

    private val app = context.applicationContext

    /** Викликати поза головним потоком. */
    fun isLimited(isPrivileged: Boolean): Boolean {
        val isIgnoring = app.getSystemService(PowerManager::class.java).isIgnoringBatteryOptimizations(app.packageName)
        val isRestricted = app.getSystemService(ActivityManager::class.java).isBackgroundRestricted
        return !isIgnoring || isRestricted || (isPrivileged && isAutostartBlocked())
    }

    /** Якщо стан дізнатися не вдалося, не стверджуємо, що автозапуск заборонено. */
    private fun isAutostartBlocked(): Boolean {
        if (!hasMiuiAutostart()) return false
        val state = Privileged.exec("cmd appops get ${app.packageName} $MIUI_AUTOSTART").out
        return Regex("\\b(ignore|deny)\\b").containsMatchIn(state)
    }

    /** Лише на прохання користувача. */
    fun allow() {
        val name = app.packageName
        val autostart = if (hasMiuiAutostart()) "; cmd appops set $name $MIUI_AUTOSTART allow" else ""
        Privileged.exec("cmd deviceidle whitelist +$name; cmd appops set $name RUN_ANY_IN_BACKGROUND allow$autostart")
    }

    private fun hasMiuiAutostart() = runCatching { app.packageManager.getPackageInfo(SECURITY_CENTER, 0) }.isSuccess

    fun openSettings(context: Context) {
        listOf(
            Intent().setComponent(ComponentName(SECURITY_CENTER, "com.miui.permcenter.autostart.AutoStartManagementActivity")),
            Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, "package:${app.packageName}".toUri())
        ).firstOrNull { runCatching { context.startActivity(it.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }.isSuccess }
    }

    private companion object {
        const val SECURITY_CENTER = "com.miui.securitycenter"

        /** Номер дозволу «Автозапуск», який MIUI додає до звичайних appops. */
        const val MIUI_AUTOSTART = 10008
    }
}
