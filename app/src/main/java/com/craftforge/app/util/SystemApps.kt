package com.craftforge.app.util

import android.content.Context
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.os.Build
import android.os.Process
import android.provider.Settings
import android.provider.Telephony
import android.telecom.TelecomManager
import android.webkit.WebView
import androidx.core.content.edit
import androidx.core.net.toUri
import com.craftforge.app.shell.Privileged
import com.craftforge.app.shell.ShizukuAccess
import java.util.Locale

enum class AppState { ENABLED, DISABLED, REMOVED }

/**
 * @param isHidden застосунку немає на робочому столі.
 * @param isProtected без нього телефон може не запуститися, тож змінювати його не даємо.
 * @param isSystem передвстановлений; інакше його встановив користувач, і прибрати його так, щоб потім повернути, не можна.
 * @param isQuiet через CraftForge заборонено працювати у фоні.
 */
data class SystemApp(
    val packageName: String, val name: String, val state: AppState, val isHidden: Boolean, val isProtected: Boolean, val isSystem: Boolean = true, val isQuiet: Boolean = false
)

/** Дозволи роботи у фоні. Діють на сам пакет, а не на номер, який він може ділити з потрібним. */
private fun background(mode: String) = listOf("RUN_IN_BACKGROUND", "RUN_ANY_IN_BACKGROUND", "START_FOREGROUND", "WAKE_LOCK")
    .joinToString("; ") { "cmd appops set --user %1\$d %2\$s $it $mode 2>&1" }

enum class AppAction(internal val result: AppState, private val command: String) {
    DISABLE(AppState.DISABLED, "pm disable-user --user %d %s"),
    ENABLE(AppState.ENABLED, "pm enable --user %d %s"),

    /** Файл лишається в системі, а дані — у користувача, тож [RESTORE] повертає застосунок без інтернету. */
    REMOVE(AppState.REMOVED, "pm uninstall -k --user %d %s"),
    RESTORE(AppState.ENABLED, "cmd package install-existing --user %d %s"),

    /** HyperOS 4 не дає ні вимкнути, ні прибрати застосунки із системного розділу, а це дозволяє. */
    QUIET(AppState.ENABLED, background("ignore") + "; am force-stop --user %1\$d %2\$s"),
    LOUD(AppState.ENABLED, background("default"));

    /** Не мовою телефону: арабською чи перською номер користувача записався б іншими цифрами. */
    internal fun commandFor(user: Int, packageName: String) = command.format(Locale.ROOT, user, RootManager.shellQuote(packageName))
}

/**
 * Те, що радять вимикати всі знайдені переліки й без чого телефон працює як раніше. Спірного (GetApps, Joyose,
 * MIUI Daemon) тут навмисно немає: його можна вимкнути окремо.
 */
enum class AppSet(val packages: Set<String>) {
    ADS(setOf("com.miui.msa.global", "com.miui.systemAdSolution", "com.miui.analytics", "com.miui.analytics.go", "com.miui.bugreport")),
    FACEBOOK(setOf("com.facebook.appmanager", "com.facebook.services", "com.facebook.system"));

    fun activeIn(apps: List<SystemApp>) = apps.filter { it.packageName in packages && it.state == AppState.ENABLED && !it.isQuiet && !it.isProtected && it.isSystem }
}

/** Усі застосунки, зокрема передвстановлені, яких HyperOS не показує. Викликати поза головним потоком. */
class SystemApps(context: Context) {
    private val app = context.applicationContext
    private val packages = app.packageManager
    private val prefs = app.getSharedPreferences("SystemApps", Context.MODE_PRIVATE)

    /** Вимкнені чи прибрані через CraftForge: лише їх повертає «Повернути все». */
    fun changedHere(): Set<String> = prefs.getStringSet(KEY_CHANGED, null).orEmpty().toSet()

    /** @return назви застосунків, які змінити не вдалося, з причинами. */
    fun turnOff(targets: List<SystemApp>): Map<String, String> = targets.mapNotNull { target ->
        // Новіші HyperOS забороняють вимикати частину застосунків, але дозволяють прибрати для користувача.
        if (change(target.packageName, AppAction.DISABLE) == null) null
        else change(target.packageName, AppAction.REMOVE)?.let { reason -> change(target.packageName, AppAction.QUIET)?.let { target.name to reason } }
    }.toMap()

    fun restore(targets: List<SystemApp>): Map<String, String> = targets.mapNotNull { target ->
        when (target.state) {
            AppState.ENABLED -> if (target.isQuiet) change(target.packageName, AppAction.LOUD) else null
            AppState.DISABLED -> change(target.packageName, AppAction.ENABLE)
            AppState.REMOVED -> change(target.packageName, AppAction.RESTORE)
        }?.let { target.name to it }
    }.toMap()

    fun list(): List<SystemApp> {
        val withIcon = launchable()
        val required = requiredNow()
        val quiet = quiet()
        return installed()
            // Накладки без коду — це лише оформлення, вимикати їх окремо немає сенсу.
            .filter { it.flags and ApplicationInfo.FLAG_HAS_CODE != 0 }
            // Від видаленого користувачем лишаються хіба що дані, повертати нічого.
            .filter { isSystem(it) || stateOf(it) != AppState.REMOVED }
            .map { info ->
                SystemApp(
                    info.packageName, info.loadLabel(packages).toString(), stateOf(info),
                    isHidden = info.packageName !in withIcon,
                    isProtected = isProtected(info, required), isSystem = isSystem(info), isQuiet = info.packageName in quiet
                )
            }
            .sortedBy { it.name.lowercase() }
    }

    /** @return null у разі успіху або причину відмови. */
    fun change(packageName: String, action: AppAction): String? {
        val before = info(packageName) ?: return "package not found"
        if (action == AppAction.QUIET || action == AppAction.LOUD) return setQuiet(before, action)
        val isTakenAway = action == AppAction.DISABLE || action == AppAction.REMOVE
        if (isTakenAway && isProtected(before, requiredNow())) return "protected"
        // Файл такого застосунку система видалила б назавжди.
        if (action == AppAction.REMOVE && !isSystem(before)) return "not a system app"
        val result = Privileged.exec(action.commandFor(Process.myUid() / USER_RANGE, packageName) + " 2>&1")
        // pm часто завершується з кодом 0, навіть коли прошивка відмовила.
        if (info(packageName)?.let(::stateOf) == action.result) {
            synchronized(Companion) {
                val changed = changedHere().let { if (isTakenAway) it + packageName else it - packageName }
                prefs.edit(commit = true) { putStringSet(KEY_CHANGED, changed) }
            }
            return null
        }
        return reason(result)
    }

    private fun reason(result: RootManager.CmdResult) =
        result.out.lineSequence().firstOrNull { it.isNotBlank() }?.trim()?.take(200) ?: result.err.ifBlank { "code ${result.code}" }

    private fun quiet(): Set<String> = prefs.getStringSet(KEY_QUIET, null).orEmpty().toSet()

    private fun setQuiet(info: ApplicationInfo, action: AppAction): String? {
        val isOn = action == AppAction.QUIET
        if (isOn && isProtected(info, requiredNow())) return "protected"
        val user = Process.myUid() / USER_RANGE
        val result = Privileged.exec(action.commandFor(user, info.packageName) + " 2>&1")
        // Успіх видно лише з переліку: сама команда про відмову прошивки мовчить.
        val now = Privileged.exec("cmd appops query-op --user $user START_FOREGROUND ignore")
        if (!now.ok || (info.packageName in now.out.lines().map { it.trim() }) != isOn) return reason(result)
        synchronized(Companion) {
            prefs.edit(commit = true) { putStringSet(KEY_QUIET, if (isOn) quiet() + info.packageName else quiet() - info.packageName) }
        }
        return null
    }

    /** Ті з [names], без яких телефон не працює як слід. */
    internal fun protectedAmong(names: List<String>): Set<String> {
        val required = requiredNow()
        return names.filterTo(mutableSetOf()) { name -> info(name)?.let { isProtected(it, required) } == true }
    }

    private fun installed(): List<ApplicationInfo> =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            packages.getInstalledApplications(PackageManager.ApplicationInfoFlags.of(FLAGS.toLong()))
        } else {
            packages.getInstalledApplications(FLAGS)
        }

    private fun info(name: String): ApplicationInfo? = runCatching {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            packages.getApplicationInfo(name, PackageManager.ApplicationInfoFlags.of(FLAGS.toLong()))
        } else {
            packages.getApplicationInfo(name, FLAGS)
        }
    }.getOrNull()

    private fun isSystem(info: ApplicationInfo) = info.flags and ApplicationInfo.FLAG_SYSTEM != 0

    private fun stateOf(info: ApplicationInfo) = when {
        info.flags and ApplicationInfo.FLAG_INSTALLED == 0 -> AppState.REMOVED
        !info.enabled -> AppState.DISABLED
        else -> AppState.ENABLED
    }

    private fun launchable(): Set<String> = packages
        .queryIntentActivities(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER), PackageManager.MATCH_DISABLED_COMPONENTS)
        .mapTo(mutableSetOf()) { it.activityInfo.packageName }

    /** Те, чим телефон користується просто зараз: на різних прошивках це різні застосунки. */
    private fun requiredNow(): Set<String> = buildSet {
        add(app.packageName)
        add(ShizukuAccess.PACKAGE)
        ShizukuAccess.managerPackage(app)?.let(::add)
        fun secure(name: String) = Settings.Secure.getString(app.contentResolver, name)?.substringBefore('/')?.let(::add)
        secure(Settings.Secure.DEFAULT_INPUT_METHOD)
        // Коли дзвонилок кілька, намір веде до вікна вибору, а не до жодної з них.
        val telecom = app.getSystemService(TelecomManager::class.java)
        listOf(
            { telecom?.defaultDialerPackage }, { telecom?.systemDialerPackage }, { Telephony.Sms.getDefaultSmsPackage(app) }
        ).forEach { find -> runCatching(find).getOrNull()?.let(::add) }
        runCatching { WebView.getCurrentWebViewPackage()?.packageName }.getOrNull()?.let(::add)
        packages.queryIntentActivities(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME), 0).forEach { add(it.activityInfo.packageName) }
        listOf(Intent(Intent.ACTION_DIAL), Intent(Settings.ACTION_SETTINGS))
            .forEach { intent -> intent.resolveActivity(packages)?.packageName?.let(::add) }
        // У кожного виробника вони свої: встановлювач, дозволи й вибір файлів.
        listOf(
            Intent(Intent.ACTION_DELETE, "package:${app.packageName}".toUri()), Intent("android.intent.action.MANAGE_PERMISSIONS"),
            Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("*/*")
        ).forEach { intent -> packages.queryIntentActivities(intent, PackageManager.MATCH_SYSTEM_ONLY).forEach { add(it.activityInfo.packageName) } }
    }

    private fun isProtected(info: ApplicationInfo, required: Set<String>): Boolean =
        info.uid % USER_RANGE < Process.FIRST_APPLICATION_UID ||
            info.flags and ApplicationInfo.FLAG_PERSISTENT != 0 ||
            info.sourceDir.orEmpty().startsWith("/apex/") ||
            info.packageName in required ||
            info.packageName in PROTECTED ||
            PROTECTED_PREFIXES.any(info.packageName::startsWith)

    internal companion object {
        private const val KEY_CHANGED = "changed"
        private const val KEY_QUIET = "quiet"
        const val USER_RANGE = 100_000
        const val FLAGS = PackageManager.MATCH_UNINSTALLED_PACKAGES or PackageManager.MATCH_DISABLED_COMPONENTS

        val PROTECTED_PREFIXES = listOf(
            "com.android.providers.", "com.android.networkstack", "com.google.android.networkstack",
            "com.android.wifi", "com.android.server.", "com.google.android.overlay.", "com.qualcomm.", "com.mediatek.",
            "com.samsung.android.wifi.", "com.motorola.android.providers."
        )

        /** Без них прошивка не завантажується, губить дозволи, зв'язок чи робочий стіл. Джерела — у docs/HIDDEN_SETTINGS.md. */
        val PROTECTED = setOf(
            "android", "com.android.systemui", "com.android.settings", "com.android.phone", "com.android.shell", "com.android.keychain",
            "com.android.packageinstaller", "com.google.android.packageinstaller", "com.android.permissioncontroller",
            "com.google.android.permissioncontroller", "com.android.provision", "com.android.certinstaller", "com.android.updater",
            "com.android.localtransport", "com.android.statementservice", "com.android.documentsui", "com.google.android.documentsui",
            "com.google.android.ext.services", "com.google.android.modulemetadata", "com.google.android.webview", "com.android.webview",
            "com.google.android.gsf", "com.google.android.gms",
            "com.miui.home", "com.mi.android.globallauncher", "com.miui.system", "com.miui.rom", "com.miui.core",
            "com.miui.securitycenter", "com.miui.securitycore", "com.miui.securityadd", "com.lbe.security.miui",
            "com.miui.packageinstaller", "com.miui.global.packageinstaller", "com.miui.powerkeeper", "com.miui.notification",
            "com.xiaomi.finddevice", "com.xiaomi.misettings", "com.xiaomi.micloud.sdk", "com.xiaomi.account", "com.xiaomi.powerchecker",
            // Android і Pixel
            "com.android.wm.shell", "com.android.mtp", "com.android.defcontainer", "com.android.sdksandbox", "com.google.android.sdksandbox",
            "com.google.android.rkpdapp", "com.google.android.pixelsystemservice",
            // Samsung
            "com.samsung.android.permissioncontroller", "com.samsung.android.packageinstaller", "com.samsung.android.networkstack",
            "com.samsung.android.incallui", "com.sec.imsservice", "com.sec.epdg", "com.sec.android.app.simsettingmgr", "com.samsung.networkui",
            "com.samsung.android.communicationservice", "com.samsung.android.sm.policy", "com.samsung.android.applock",
            "com.samsung.android.kgclient", "com.samsung.knox.keychain", "com.wssyncmldm",
            // OPPO, OnePlus і realme
            "com.coloros.safecenter", "com.coloros.securitypermission", "com.oplus.safecenter", "com.oplus.securitypermission",
            "com.oplus.appplatform", "com.oplus.exsystemservice", "com.oplus.notificationmanager", "com.oplus.wirelesssettings",
            "com.oplus.ota", "com.heytap.appplatform",
            // vivo, Motorola, Honor, Huawei, Transsion
            "com.vivo.permissionmanager", "com.iqoo.secure", "com.bbk.updater", "com.motorola.msimsettings", "com.motorola.ccc.ota",
            "com.hihonor.systemmanager", "com.huawei.systemmanager", "com.transsion.hilauncher",
            // LineageOS та прошивки на її основі
            "lineageos.platform", "org.lineageos.updater"
        )
    }
}
