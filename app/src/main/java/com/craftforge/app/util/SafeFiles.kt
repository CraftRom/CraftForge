package com.craftforge.app.util

import android.util.AtomicFile
import java.io.File
import java.io.Reader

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

/** Читає не більше [max] символів: вибрати можна будь-який файл, зокрема й величезний. */
internal fun Reader.readAtMost(max: Int): String {
    val buffer = CharArray(max)
    var length = 0
    while (length < max) {
        val read = read(buffer, length, max - length)
        if (read < 0) break
        length += read
    }
    return String(buffer, 0, length)
}
