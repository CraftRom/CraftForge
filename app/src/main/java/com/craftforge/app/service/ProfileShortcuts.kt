package com.craftforge.app.service

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.content.pm.ShortcutInfo
import android.content.pm.ShortcutManager
import android.graphics.drawable.Icon
import android.os.Bundle
import com.craftforge.app.R
import com.craftforge.app.ui.screens.profileTitle
import com.craftforge.app.util.TweakProfiles

/** Вмикає профіль з ярлика й одразу зникає. Інші застосунки її не запустять: ярлик система відкриває від нашого імені. */
class ProfileShortcutActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val app = applicationContext
        val ref = intent.getStringExtra(ProfileShortcuts.EXTRA_PROFILE)
        if (savedInstanceState == null && ref != null) ProfileSwitch.start(app, isQuiet = false) { ProfileSwitch.choose(app, ref, it) }
        finish()
    }
}

/** Ярлики профілів: у меню іконки застосунку та на головному екрані. */
object ProfileShortcuts {
    internal const val EXTRA_PROFILE = "profile"
    private const val ACTION = "com.craftforge.app.APPLY_PROFILE"

    /** Посилання на всі профілі, готові — першими: меню іконки показує лише кілька. */
    fun refs(context: Context): List<String> =
        listOf(TweakProfiles.STOCK, TweakProfiles.ECONOMY) + TweakProfiles.open(context).list().map { TweakProfiles.refOf(it.name) }

    /** @param isRooted без root профілі не діють, тож і в меню їм не місце. */
    fun refresh(context: Context, isRooted: Boolean) {
        val manager = context.getSystemService(ShortcutManager::class.java) ?: return
        // Лаунчер може не підтримувати ярликів чи обмежити частоту змін: профілям це не заважає.
        runCatching {
            if (!isRooted) return manager.removeAllDynamicShortcuts()
            val refs = refs(context)
            val pinned = manager.pinnedShortcuts
            val gone = pinned.filter { it.id !in refs && it.isEnabled }.map { it.id }
            if (gone.isNotEmpty()) manager.disableShortcuts(gone, context.getString(R.string.profile_missing))
            val back = pinned.filter { it.id in refs && !it.isEnabled }.map { it.id }
            if (back.isNotEmpty()) manager.enableShortcuts(back)
            manager.dynamicShortcuts = refs.take(manager.maxShortcutCountPerActivity).mapIndexed { index, ref -> shortcut(context, ref, index) }
        }
    }

    fun canPin(context: Context): Boolean = context.getSystemService(ShortcutManager::class.java)?.isRequestPinShortcutSupported == true

    /** Де саме поставити ярлик, питає вже лаунчер. */
    fun pin(context: Context, ref: String): Boolean = runCatching {
        context.getSystemService(ShortcutManager::class.java).requestPinShortcut(shortcut(context, ref), null)
    }.getOrDefault(false)

    private fun shortcut(context: Context, ref: String, rank: Int = 0): ShortcutInfo = ShortcutInfo.Builder(context, ref)
        .setShortLabel(context.profileTitle(ref))
        .setIcon(Icon.createWithResource(context, R.mipmap.ic_launcher))
        .setRank(rank)
        .setIntent(Intent(ACTION).setClass(context, ProfileShortcutActivity::class.java).putExtra(EXTRA_PROFILE, ref))
        .build()
}
