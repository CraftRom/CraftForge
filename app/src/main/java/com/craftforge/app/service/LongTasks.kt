package com.craftforge.app.service

import android.content.Context
import android.os.PowerManager
import androidx.annotation.StringRes
import com.craftforge.app.R
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update

/**
 * Дії, які користувач почав на екрані, але які тривають довше за сам екран. Згорнутий застосунок Android за кілька
 * секунд заморожує: завантаження обірвалося б, а перебудова ZRAM стояла б із вимкненою підкачкою. Тому на час
 * такої дії процес тримає [TweaksService].
 */
internal object LongTasks {

    /** Лише межа: довшу дію система доробить, коли телефон прокинеться. */
    private const val WAKE_MS = 10 * 60_000L

    private val running = MutableStateFlow(0)

    /** Викликати, поки застосунок ще на екрані: згорнутому Android службу запустити не дасть, і дія йтиме без захисту. */
    suspend fun <T> run(context: Context, @StringRes text: Int = R.string.long_task_running, work: suspend () -> T): T {
        // Окремий для кожної дії: коротша не повинна відпускати процесор посеред довшої.
        val lock = context.getSystemService(PowerManager::class.java).newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "CraftForge:task")
        lock.setReferenceCounted(false)
        // До запуску служби: інакше вона не побачила б, на що чекати.
        running.update { it + 1 }
        try {
            lock.acquire(WAKE_MS)
            TweaksService.hold(context, text)
            return work()
        } finally {
            if (lock.isHeld) lock.release()
            running.update { it - 1 }
        }
    }

    suspend fun awaitAll() {
        running.first { it == 0 }
    }
}
