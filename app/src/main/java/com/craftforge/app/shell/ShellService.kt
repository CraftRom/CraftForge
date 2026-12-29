package com.craftforge.app.shell

import android.os.Bundle
import androidx.annotation.Keep
import com.craftforge.app.util.RootManager
import kotlin.system.exitProcess

/** Працює в окремому процесі, який Shizuku запускає від імені shell (adb) або root. */
@Keep
class ShellService : IShellService.Stub() {

    override fun destroy() = exitProcess(0)

    override fun exec(command: String, timeoutSec: Long): Bundle {
        val result = RootManager.execPlain(command, timeoutSec)
        return Bundle().apply {
            putInt(CODE, result.code)
            // Відповідь понад 1 МБ Binder не передасть.
            putString(OUT, result.out.take(MAX_CHARS))
            putString(ERR, result.err.take(MAX_CHARS / 10))
        }
    }

    companion object {
        const val CODE = "code"
        const val OUT = "out"
        const val ERR = "err"
        internal const val MAX_CHARS = 200_000
    }
}
