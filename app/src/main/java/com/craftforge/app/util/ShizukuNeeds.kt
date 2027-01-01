package com.craftforge.app.util

import android.content.Context
import androidx.annotation.StringRes
import com.craftforge.app.R
import com.craftforge.app.shell.PrivilegeLevel
import com.craftforge.app.shell.Privileged
import com.craftforge.app.shell.ShizukuAccess
import com.craftforge.app.shell.ShizukuState
import kotlinx.coroutines.delay

/**
 * Увімкнене користувачем, що без Shizuku чи root зараз не діє. Без root Shizuku зупиняється з кожним перезавантаженням,
 * і помітити це інакше нелегко. Викликати поза головним потоком.
 */
object ShizukuNeeds {

    /** Права не перевіряє. @return назви можливостей. */
    @StringRes
    internal fun wanted(context: Context): List<Int> {
        val blocks = NetBlocks.get(context)
        val rates = RefreshRates.get(context)
        val modes = SystemModes.get(context).rules.value
        // Звичайні налаштування з цим дозволом змінює сам застосунок.
        val hasSettings = SettingsShell.isGranted(context)
        return listOfNotNull(
            R.string.block_title.takeIf { blocks.blocked().isNotEmpty() && !blocks.isApplied },
            R.string.rate_title.takeIf { rates.rules.value.isActive && !(hasSettings && rates.worksWithoutShell()) },
            R.string.modes_title.takeIf { modes.isActive && !(hasSettings && SystemMode.DARK_THEME !in modes.modes) }
        )
    }

    /** Запиту root не показує: доки відповіді на нього немає, не діє нічого не стверджуємо. */
    fun missing(context: Context): List<Int> =
        if (RootManager.rootState != false || ShizukuAccess.state.value == ShizukuState.READY) emptyList() else wanted(context)

    /** Root питаємо, лише якщо він справді для чогось потрібен. */
    internal fun isNeededAfterBoot(context: Context): Boolean = wanted(context).isNotEmpty() && Privileged.level() == PrivilegeLevel.NONE

    /** Нові версії Shizuku запускаються самі, щойно з'явиться Wi-Fi, тож спершу даємо їм час. */
    suspend fun remindAfterBoot(context: Context, waitMs: Long = 60_000) {
        delay(waitMs)
        if (isNeededAfterBoot(context)) KernelOperationNotifier.showShizukuNeeded(context)
    }
}
