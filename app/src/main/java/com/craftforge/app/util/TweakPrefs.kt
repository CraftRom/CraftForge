package com.craftforge.app.util

import android.content.Context
import android.content.SharedPreferences
import androidx.core.content.edit

/**
 * Сховище збережених твіків. Файл виключено з резервних копій (res/xml/data_extraction_rules.xml):
 * частоти й пороги одного пристрою не можна автоматично застосовувати на іншому.
 */
object TweakPrefs {
    private const val FILE_NAME = "TweaksPrefs"
    private val TWEAK_KEY = Regex("saved_.+|cluster_\\d+_.+|core_\\d+_online")

    fun open(context: Context): SharedPreferences =
        context.getSharedPreferences(FILE_NAME, Context.MODE_PRIVATE)

    /** Стани ядер лишилися від старих версій і при старті не застосовуються, тож їх не рахуємо. */
    fun savedCount(prefs: SharedPreferences): Int = tweakKeys(prefs).count { !it.startsWith("core_") }

    /** Забуває твіки, але не чіпає налаштувань самого застосунку (наприклад, автозастосування). */
    fun clearSaved(prefs: SharedPreferences) {
        val keys = tweakKeys(prefs)
        prefs.edit { keys.forEach(::remove) }
    }

    private fun tweakKeys(prefs: SharedPreferences): List<String> = prefs.all.keys.filter(TWEAK_KEY::matches)
}
