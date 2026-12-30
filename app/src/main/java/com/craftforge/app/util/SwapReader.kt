package com.craftforge.app.util

import java.io.File
import java.io.FileInputStream
import java.io.IOException
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.channels.FileChannel
import java.util.concurrent.atomic.AtomicInteger
import kotlin.concurrent.thread

/**
 * Повертає витіснені сторінки процесів у пам'ять. Працює окремим процесом із правами root (`app_process`).
 *
 * Ядра до 5.1 під час swapoff для кожної сторінки перебирають пам'ять усіх процесів, тож він триває хвилини. Коли ж
 * сторінку просто читають, ядро знаходить її одразу, але спільні сторінки й кеш можуть утримувати місце в ZRAM. Прочитане нікуди не потрапляє:
 * потрібне лише саме звертання. Те, що не прочиталося, забере звичайний swapoff.
 */
internal object SwapReader {
    private const val CHUNK_PAGES = 64
    private const val ENTRY_BYTES = 8

    /** Біт `/proc/<pid>/pagemap`: сторінка зараз у підкачці. */
    private const val SWAPPED = 1L shl 62

    /** Звідки `app_process` візьме цей клас; задає застосунок під час запуску. */
    @Volatile
    var apk: String? = null

    /** Від 5.1 swapoff і сам проходить пам'ять процесів лише раз, тож помічник тільки забирав би час. */
    fun isWorthIt(release: String?): Boolean = NodeValues.kernelBefore(release, 5, 1) == true

    /** На час читання зменшуємо схильність до витіснення. Без збереженого значення нічого не змінюємо. */
    fun command(apk: String, pageSize: Long, timeoutSec: Long, swappiness: String = "/proc/sys/vm/swappiness"): String =
        "old=\$(cat $swappiness) || exit 1; case \"\$old\" in ''|*[!0-9]*) exit 1;; esac; " +
            "trap 'echo \"\$old\" > $swappiness' EXIT && trap 'exit 1' HUP INT TERM PIPE || exit 1; " +
            "echo 0 > $swappiness || exit 1; " +
            "CLASSPATH=${RootManager.shellQuote(apk)} timeout $timeoutSec app_process /system/bin ${SwapReader::class.java.name} $pageSize"

    /** @param args розмір сторінки пам'яті. */
    @JvmStatic
    fun main(args: Array<String>) {
        val pageSize = args.singleOrNull()?.toIntOrNull() ?: return
        if (pageSize in listOf(4096, 16384, 65536)) readAll(File("/proc"), pageSize)
    }

    fun readAll(proc: File, pageSize: Int, threads: Int = Runtime.getRuntime().availableProcessors()) {
        // Найбільші першими, щоб під кінець потоки не чекали на один довгий процес.
        val processes = proc.listFiles { file -> file.name.all(Char::isDigit) }.orEmpty()
            .map { it to swappedKb(it) }.filter { it.second > 0 }.sortedByDescending { it.second }
        val next = AtomicInteger()
        List(threads.coerceIn(1, 8)) {
            thread {
                val worker = Worker(pageSize)
                while (true) {
                    val (process) = processes.getOrNull(next.getAndIncrement()) ?: break
                    // Процес міг завершитися будь-якої миті.
                    try { worker.read(process) } catch (_: IOException) { }
                }
            }
        }.forEach(Thread::join)
    }

    private fun swappedKb(process: File): Long = try {
        File(process, "status").useLines { lines -> lines.firstOrNull { it.startsWith("VmSwap:") }?.let(::kilobytes) } ?: 0L
    } catch (_: IOException) { 0L }

    private fun kilobytes(line: String): Long = line.filter(Char::isDigit).toLongOrNull() ?: 0L

    /** Ділянки, де є витіснене: `початок..кінець` у байтах. */
    internal fun swappedRegions(smaps: Sequence<String>): List<LongRange> {
        val regions = mutableListOf<LongRange>()
        var region: LongRange? = null
        for (line in smaps) {
            if (line.startsWith("Swap:")) {
                region?.takeIf { kilobytes(line) > 0 }?.let(regions::add)
                region = null
            } else if (line.firstOrNull()?.digitToIntOrNull(16) != null) {
                // Виробники додають поля з малих літер. Лише діапазон адрес починає нову ділянку.
                val dash = line.indexOf('-')
                if (dash < 1) continue
                region = null
                val space = line.indexOfAny(charArrayOf(' ', '\t'), dash + 1)
                if (space <= dash + 1) continue
                var mode = space
                while (mode < line.length && line[mode].isWhitespace()) mode++
                if (line.getOrNull(mode) != 'r') continue
                val start = line.substring(0, dash).toLongOrNull(16) ?: continue
                val end = line.substring(dash + 1, space).toLongOrNull(16) ?: continue
                if (start < end) region = start until end
            }
        }
        return regions
    }

    private class Worker(private val pageSize: Int) {
        private val entries = ByteBuffer.allocateDirect(4096 * ENTRY_BYTES).order(ByteOrder.nativeOrder())
        private val data = ByteBuffer.allocateDirect(CHUNK_PAGES * pageSize)

        fun read(process: File) {
            val regions = File(process, "smaps").useLines(block = ::swappedRegions)
            if (regions.isEmpty()) return
            FileInputStream(File(process, "pagemap")).channel.use { map ->
                FileInputStream(File(process, "mem")).channel.use { memory -> regions.forEach { read(it, map, memory) } }
            }
        }

        /** Читаємо лише витіснене: дотик до незайнятих сторінок виділив би під них пам'ять, а до пристроїв — був би небезпечним. */
        private fun read(region: LongRange, map: FileChannel, memory: FileChannel) {
            var page = region.first / pageSize
            val end = (region.last + 1) / pageSize
            while (page < end) {
                entries.clear().limit(minOf(entries.capacity().toLong(), (end - page) * ENTRY_BYTES).toInt())
                val count = map.read(entries, page * ENTRY_BYTES) / ENTRY_BYTES
                if (count <= 0) return
                var from = 0
                while (from < count) {
                    var to = from
                    while (to < count && to - from < CHUNK_PAGES && entries.getLong(to * ENTRY_BYTES) and SWAPPED != 0L) to++
                    if (to > from) touch(memory, (page + from) * pageSize, (to - from) * pageSize)
                    from = maxOf(to, from + 1)
                }
                page += count
            }
        }

        private fun touch(memory: FileChannel, address: Long, bytes: Int) {
            data.clear().limit(bytes)
            // Ділянку могли щойно звільнити: решті це не заважає.
            try { memory.read(data, address) } catch (_: IOException) { }
        }
    }
}
