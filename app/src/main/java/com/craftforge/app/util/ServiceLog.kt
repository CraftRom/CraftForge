package com.craftforge.app.util

import android.content.Context
import java.io.File
import java.time.Instant

/** Коли й чому фонові служби не запустилися або зупинилися. Лишається на телефоні й потрапляє лише у звіт, який надсилає сам користувач. */
class ServiceLog internal constructor(private val file: File, private val now: () -> Long = System::currentTimeMillis) {

    /** Викликають і з головного потоку, але рядок один, а відмови рідкісні. Журнал не повинен зламати саму службу. */
    fun add(service: String, problem: String) {
        synchronized(LOCK) {
            runCatching {
                val line = "${Instant.ofEpochMilli(now())} $service: ${problem.lineSequence().first().take(MAX_CHARS)}"
                file.replaceText((list() + line).takeLast(MAX_LINES).joinToString("\n"))
            }
        }
    }

    fun add(service: String, error: Throwable) = add(service, "${error.javaClass.simpleName} ${error.message.orEmpty()}".trim())

    /** Найновіші останні. */
    fun list(): List<String> = synchronized(LOCK) {
        runCatching { if (file.exists()) file.readLines().filter { it.isNotBlank() } else emptyList() }.getOrDefault(emptyList())
    }

    fun clear() {
        synchronized(LOCK) { file.delete() }
    }

    companion object {
        private val LOCK = Any()
        internal const val MAX_LINES = 50
        private const val MAX_CHARS = 300

        fun open(context: Context) = ServiceLog(File(context.applicationContext.filesDir, "service-log.txt"))
    }
}
