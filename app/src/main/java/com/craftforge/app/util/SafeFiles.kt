package com.craftforge.app.util

import android.util.AtomicFile
import java.io.File

/** Замінює вміст цілком або не змінює нічого: система може завершити застосунок і посеред запису. */
internal fun File.replaceText(text: String) {
    val file = AtomicFile(this)
    val out = file.startWrite()
    try {
        out.write(text.toByteArray())
    } catch (e: Exception) {
        file.failWrite(out)
        throw e
    }
    file.finishWrite(out)
}
