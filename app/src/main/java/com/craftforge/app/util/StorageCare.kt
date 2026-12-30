package com.craftforge.app.util

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/**
 * Стан файлової системи /data. Поля, яких ядро не показує, дорівнюють null.
 *
 * @param freeBytes цілком вільні сегменти F2FS: нові дані лягають у них без прибирання.
 * @param dirtyBytes сегменти F2FS, заповнені лише частково.
 * @param writtenKb записано від створення файлової системи.
 * @param maintainedMs коли систему востаннє обслуговував сам Android.
 */
data class StorageState(
    val fileSystem: String,
    val freeBytes: Long?,
    val dirtyBytes: Long?,
    val writtenKb: Long?,
    val maintainedMs: Long?
)

/** Чим закінчилося очищення вільних блоків. */
sealed interface TrimResult {
    data class Done(val bytes: Long) : TrimResult

    /** Обслуговування пройшло, але про /data система нічого не повідомила. */
    data object Unknown : TrimResult

    /** Час вийшов. Саме очищення виконує система, тож воно може ще тривати. */
    data object Slow : TrimResult
    data object Failed : TrimResult
}

/**
 * Обслуговування сховища. Окремої команди `fstrim` в Android немає: `sm fstrim` просить про це vold,
 * який обходить усі розділи так само, як під час нічного обслуговування.
 */
class StorageCare internal constructor(
    private val root: String,
    private val exec: (command: String, timeoutSec: Long) -> RootManager.CmdResult = RootManager::execRootIsolated
) {
    private val running = MutableStateFlow(false)

    /** Живе довше за екран: повторно відкритий екран має бачити, що очищення ще триває. */
    val isTrimming: StateFlow<Boolean> = running

    fun read(): StorageState? {
        val mounts = RootManager.readNode("$root/proc/mounts", forceRefresh = true) ?: return null
        // Останній рядок: пізніше змонтоване перекриває попереднє.
        val (device, type) = mounts.lineSequence().map(NodeValues::options).filter { it.size >= 3 && it[1] == "/data" }
            .lastOrNull()?.let { it[0] to it[2] } ?: return null
        val folder = "$root/sys/fs/f2fs/${device.substringAfterLast('/')}"
        val names = listOf("free_segments", "dirty_segments", "lifetime_write_kbytes")
        val nodes = if (type == "f2fs") RootManager.readNodes(names.map { "$folder/$it" }) else emptyMap()
        fun number(name: String) = nodes["$folder/$name"]?.trim()?.toLongOrNull()?.takeIf { it >= 0 }
        val maintained = RootManager.execRoot("stat -c %Y ${RootManager.shellQuote("$root/data/system/last-fstrim")}")
        return StorageState(
            fileSystem = type,
            freeBytes = number(names[0])?.times(SEGMENT_BYTES),
            dirtyBytes = number(names[1])?.times(SEGMENT_BYTES),
            writtenKb = number(names[2]),
            maintainedMs = maintained.out.trim().toLongOrNull()?.takeIf { maintained.ok && it > 0 }?.times(1000)
        )
    }

    /** @return null, якщо очищення вже триває. */
    fun trim(): TrimResult? {
        if (!running.compareAndSet(expect = false, update = true)) return null
        try {
            val before = lastReport()
            // Без цієї межі `sm` чекав би вічно, якщо система відклала обслуговування: наприклад, одразу після оновлення.
            val result = exec("timeout $LIMIT_SEC sm fstrim", LIMIT_SEC + 10)
            return when {
                result.code == TIMEOUT_CODE || result.err == RootManager.ERR_TIMEOUT -> TrimResult.Slow
                !result.ok -> TrimResult.Failed
                else -> lastReport()?.takeIf { it != before }?.let { TrimResult.Done(it.first) } ?: TrimResult.Unknown
            }
        } finally {
            running.value = false
        }
    }

    /** Сам `sm` результату не показує, але система записує його до журналу: `internal <байти> <наносекунди>`. */
    private fun lastReport(): Pair<Long, Long>? =
        exec("dumpsys dropbox --print storage_trim", 20).takeIf { it.ok }?.out
            ?.let { REPORT.findAll(it).lastOrNull()?.destructured }
            ?.let { (bytes, time) -> (bytes.toLongOrNull() ?: return null) to (time.toLongOrNull() ?: return null) }

    companion object {
        /** Розмір сегмента F2FS сталий. */
        private const val SEGMENT_BYTES = 2L shl 20
        private const val LIMIT_SEC = 540L
        private const val TIMEOUT_CODE = 124
        private val REPORT = Regex("^internal (\\d+) (\\d+)\\s*$", RegexOption.MULTILINE)

        val default = StorageCare(root = "")
    }
}
