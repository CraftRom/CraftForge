package com.craftforge.app.util

import android.content.Context
import android.content.SharedPreferences
import android.os.SystemClock
import android.provider.Settings
import android.util.Log
import android.view.accessibility.AccessibilityManager
import androidx.core.content.edit
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import org.json.JSONObject
import java.io.File

/**
 * Випробування ризикованих змін: якщо їх не підтвердити вчасно, вони скасовуються, як після зміни
 * роздільності монітора. Кілька змін поспіль випробовуються разом, відлік щоразу починається знову.
 *
 * Журнал лягає на диск ще до запису в ядро. Тому збережений вибір скасується й тоді, коли телефон завис
 * і перезавантажився. А коли зникає чи засинає лише застосунок, вузли поверне окремий процес root.
 */
class TweakTrial internal constructor(
    private val tweaks: SharedPreferences,
    private val store: SharedPreferences,
    private val token: File,
    private val bootCount: () -> Int,
    private val savedLimits: suspend () -> Map<String, String>,
    private val durationMs: () -> Long = { DURATION_MS },
    private val scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.IO + CrashLog.handler("TweakTrial")),
    private val root: String = ""
) {
    /** @param deadline за [SystemClock.elapsedRealtime]. */
    data class Pending(val id: String, val deadline: Long, val durationMs: Long)

    private class Session(val before: Map<String, String>, val limits: Map<String, String>) {
        var touched = false
    }

    /**
     * @param nodes значення до змін, у порядку запису.
     * @param choices збережений вибір до змін; null — його не було.
     * @param snapshot увесь вибір до дії, яка ще триває.
     */
    private class Journal(
        val boot: Int,
        var id: String = "",
        val nodes: LinkedHashMap<String, String> = LinkedHashMap(),
        val choices: MutableMap<String, String?> = mutableMapOf(),
        var snapshot: Map<String, String>? = null
    )

    private val _pending = MutableStateFlow<Pending?>(null)
    val pending: StateFlow<Pending?> = _pending.asStateFlow()

    /** Скільки разів зміни скасовано: екрани за ним перечитують значення. */
    private val _reverts = MutableStateFlow(0)
    val reverts: StateFlow<Int> = _reverts.asStateFlow()

    /** Скільки вузлів повернути не вдалося. Викликається у фоновому потоці. */
    @Volatile
    var onReverted: (failed: Int) -> Unit = {}

    @Volatile
    private var session: Session? = null
    private var journal: Journal? = null
    private var timer: Job? = null

    var isEnabled: Boolean
        get() = tweaks.getBoolean(KEY_ENABLED, true)
        set(value) {
            tweaks.edit { putBoolean(KEY_ENABLED, value) }
            if (!value) keep()
        }

    /** Викликати всередині [TweakQueue]: одночасно випробовується лише одна дія. */
    suspend fun <T> guard(action: suspend () -> T): T {
        if (!isEnabled) return action()
        val before = TweakPrefs.saved(tweaks)
        val limits = try {
            if (before.keys.any { "min" in it || "max" in it }) savedLimits() else emptyMap()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w(TAG, "Unable to read saved limits", e)
            emptyMap()
        }
        val current = Session(before, limits)
        session = current
        try {
            return action()
        } finally {
            session = null
            if (current.touched) finish(current)
        }
    }

    /**
     * @param edge край таблиці частот. Прочитану межу міг тимчасово знизити нагрів, тож повертати її не
     * можна: беремо збережений вибір, якщо він діяв, інакше край.
     */
    @Synchronized
    fun record(path: String, current: String, edge: String?) {
        val active = session ?: return
        if (RISKY.none { path.startsWith(root + it) }) return
        val log = journal ?: Journal(bootCount()).also { journal = it }
        val isKnown = path in log.nodes
        if (isKnown && active.touched) return
        if (!isKnown) {
            val value = NodeValues.selected(current)
            log.nodes[path] = if (edge == null) value else active.limits[path]?.takeIf { value != edge } ?: edge
        }
        if (!active.touched) log.snapshot = active.before
        active.touched = true
        save(log)
    }

    @Synchronized
    private fun finish(done: Session) {
        val log = journal ?: return
        val now = TweakPrefs.saved(tweaks)
        (done.before.keys + now.keys).filter { done.before[it] != now[it] }.forEach { key ->
            if (key !in log.choices) log.choices[key] = done.before[key]
        }
        log.snapshot = null
        val actual = RootManager.readNodes(log.nodes.keys.toList())
        if (log.choices.isEmpty() && log.nodes.all { (path, value) -> NodeValues.matches(value, actual[path]) }) return clear()

        val duration = durationMs()
        log.id = System.nanoTime().toString()
        save(log)
        startWatchdog(log, duration + WATCHDOG_DELAY_MS)
        val next = Pending(log.id, SystemClock.elapsedRealtime() + duration, duration)
        _pending.value = next
        timer?.cancel()
        timer = scope.launch {
            delay(duration)
            revertNow(next.id)
        }
    }

    /** Користувач залишає зміни. */
    fun keep() {
        val current = _pending.value ?: return
        // Час минув, поки застосунок спав: значення вже міг повернути окремий процес.
        if (SystemClock.elapsedRealtime() >= current.deadline) return revert()
        val id = current.id
        // Відповідь має пережити й застосунок: черга до журналу може бути довгою.
        store.edit(commit = true) { putString(KEY_KEPT, id) }
        timer?.cancel()
        _pending.value = null
        token.delete()
        // Якщо в черзі ще одна зміна, у журналу буде новий номер і випробування триватиме.
        scope.launch { TweakQueue.run { if (journalId() == id) clear() } }
    }

    fun revert() {
        val id = _pending.value?.id ?: return
        timer?.cancel()
        _pending.value = null
        scope.launch { revertNow(id) }
    }

    /** Є зміни, на які користувач ще не відповів. Викликати всередині [TweakQueue]. */
    val isActive: Boolean @Synchronized get() = journal != null

    /**
     * Набір твіків замінюють цілком. Непідтверджений вибір усе ж скасовуємо: якщо процес зникне до заміни,
     * він лишився б збереженим уже без журналу. Викликати всередині [TweakQueue].
     */
    @Synchronized
    fun drop() {
        journal?.let(::undoChoices)
        clear()
    }

    private suspend fun revertNow(id: String) = TweakQueue.run { if (journalId() == id) undo() }

    @Synchronized
    private fun journalId() = journal?.id

    @Synchronized
    private fun undo() {
        val log = journal ?: return
        undoChoices(log)
        val failed = restoreNodes(log.nodes.toList().asReversed()).size
        RootManager.clearNodeCaches()
        KernelControlEngine.invalidateGovernorTunables()
        clear()
        _reverts.update { it + 1 }
        onReverted(failed)
    }

    private fun undoChoices(log: Journal) {
        val now = TweakPrefs.saved(tweaks)
        val old = log.snapshot?.let { before -> (before.keys + now.keys).associateWith { before[it] } }.orEmpty() + log.choices
        // commit: до наступного кроку вибір уже має бути на диску.
        tweaks.edit(commit = true) {
            old.forEach { (key, value) -> if (value == null) remove(key) else putString(key, value) }
        }
    }

    /**
     * Застосунок зник, не дочекавшись відповіді. Викликати до того, як хтось прочитає збережені твіки.
     *
     * @return true, якщо відтоді телефон перезавантажився; вузли тоді вже мають типові значення.
     */
    @Synchronized
    fun recover(): Boolean {
        val log = load() ?: return false
        journal = log
        undoChoices(log)
        if (log.boot != bootCount()) {
            clear()
            return true
        }
        scope.launch { TweakQueue.run { if (journalId() == log.id) undo() } }
        return false
    }

    @Synchronized
    private fun clear() {
        timer?.cancel()
        journal = null
        _pending.value = null
        token.delete()
        store.edit(commit = true) { clear() }
    }

    /**
     * Android заморожує згорнутий застосунок, а система може його й завершити. Цей процес виходить з його
     * групи, тож працює далі, і зупиняє його лише зниклий чи новий номер у [token].
     */
    private fun startWatchdog(log: Journal, delayMs: Long) {
        // Без файлу (диск заповнено) лишається відлік у самому застосунку.
        if (runCatching { token.writeText(log.id) }.isFailure) return
        val writes = orderedRestore(log.nodes.toList().asReversed()).joinToString("\n") { (path, value) ->
            val node = RootManager.shellQuote(path)
            "[ -e $node ] && { ${RootManager.writeCommand(path, value)}; }"
        }
        val script = """
            sleep ${(delayMs + 999) / 1000}
            [ "${'$'}(cat ${RootManager.shellQuote(token.path)})" = ${log.id} ] || exit 0
            for pass in 1 2; do
            """.trimIndent() + "\n$writes\ndone"
        val result = RootManager.execDetached(script, root = root)
        if (!result.ok) Log.w(TAG, "Trial watchdog unavailable: ${result.err.take(256)}")
    }

    private fun save(log: Journal) {
        val json = JSONObject()
            .put("boot", log.boot)
            .put("id", log.id)
            .put("nodes", JSONObject(log.nodes as Map<*, *>))
            .put("choices", JSONObject(log.choices.mapValues { it.value ?: JSONObject.NULL }))
        log.snapshot?.let { json.put("snapshot", JSONObject(it)) }
        store.edit(commit = true) { putString(KEY_JOURNAL, json.toString()) }
    }

    private fun load(): Journal? = runCatching {
        val json = JSONObject(store.getString(KEY_JOURNAL, null) ?: return null)
        fun map(name: String) = json.optJSONObject(name)?.let { node ->
            node.keys().asSequence().associateWith { key -> if (node.isNull(key)) null else node.getString(key) }
        }
        fun texts(name: String) = map(name)?.mapNotNull { (key, value) -> value?.let { key to it } }?.toMap()
        // Лишилося тільки прибрати журнал; якщо ж є snapshot, то вже тривала наступна зміна.
        if (!json.has("snapshot") && json.getString("id") == store.getString(KEY_KEPT, null)) {
            clear()
            return null
        }
        Journal(json.getInt("boot"), json.getString("id"), LinkedHashMap(texts("nodes").orEmpty()), map("choices").orEmpty().toMutableMap(), texts("snapshot"))
    }.getOrNull()

    companion object {
        private const val TAG = "TweakTrial"
        private const val KEY_ENABLED = "trial_enabled"
        private const val KEY_JOURNAL = "journal"
        private const val KEY_KEPT = "kept"
        private const val DURATION_MS = 15_000L

        /** Спершу має спрацювати сам застосунок: він поверне ще й збережений вибір. */
        private const val WATCHDOG_DELAY_MS = 3_000L

        /** Те, від чого телефон може зависнути. Пам'ять, черги диска й мережа такого не спричиняють. */
        private val RISKY = listOf(
            "/sys/devices/system/cpu/", "/proc/sys/kernel/", "/proc/sys/walt/", "/sys/kernel/debug/sched/", "/sys/module/",
            "/sys/class/kgsl/", "/sys/class/devfreq/", "/sys/class/misc/mali0/", "/sys/kernel/gpu/", "/sys/kernel/ged/", "/sys/kernel/ems/", "/proc/touch_boost/",
            "/dev/cpuset/", "/dev/cpuctl/", "/dev/stune/", "/proc/sys/vm/min_free_kbytes", "/proc/sys/vm/extra_free_kbytes",
            "/sys/kernel/mm/lru_gen/min_ttl_ms", "/sys/block/zram"
        )

        @Volatile
        var default: TweakTrial? = null

        suspend fun <T> guarded(action: suspend () -> T): T {
            val trial = default ?: return action()
            return trial.guard(action)
        }

        fun open(context: Context): TweakTrial {
            val app = context.applicationContext
            val tweaks = TweakPrefs.open(app)
            return TweakTrial(
                tweaks = tweaks,
                store = app.getSharedPreferences("TweakTrial", Context.MODE_PRIVATE),
                token = File(app.filesDir, "tweak-trial"),
                bootCount = { Settings.Global.getInt(app.contentResolver, Settings.Global.BOOT_COUNT, 0) },
                savedLimits = {
                    (KernelControlEngine.savedTargets(tweaks) + GpuController.default.savedTargets(tweaks)).associate { it.path to it.value }
                },
                // Кому потрібно більше часу на читання й дотик, той задає це в налаштуваннях доступності.
                durationMs = {
                    app.getSystemService(AccessibilityManager::class.java).getRecommendedTimeoutMillis(
                        DURATION_MS.toInt(),
                        AccessibilityManager.FLAG_CONTENT_TEXT or AccessibilityManager.FLAG_CONTENT_CONTROLS
                    ).toLong().coerceIn(DURATION_MS, 4 * DURATION_MS)
                }
            )
        }
    }
}
