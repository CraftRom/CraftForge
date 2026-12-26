package com.craftforge.app.util

import java.io.InputStream
import java.io.OutputStream
import java.util.UUID
import java.util.concurrent.Executors
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeoutException
import java.util.concurrent.TimeUnit

/**
 * Постійна інтерактивна оболонка. Один процес `su` обслуговує всі короткі команди замість
 * запуску нового на кожне читання вузла (сотні процесів та сповіщень root-менеджера на екран).
 *
 * Команди виконуються послідовно. Після тайм-ауту або смерті процесу екземпляр непридатний:
 * [isAlive] повертає false, і власник має створити новий.
 */
internal class RootShell(command: List<String>) {

    private val process: Process = ProcessBuilder(command).start()
    private val stdin: OutputStream = process.outputStream
    private val writer = Executors.newSingleThreadExecutor { task ->
        Thread(task, "root-shell-in").apply { isDaemon = true }
    }
    private val outLines = LinkedBlockingQueue<Line>()
    private val errLines = LinkedBlockingQueue<Line>()

    @Volatile
    private var closed = false

    val isAlive: Boolean get() = !closed && process.isAlive

    init {
        pump(process.inputStream, outLines, "root-shell-out")
        pump(process.errorStream, errLines, "root-shell-err")
    }

    @Synchronized
    fun exec(cmd: String, timeoutSec: Long): RootManager.CmdResult {
        if (!isAlive) return failure("shell_dead")
        val marker = "__CF_${UUID.randomUUID()}__"
        val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(timeoutSec)

        // Підоболонка + eval: `exit` чи синтаксична помилка в команді не вбивають саму сесію,
        // а /dev/null не дає команді з'їсти наступні рядки нашого stdin.
        val script = "( eval ${RootManager.shellQuote(cmd)} ) </dev/null\n" +
            "__cf_rc=\$?; printf '\\n%s %s\\n' '$marker' \"\$__cf_rc\"; printf '\\n%s\\n' '$marker' >&2\n"

        return try {
            // A stalled su may stop consuming stdin before the command fits in the pipe.
            writer.submit {
                stdin.write(script.toByteArray())
                stdin.flush()
            }.get(deadline - System.nanoTime(), TimeUnit.NANOSECONDS)
            val out = readUntil(outLines, marker, deadline)
            val err = readUntil(errLines, marker, deadline)
            if (out == null || err == null) {
                val timedOut = System.nanoTime() >= deadline
                close()
                failure(if (timedOut) "timeout" else "shell_dead")
            } else {
                RootManager.CmdResult(out.tail.toIntOrNull() ?: -1, out.text.trim(), err.text.trim(), used = "shell")
            }
        } catch (t: Exception) {
            close()
            if (t is InterruptedException) Thread.currentThread().interrupt()
            failure(if (t is TimeoutException) "timeout" else t.message ?: "exception")
        }
    }

    fun close() {
        closed = true
        writer.shutdownNow()
        // Kill before closing stdin, which may still be locked by a blocked writer.
        process.destroyForcibly()
    }

    private class Line(val text: String?)
    private class Captured(val text: String, val tail: String)

    private fun readUntil(queue: LinkedBlockingQueue<Line>, marker: String, deadline: Long): Captured? {
        val text = StringBuilder()
        while (true) {
            val line = queue.poll(deadline - System.nanoTime(), TimeUnit.NANOSECONDS) ?: return null
            val value = line.text ?: return null
            if (value.startsWith(marker)) return Captured(text.toString(), value.removePrefix(marker).trim())
            text.append(value).append('\n')
        }
    }

    private fun pump(stream: InputStream, queue: LinkedBlockingQueue<Line>, name: String) {
        Thread({
            runCatching { stream.bufferedReader().forEachLine { queue.put(Line(it)) } }
            queue.put(Line(null))
        }, name).apply { isDaemon = true }.start()
    }

    private fun failure(reason: String) = RootManager.CmdResult(-1, "", reason, used = "shell")
}
