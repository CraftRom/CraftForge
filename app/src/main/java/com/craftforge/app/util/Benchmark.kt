package com.craftforge.app.util

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withContext
import java.io.File
import java.io.RandomAccessFile
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.locks.LockSupport
import kotlin.concurrent.thread

enum class Metric(val higherIsBetter: Boolean = true) {
    CPU_SINGLE, CPU_ALL, MEMORY, STORAGE, WAKEUP(higherIsBetter = false)
}

/** @param spread відхилення повторів від середини, частка: 0,02 = ±2%. */
data class Reading(val value: Double, val spread: Double)

/**
 * Короткі навантаження, на які справді впливають твіки: частоти, планувальник, пам'ять і черга диска.
 * Числа придатні лише для порівняння на цьому самому телефоні, а не з іншими.
 */
class Benchmark(private val folder: File, private val stepMs: Long = 1_000L) {

    /** Порядок повторюється колами: якщо телефон нагрівається, це зачепить усі показники однаково. */
    suspend fun run(onProgress: (Float) -> Unit = {}): Map<Metric, Reading> = withContext(Dispatchers.IO) {
        val context = currentCoroutineContext()
        val isStopped = { !context.isActive }
        val results = Metric.entries.associateWith { mutableListOf<Double>() }
        // Перші проходи виконує ще не скомпільований код.
        cpu(1, stepMs / 2, isStopped)
        val total = ROUNDS * Metric.entries.size
        repeat(ROUNDS) { round ->
            Metric.entries.forEachIndexed { index, metric ->
                context.ensureActive()
                onProgress((round * Metric.entries.size + index).toFloat() / total)
                results.getValue(metric) += measure(metric, isStopped)
            }
        }
        context.ensureActive()
        results.mapValues { (_, values) -> summarize(values) }
    }

    private fun measure(metric: Metric, isStopped: () -> Boolean): Double = when (metric) {
        Metric.CPU_SINGLE -> cpu(1, stepMs, isStopped)
        Metric.CPU_ALL -> cpu(Runtime.getRuntime().availableProcessors(), stepMs, isStopped)
        Metric.MEMORY -> memory(isStopped)
        Metric.STORAGE -> storage(isStopped)
        Metric.WAKEUP -> wakeup(isStopped)
    }

    /** Мільйонів кроків за секунду на всіх потоках разом. */
    private fun cpu(threads: Int, durationMs: Long, isStopped: () -> Boolean): Double {
        val done = AtomicLong()
        val start = System.nanoTime()
        val deadline = start + durationMs * NANOS_IN_MS
        List(threads) { seed ->
            thread {
                var x = seed + 88_172_645_463_325_252L
                var y = 1.0
                var steps = 0L
                while (System.nanoTime() < deadline && !isStopped()) {
                    repeat(CHUNK) {
                        x = x xor (x shl 13)
                        x = x xor (x ushr 7)
                        x = x xor (x shl 17)
                        y = y * 0.999 + (x and 0xFF)
                    }
                    steps += CHUNK
                }
                sink = y + x
                done.addAndGet(steps)
            }
        }.forEach { it.join() }
        return done.get() * 1_000.0 / (System.nanoTime() - start)
    }

    /** Копіювання, ГБ за секунду. Масив більший за кеші процесора. */
    private fun memory(isStopped: () -> Boolean): Double {
        val from = LongArray(MEMORY_LONGS) { it.toLong() }
        val to = LongArray(MEMORY_LONGS)
        val start = System.nanoTime()
        var bytes = 0L
        while (System.nanoTime() - start < stepMs * NANOS_IN_MS && !isStopped()) {
            from.copyInto(to)
            bytes += MEMORY_LONGS * 8L
        }
        sink = to[MEMORY_LONGS / 2].toDouble()
        return bytes.toDouble() / (System.nanoTime() - start)
    }

    /** Записів по 4 КБ за секунду, кожен із яких дійшов до накопичувача. */
    private fun storage(isStopped: () -> Boolean): Double {
        val file = File(folder, "benchmark.tmp")
        val block = ByteArray(BLOCK) { it.toByte() }
        try {
            RandomAccessFile(file, "rw").use { out ->
                val start = System.nanoTime()
                var writes = 0
                while (System.nanoTime() - start < stepMs * NANOS_IN_MS && !isStopped()) {
                    out.seek(writes % FILE_BLOCKS * BLOCK.toLong())
                    out.write(block)
                    out.fd.sync()
                    writes++
                }
                return writes * 1e9 / (System.nanoTime() - start)
            }
        } finally {
            file.delete()
        }
    }

    /** На скільки мікросекунд потік прокидається пізніше, ніж просив: дев'ять пробуджень із десяти швидші. */
    private fun wakeup(isStopped: () -> Boolean): Double {
        val late = mutableListOf<Double>()
        val deadline = System.nanoTime() + stepMs * NANOS_IN_MS
        do {
            val asked = System.nanoTime() + SLEEP_NANOS
            LockSupport.parkNanos(SLEEP_NANOS)
            late += (System.nanoTime() - asked).coerceAtLeast(0L) / 1_000.0
        } while (System.nanoTime() < deadline && !isStopped())
        return late.sorted()[late.size * 9 / 10]
    }

    companion object {
        private const val ROUNDS = 3
        private const val CHUNK = 20_000
        private const val NANOS_IN_MS = 1_000_000L
        private const val SLEEP_NANOS = 2_000_000L
        private const val MEMORY_LONGS = 4 * 1024 * 1024
        private const val BLOCK = 4096
        private const val FILE_BLOCKS = 1024

        /** Інакше компілятор викинув би обчислення, результат яких нікому не потрібен. */
        @Volatile
        private var sink = 0.0

        internal fun summarize(values: List<Double>): Reading {
            val sorted = values.sorted()
            val middle = sorted[sorted.size / 2]
            return Reading(middle, if (middle > 0) (sorted.last() - sorted.first()) / middle / 2 else 0.0)
        }
    }
}
