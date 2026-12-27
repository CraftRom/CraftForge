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

    fun isTweakKey(key: String): Boolean = TWEAK_KEY.matches(key) && !OBSOLETE_KEY.matches(key)

    /** Замінює всі збережені твіки, але не чіпає налаштувань самого застосунку (наприклад, автозастосування). */
    fun replaceSaved(prefs: SharedPreferences, tweaks: Map<String, String>, extra: SharedPreferences.Editor.() -> Unit = {}) {
        val old = tweakKeys(prefs)
        prefs.edit(commit = true) {
            old.forEach(::remove)
            tweaks.forEach { (key, value) -> putString(key, value) }
            extra()
        }
    }

    /** Лишилися від старих версій і при старті не застосовуються, тож їх не рахуємо. */
    private val OBSOLETE_KEY = Regex("core_.+|saved_thermal|saved_mc|saved_mc_power|saved_pc|saved_power_collapse")

    fun savedCount(prefs: SharedPreferences): Int = tweakKeys(prefs).count(::isTweakKey)

    /** Збережені твіки разом зі значеннями, без інших налаштувань застосунку. */
    fun saved(prefs: SharedPreferences): Map<String, String> =
        tweakKeys(prefs).filter(::isTweakKey).associateWith { prefs.all[it].toString() }

    /**
     * Зберігає межу частоти. Якщо вона перетнула іншу збережену межу, ядро вже підтягнуло ту сусідню,
     * тож оновлюємо і її: інакше після перезавантаження стара межа скасувала б новий вибір.
     */
    fun saveFrequencyLimit(prefs: SharedPreferences, minKey: String, maxKey: String, isMax: Boolean, value: Long) {
        val otherKey = if (isMax) minKey else maxKey
        val other = prefs.getString(otherKey, null)?.toLongOrNull()
        val crossed = other != null && if (isMax) other > value else other < value
        prefs.edit {
            putString(if (isMax) maxKey else minKey, value.toString())
            if (crossed) putString(otherKey, value.toString())
        }
    }

    private fun tweakKeys(prefs: SharedPreferences): List<String> = prefs.all.keys.filter(TWEAK_KEY::matches)
}
