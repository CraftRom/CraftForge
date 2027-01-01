package com.craftforge.app.util

import com.craftforge.app.shell.PrivilegeLevel
import com.craftforge.app.shell.Privileged
import java.time.LocalDateTime
import java.time.ZoneId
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
 * який обходить усі розділи так само, як під час нічного обслуговування. Для цього вистачає прав shell.
 */
class StorageCare internal constructor(
    private val root: String,
    private val level: () -> PrivilegeLevel = Privileged::level,
    private val exec: (command: String, timeoutSec: Long) -> RootManager.CmdResult = Privileged::execLong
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
        val isRooted = level() == PrivilegeLevel.ROOT
        val nodes = if (type == "f2fs" && isRooted) RootManager.readNodes(names.map { "$folder/$it" }) else emptyMap()
        fun number(name: String) = nodes["$folder/$name"]?.trim()?.toLongOrNull()?.takeIf { it >= 0 }
        return StorageState(
            fileSystem = type,
            freeBytes = number(names[0])?.times(SEGMENT_BYTES),
            dirtyBytes = number(names[1])?.times(SEGMENT_BYTES),
            writtenKb = number(names[2]),
            maintainedMs = if (isRooted) fileTime("$root/data/system/last-fstrim") else reportedTime()
        )
    }

    private fun fileTime(path: String): Long? = RootManager.execRoot("stat -c %Y ${RootManager.shellQuote(path)}")
        .let { result -> result.out.trim().toLongOrNull()?.takeIf { result.ok && it > 0 }?.times(1000) }

    /** Самого файлу shell не бачить, але час із нього показує служба сховища. */
    private fun reportedTime(): Long? = exec("dumpsys mount | grep 'Last maintenance'", 20).out.let(MAINTAINED::find)?.let { found ->
        runCatching { LocalDateTime.parse(found.groupValues[1].replace(' ', 'T')).atZone(ZoneId.systemDefault()).toInstant().toEpochMilli() }.getOrNull()
    }?.takeIf { it > 0 }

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

        /** Рядок дати за часом самого телефона. */
        private val MAINTAINED = Regex("Last maintenance: (\\d{4}-\\d{2}-\\d{2} \\d{2}:\\d{2}:\\d{2})")

        val default = StorageCare(root = "")
    }
}
