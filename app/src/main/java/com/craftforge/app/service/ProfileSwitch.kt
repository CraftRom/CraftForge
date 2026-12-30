package com.craftforge.app.service

import android.content.Context
import android.widget.Toast
import androidx.annotation.StringRes
import com.craftforge.app.R
import com.craftforge.app.ui.screens.profileTitle
import com.craftforge.app.ui.screens.tweakScope
import com.craftforge.app.util.AutoProfiles
import com.craftforge.app.util.RootManager
import com.craftforge.app.util.TweakApplier
import com.craftforge.app.util.TweakPrefs
import com.craftforge.app.util.TweakProfile
import com.craftforge.app.util.TweakProfiles
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Перемикання профілю поза застосунком: плитками й ярликами. */
internal object ProfileSwitch {

    sealed interface Choice {
        data class Apply(val profile: TweakProfile) : Choice
        data class Refuse(@param:StringRes val reason: Int) : Choice
    }

    /** Спільне для всіх плиток і ярликів: система створює їх заново щоразу, а перемикання має бути одне. */
    @Volatile
    private var job: Job? = null

    val isActive: Boolean get() = job?.isActive == true

    /** Готові профілі та власні, як їх показує плитка. */
    fun choices(context: Context): List<TweakProfile> {
        val profiles = TweakProfiles.open(context)
        return listOfNotNull(
            TweakProfile(context.getString(R.string.profile_stock), emptyMap()),
            profiles.economy()?.let { TweakProfile(context.getString(R.string.profile_economy), it) }
        ) + profiles.list()
    }

    /** Чи зникне щось після перемикання: такий набір поза застосунком не чіпаємо. */
    fun isUnsaved(context: Context, current: Map<String, String>) = choices(context).none { it.tweaks == current }

    /** Профіль за посиланням, якщо перемикання на нього нічого не зітре. */
    suspend fun choose(context: Context, ref: String, current: Map<String, String>): Choice {
        val tweaks = TweakProfiles.open(context).resolve(ref, create = true)
        return when {
            tweaks == null -> Choice.Refuse(R.string.profile_missing)
            isUnsaved(context, current) -> Choice.Refuse(R.string.profile_unsaved)
            else -> Choice.Apply(TweakProfile(context.profileTitle(ref), tweaks))
        }
    }

    /**
     * @param isQuiet не повідомляти про успіх: плитка й так його показує.
     * @param choose отримує теперішній вибір користувача, навіть якщо зараз діє автоматичний профіль.
     */
    fun start(context: Context, isQuiet: Boolean, onFinished: () -> Unit = {}, choose: suspend (current: Map<String, String>) -> Choice) {
        if (isActive) return
        val app = context.applicationContext
        val prefs = TweakPrefs.open(app)
        // Область застосунку: панель чи ярлик можуть закрити раніше, ніж завершиться запис.
        job = tweakScope.launch {
            try {
                val message = LongTasks.run(app, R.string.profile_applying) {
                    withContext(Dispatchers.IO) {
                        if (!RootManager.hasRoot()) return@withContext app.getString(R.string.profile_no_root)
                        val auto = AutoProfiles.get(app)
                        val profile = when (val choice = choose(auto.base(prefs))) {
                            is Choice.Refuse -> return@withContext app.getString(choice.reason)
                            is Choice.Apply -> choice.profile
                        }
                        val summary = TweakApplier.switchTo(prefs, profile.tweaks, auto)
                        when {
                            summary.rebootNeeded -> app.getString(R.string.tweaks_reset_done)
                            summary.failed > 0 -> app.getString(R.string.profile_applied_partly, profile.name, summary.failed)
                            isQuiet -> null
                            else -> app.getString(R.string.profile_applied, profile.name)
                        }
                    }
                }
                message?.let { Toast.makeText(app, it, Toast.LENGTH_LONG).show() }
            } finally {
                job = null
                onFinished()
            }
        }
    }
}
