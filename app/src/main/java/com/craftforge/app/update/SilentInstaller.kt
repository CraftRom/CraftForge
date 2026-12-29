package com.craftforge.app.update

import android.content.Context
import android.os.Process
import com.craftforge.app.shell.PrivilegeLevel
import com.craftforge.app.shell.Privileged
import com.craftforge.app.util.RootManager
import com.craftforge.app.util.SystemApps
import java.io.File

/** Встановлення без вікна системи. Викликати поза головним потоком. */
internal class SilentInstaller(
    private val app: Context,
    private val isAllowed: () -> Boolean = { Privileged.level() != PrivilegeLevel.NONE },
    private val exec: (String) -> RootManager.CmdResult = { Privileged.execLong(it, TIMEOUT_SEC) }
) {
    /** @return false, якщо прав немає або система відмовила. Після успіху процес зазвичай завершується раніше за відповідь. */
    fun install(apk: File): Boolean {
        if (!isAllowed()) return false
        // Кеш застосунку для shell закритий, а сюди інші застосунки писати не можуть. Підпис ще раз перевірить Android.
        val shared = File(app.externalCacheDir ?: return false, "update.apk")
        return try {
            apk.copyTo(shared, overwrite = true)
            val user = Process.myUid() / SystemApps.USER_RANGE
            // Через канал: до теки застосунку сама служба встановлення доступу не має.
            val result = exec("cat ${RootManager.shellQuote(shared.path)} | pm install -r --user $user -i ${app.packageName} -S ${shared.length()} 2>&1")
            result.ok && "Success" in result.out
        } finally {
            shared.delete()
        }
    }

    private companion object {
        const val TIMEOUT_SEC = 180L
    }
}
