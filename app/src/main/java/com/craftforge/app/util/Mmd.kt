package com.craftforge.app.util

import android.os.Build

/**
 * Системна служба керування пам'яттю (Android 16+). Якщо її ввімкнув виробник, ZRAM вона створює сама, вже після
 * завантаження. Увімкненого ZRAM не чіпає, але якби застала його вимкненим посеред нашої перебудови, взялася б за
 * той самий пристрій.
 */
internal object Mmd {
    private const val ENABLED = "mmd.zram.enabled"
    private const val FLAG = "mmd.enabled_aconfig"
    private const val SERVICE = "init.svc.mmd"

    private const val SETUP = "init.svc.mmd_setup"

    val PROPS = listOf(ENABLED, FLAG, SERVICE, SETUP, "mmd.zram.size", "mmd.zram.comp_algorithm")

    @Volatile
    var isSettingUp: () -> Boolean = ::readIsSettingUp

    fun readIsSettingUp(): Boolean = Build.VERSION.SDK_INT >= 36 && isSettingUp(::prop)

    /** На частині прошивок налаштування виконує окрема служба, зокрема й у бекпортах. */
    fun setupRunning() = prop(SETUP) == "running"

    /** Саму службу init запускає лише після налаштування ZRAM. */
    fun isSettingUp(prop: (String) -> String): Boolean =
        prop(SETUP) == "running" || (prop(ENABLED) == "true" && prop(FLAG) != "false" && prop(SERVICE) != "running")

    /** SELinux може не показувати цих властивостей застосункам. */
    private fun prop(name: String): String =
        SystemProps.get(name).ifEmpty { RootManager.execRoot("getprop $name").takeIf { it.ok }?.out?.trim().orEmpty() }
}
