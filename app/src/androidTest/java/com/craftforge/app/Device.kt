package com.craftforge.app

import android.os.Build
import android.os.ParcelFileDescriptor
import android.os.SystemClock
import androidx.test.platform.app.InstrumentationRegistry

/** Команда від імені shell. Повертає її вивід. */
internal fun shell(command: String): String =
    ParcelFileDescriptor.AutoCloseInputStream(InstrumentationRegistry.getInstrumentation().uiAutomation.executeShellCommand(command))
        .bufferedReader().use { it.readText() }

/** Без дозволу запит системи закрив би екран застосунку. */
internal fun allowNotifications() {
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return
    val app = InstrumentationRegistry.getInstrumentation().targetContext
    InstrumentationRegistry.getInstrumentation().uiAutomation.grantRuntimePermission(app.packageName, "android.permission.POST_NOTIFICATIONS")
}

/** Емулятор у CI повільний, тож межа щедра: успішна перевірка завершується одразу. */
internal fun await(timeoutMs: Long = 30_000, condition: () -> Boolean): Boolean {
    val end = SystemClock.elapsedRealtime() + timeoutMs
    while (!condition()) {
        if (SystemClock.elapsedRealtime() > end) return false
        Thread.sleep(100)
    }
    return true
}
