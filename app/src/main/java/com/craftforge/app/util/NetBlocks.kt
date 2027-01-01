package com.craftforge.app.util

import android.Manifest
import android.content.Context
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.os.Build
import android.provider.Settings
import androidx.core.content.edit
import com.craftforge.app.shell.PrivilegeLevel
import com.craftforge.app.shell.Privileged

data class NetApp(val packageName: String, val name: String, val isBlocked: Boolean)

/** [UNSUPPORTED] — ця версія Android таких команд ще не має. */
enum class BlockSupport { READY, UNSUPPORTED, REFUSED }

/**
 * Повна заборона інтернету через брандмауер самого Android, без VPN. Після перезавантаження система її забуває, тож
 * [apply] ставить її знову. Викликати поза головним потоком.
 */
class NetBlocks internal constructor(
    private val app: Context,
    private val isArchived: (String) -> Boolean = { isArchived(app, it) },
    private val exec: (String) -> RootManager.CmdResult
) {
    private val prefs = app.getSharedPreferences("NetBlocks", Context.MODE_PRIVATE)
    private val packages = app.packageManager

    fun blocked(): Set<String> = prefs.getStringSet(KEY, null).orEmpty().toSet()

    fun support(): BlockSupport {
        val result = exec("cmd connectivity get-chain3-enabled 2>&1")
        return when {
            CHAIN.containsMatchIn(result.out) -> BlockSupport.READY
            // Команда є, але виробник закрив її для shell.
            result.code == -1 || "SecurityException" in result.out -> BlockSupport.REFUSED
            else -> BlockSupport.UNSUPPORTED
        }
    }

    /** Лише ті, що користуються інтернетом і без яких телефон працює; заборонені — першими. */
    fun list(): List<NetApp> {
        val blocked = blocked()
        val online = installed().filter { it.enabled && packages.checkPermission(Manifest.permission.INTERNET, it.packageName) == PackageManager.PERMISSION_GRANTED }
        // Заборона діє на номер, а він буває спільним із потрібним телефону застосунком.
        val byUid = online.groupBy { it.uid }
        val needed = SystemApps(app).protectedAmong(online.map { it.packageName })
        return online.filter { info -> info.packageName in blocked || byUid.getValue(info.uid).none { it.packageName in needed } }
            .map { NetApp(it.packageName, it.loadLabel(packages).toString(), it.packageName in blocked) }
            .sortedWith(compareBy({ !it.isBlocked }, { it.name.lowercase() }))
    }

    /** @return null у разі успіху або причину відмови. */
    fun set(packageName: String, isBlocked: Boolean): String? = synchronized(Companion) {
        if (isBlocked && isNeeded(packageName)) return "protected"
        val error = write(packageName, isBlocked)
        if (error == null) save(if (isBlocked) blocked() + packageName else blocked() - packageName)
        return error
    }

    /** Повертає заборони після перезавантаження. @return false, якщо хоч одна не діє. */
    fun apply(): Boolean = synchronized(Companion) {
        // Архівований повернеться тим самим, а до того забороняти нічого.
        val (archived, gone) = blocked().filter { uid(it) == null }.partition(isArchived)
        // Встановлений знову застосунок — уже новий, і заборони для нього ніхто не просив.
        if (gone.isNotEmpty()) save(blocked() - gone.toSet())
        return (blocked() - archived.toSet()).map { write(it, true) == null }.all { it }.also { if (it) prefs.edit { putInt(KEY_BOOT, bootCount()) } }
    }

    /** Система пам'ятає заборони до перезавантаження, а процес застосунку створює щоразу заради віджета. */
    internal val isApplied: Boolean get() = bootCount().let { it > 0 && prefs.getInt(KEY_BOOT, 0) == it }

    private fun bootCount() = Settings.Global.getInt(app.contentResolver, Settings.Global.BOOT_COUNT, 0)

    private fun save(names: Set<String>) = prefs.edit(commit = true) { putStringSet(KEY, names) }

    private fun write(packageName: String, isBlocked: Boolean): String? {
        val name = RootManager.shellQuote(packageName)
        // Без самого ланцюжка правила в ньому не діють. Вимикати його не беремося: ним може користуватися й інша програма.
        val chain = if (isBlocked) "cmd connectivity set-chain3-enabled true 2>&1; " else ""
        val result = exec("${chain}cmd connectivity set-package-networking-enabled ${!isBlocked} $name 2>&1")
        val now = exec("cmd connectivity get-chain3-enabled; cmd connectivity get-package-networking-enabled $name").out
        val isDone = if (isBlocked) "chain:enabled" in now && "$packageName:deny" in now else "$packageName:allow" in now
        if (isDone) return null
        return result.out.lineSequence().firstOrNull { it.isNotBlank() }?.trim()?.take(200) ?: result.err.ifBlank { "code ${result.code}" }
    }

    private fun isNeeded(packageName: String): Boolean {
        val uid = uid(packageName) ?: return false
        return SystemApps(app).protectedAmong(packages.getPackagesForUid(uid).orEmpty().toList() + packageName).isNotEmpty()
    }

    private fun uid(name: String): Int? = runCatching { packages.getApplicationInfo(name, PackageManager.MATCH_DISABLED_COMPONENTS).uid }.getOrNull()

    private fun installed(): List<ApplicationInfo> =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) packages.getInstalledApplications(PackageManager.ApplicationInfoFlags.of(0))
        else packages.getInstalledApplications(0)

    companion object {
        private const val KEY = "blocked"
        private const val KEY_BOOT = "applied_boot"
        private val CHAIN = Regex("chain:(enabled|disabled)")

        /** Від Android 15 застосунок можна архівувати: файлів уже немає, а дані й сам він для користувача лишаються. */
        private fun isArchived(app: Context, name: String): Boolean = Build.VERSION.SDK_INT >= Build.VERSION_CODES.VANILLA_ICE_CREAM && runCatching {
            app.packageManager.getPackageInfo(name, PackageManager.PackageInfoFlags.of(PackageManager.MATCH_ARCHIVED_PACKAGES)).archiveTimeMillis > 0
        }.getOrDefault(false)

        fun get(context: Context) = NetBlocks(context.applicationContext) { Privileged.exec(it) }

        /** Shizuku, коли запускається, сама будить застосунок, тож постійна служба для цього не потрібна. */
        fun applyIfNeeded(context: Context): Boolean {
            val blocks = get(context)
            return blocks.blocked().isEmpty() || blocks.isApplied || (Privileged.level() != PrivilegeLevel.NONE && blocks.apply())
        }
    }
}
