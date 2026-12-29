package com.craftforge.app.util

import android.app.usage.NetworkStats
import android.app.usage.NetworkStatsManager
import android.app.usage.StorageStatsManager
import android.app.usage.UsageEvents
import android.app.usage.UsageStatsManager
import android.content.Context
import android.os.Process
import android.os.storage.StorageManager
import java.time.Instant

internal data class UseEvent(val timeMs: Long, val type: Int, val packageName: String = "", val className: String? = null)

/** Безперервний час, коли застосунок був на екрані. */
internal data class Session(val packageName: String, val from: Long, val to: Long)

data class Traffic(val totalBytes: Long, val backgroundBytes: Long)

data class AppSize(val appBytes: Long, val dataBytes: Long, val cacheBytes: Long)

/**
 * @param name null — сама система.
 * @param packages застосунки зі спільним номером: трафік система рахує для них разом.
 * @param drainPerHour на скільки відсотків за годину розряджався весь телефон, поки застосунок був на екрані; null — даних замало.
 */
data class AppUse(
    val name: String?, val packages: List<String>, val screenMs: Long, val opens: Int, val lastUsedMs: Long?, val drainPerHour: Double?, val traffic: Traffic
) {
    val key: String get() = packages.firstOrNull().orEmpty()
}

/**
 * @param since звідки система має події, якщо їх вистачає не на весь проміжок: старі вона видаляє сама.
 * @param hasTraffic false, якщо система не віддала даних про трафік.
 */
data class UsageReport(val since: Long?, val apps: List<AppUse>, val hasTraffic: Boolean)

/** @param since те саме, що й у [UsageReport]. */
data class ScreenUse(val since: Long?, val screenMs: Long, val unlocks: Int)

/**
 * Що відомо про застосунки без root, лише з доступом до статистики використання: час на екрані, трафік і розмір. Нічого не
 * зберігає: дані читаємо із системи, коли відкрито екран. Викликати поза головним потоком.
 */
class AppUsageStats internal constructor(
    private val app: Context,
    private val events: (Long, Long) -> List<UseEvent>?,
    private val traffic: (Long, Long) -> Map<Int, Traffic>?,
    private val samples: (Long) -> List<BatterySample>,
    private val clock: () -> Long = System::currentTimeMillis
) {
    private val packages = app.packageManager
    private val user = Process.myUid() / SystemApps.USER_RANGE

    /** @return null, якщо система не віддала даних. */
    fun report(periodMs: Long): UsageReport? {
        val now = clock()
        val from = now - periodMs
        // Застосунок могли відкрити ще до початку проміжку.
        val seen = events(from - LOOK_BACK_MS, now)?.sortedBy { it.timeMs } ?: return null
        val sessions = sessions(seen, from, now)
        val used = sessions.groupBy { it.packageName }
        val drain = drainByApp(runCatching { samples(from) }.getOrDefault(emptyList()), sessions)
        val bytes = traffic(from, now)

        val uids = used.keys.associateWith { name -> runCatching { packages.getPackageUid(name, 0) }.getOrNull() }
        // Видалений застосунок номера вже не має, тож лишається під своєю назвою пакета.
        val groups = used.keys.groupBy { name -> uids[name]?.let(::groupOf) ?: name }.toMutableMap()
        val byGroup = mutableMapOf<Any, Traffic>()
        bytes?.forEach { (uid, amount) ->
            if (uid < 0 || uid / SystemApps.USER_RANGE != user) return@forEach
            val names = if (uid < Process.FIRST_APPLICATION_UID) emptyList() else packages.getPackagesForUid(uid)?.toList()?.ifEmpty { null } ?: return@forEach
            val group = groupOf(uid)
            groups[group] = (groups[group].orEmpty() + names).distinct()
            val known = byGroup[group] ?: NO_TRAFFIC
            byGroup[group] = Traffic(known.totalBytes + amount.totalBytes, known.backgroundBytes + amount.backgroundBytes)
        }
        val apps = groups.map { (id, names) ->
            val own = names.mapNotNull { used[it] }.flatten()
            val spent = names.mapNotNull { drain[it] }
            val spentMs = spent.sumOf { it.timeMs }
            val isSystem = id == SYSTEM
            val sorted = names.sortedWith(compareBy({ packages.getLaunchIntentForPackage(it) == null }, { it }))
            AppUse(
                name = if (isSystem) null else label(sorted.first()) ?: sorted.first(),
                packages = if (isSystem) emptyList() else sorted,
                screenMs = own.sumOf { it.to - it.from }, opens = own.size, lastUsedMs = own.maxOfOrNull { it.to },
                drainPerHour = if (spentMs >= MIN_DRAIN_MS) spent.sumOf { it.percent } * HOUR_MS / spentMs else null,
                traffic = byGroup[id] ?: NO_TRAFFIC
            )
        }
        return UsageReport(since(seen, from), apps, hasTraffic = bytes != null)
    }

    /** Скільки телефоном користувалися загалом. @return null, якщо система не віддала даних. */
    fun screen(periodMs: Long): ScreenUse? {
        val now = clock()
        val from = now - periodMs
        val seen = events(from - LOOK_BACK_MS, now)?.sortedBy { it.timeMs } ?: return null
        return ScreenUse(since(seen, from), screenMs(seen, from, now), seen.count { it.type == UsageEvents.Event.KEYGUARD_HIDDEN && it.timeMs >= from })
    }

    private fun since(seen: List<UseEvent>, from: Long): Long? = seen.firstOrNull()?.timeMs?.takeIf { it - from > HOUR_MS }

    /** Лише кількість: назв застосунків у звіті діагностики бути не повинно. */
    fun describe(): String {
        val now = clock()
        val seen = events(now - BatteryHistory.KEEP_MS, now) ?: return "no data"
        val since = seen.minOfOrNull { it.timeMs }?.let { Instant.ofEpochMilli(it).toString() } ?: "-"
        return "${seen.size} events since $since, apps with traffic ${traffic(now - BatteryHistory.DAY_MS, now)?.size ?: "no data"}"
    }

    private fun groupOf(uid: Int): Any = if (uid % SystemApps.USER_RANGE < Process.FIRST_APPLICATION_UID) SYSTEM else uid

    private fun label(name: String): String? = runCatching { packages.getApplicationInfo(name, 0).loadLabel(packages).toString() }.getOrNull()

    internal data class Spent(val timeMs: Long, val percent: Double)

    companion object {
        private const val SYSTEM = "system"
        private val NO_TRAFFIC = Traffic(0, 0)
        private const val HOUR_MS = 3_600_000L
        private const val LOOK_BACK_MS = 3 * HOUR_MS
        private const val MIN_DRAIN_MS = HOUR_MS / 2

        /** Перехід між екранами того самого застосунку новим відкриттям не є. */
        private const val SAME_SESSION_MS = 3_000L

        private val USED_TYPES = setOf(
            UsageEvents.Event.ACTIVITY_RESUMED, UsageEvents.Event.ACTIVITY_PAUSED, UsageEvents.Event.SCREEN_INTERACTIVE,
            UsageEvents.Event.SCREEN_NON_INTERACTIVE, UsageEvents.Event.KEYGUARD_HIDDEN, UsageEvents.Event.DEVICE_SHUTDOWN, UsageEvents.Event.DEVICE_STARTUP
        )

        // Самі константи застаріли, але інших для цього запиту немає.
        @Suppress("DEPRECATION")
        private val NETWORKS = listOf(android.net.ConnectivityManager.TYPE_WIFI, android.net.ConnectivityManager.TYPE_MOBILE)

        fun open(context: Context): AppUsageStats {
            val app = context.applicationContext
            return AppUsageStats(app, { from, to -> readEvents(app, from, to) }, { from, to -> readTraffic(app, from, to) }, { BatteryHistory.get(app).list(it) })
        }

        /** Розмір рахуємо лише для відкритого застосунку: для всіх одразу це десятки запитів. Викликати поза головним потоком. */
        fun size(context: Context, packages: List<String>): AppSize? = runCatching {
            val stats = context.getSystemService(StorageStatsManager::class.java)
            packages.map { stats.queryStatsForPackage(StorageManager.UUID_DEFAULT, it, Process.myUserHandle()) }
                // Кеш система вже зараховує до даних.
                .fold(AppSize(0, 0, 0)) { sum, it -> AppSize(sum.appBytes + it.appBytes, sum.dataBytes + it.dataBytes - it.cacheBytes, sum.cacheBytes + it.cacheBytes) }
        }.getOrNull()

        private fun readEvents(app: Context, from: Long, to: Long): List<UseEvent>? = runCatching {
            if (!ForegroundApp.hasAccess(app)) return null
            val events = app.getSystemService(UsageStatsManager::class.java).queryEvents(from, to) ?: return null
            val event = UsageEvents.Event()
            buildList {
                while (events.getNextEvent(event)) {
                    if (event.eventType in USED_TYPES) add(UseEvent(event.timeStamp, event.eventType, event.packageName.orEmpty(), event.className))
                }
            }
        }.getOrNull()

        private fun readTraffic(app: Context, from: Long, to: Long): Map<Int, Traffic>? {
            val manager = app.getSystemService(NetworkStatsManager::class.java) ?: return null
            val byUid = mutableMapOf<Int, Traffic>()
            val answers = NETWORKS.count { type ->
                runCatching {
                    manager.querySummary(type, null, from, to).use { stats ->
                        val bucket = NetworkStats.Bucket()
                        while (stats.hasNextBucket()) {
                            stats.getNextBucket(bucket)
                            val bytes = bucket.rxBytes + bucket.txBytes
                            val known = byUid[bucket.uid] ?: NO_TRAFFIC
                            val background = if (bucket.state == NetworkStats.Bucket.STATE_FOREGROUND) 0 else bytes
                            byUid[bucket.uid] = Traffic(known.totalBytes + bytes, known.backgroundBytes + background)
                        }
                    }
                }.isSuccess
            }
            return byUid.takeIf { answers > 0 }
        }

        /** Події мають бути впорядковані за часом. На розділеному екрані відкрито кілька застосунків одразу. */
        internal fun sessions(events: List<UseEvent>, from: Long, now: Long): List<Session> {
            class Open(val since: Long, val screens: MutableSet<String?> = mutableSetOf())
            val open = linkedMapOf<String, Open>()
            val done = mutableListOf<Session>()
            fun close(name: String, at: Long) = open.remove(name)?.let { done += Session(name, it.since, at) }
            fun closeAll(at: Long) = open.keys.toList().forEach { close(it, at) }
            var last = from
            for (event in events) {
                when (event.type) {
                    UsageEvents.Event.ACTIVITY_RESUMED -> open.getOrPut(event.packageName) { Open(event.timeMs) }.screens += event.className
                    UsageEvents.Event.ACTIVITY_PAUSED -> open[event.packageName]?.let {
                        it.screens -= event.className
                        if (it.screens.isEmpty()) close(event.packageName, event.timeMs)
                    }
                    UsageEvents.Event.SCREEN_NON_INTERACTIVE, UsageEvents.Event.DEVICE_SHUTDOWN -> closeAll(event.timeMs)
                    // Телефон міг вимкнутися без попередження, і час, поки він не працював, не рахуємо.
                    UsageEvents.Event.DEVICE_STARTUP -> closeAll(last)
                }
                last = event.timeMs
            }
            closeAll(now)
            val merged = mutableListOf<Session>()
            val latest = mutableMapOf<String, Int>()
            for (next in done.sortedBy { it.from }) {
                val index = latest[next.packageName]
                if (index != null && next.from - merged[index].to <= SAME_SESSION_MS) merged[index] = merged[index].copy(to = maxOf(merged[index].to, next.to))
                else {
                    latest[next.packageName] = merged.size
                    merged += next
                }
            }
            return merged.filter { it.to > from && it.to > it.from }.map { it.copy(from = maxOf(it.from, from)) }
        }

        internal fun screenMs(events: List<UseEvent>, from: Long, now: Long): Long {
            var total = 0L
            var since: Long? = null
            var last = from
            fun close(at: Long) {
                since?.let { total += (at - maxOf(it, from)).coerceAtLeast(0) }
                since = null
            }
            for (event in events) {
                when (event.type) {
                    UsageEvents.Event.SCREEN_INTERACTIVE -> if (since == null) since = event.timeMs
                    UsageEvents.Event.SCREEN_NON_INTERACTIVE, UsageEvents.Event.DEVICE_SHUTDOWN -> close(event.timeMs)
                    UsageEvents.Event.DEVICE_STARTUP -> close(last)
                }
                last = event.timeMs
            }
            close(now)
            return total
        }

        /**
         * Розряд усього телефона, поділений за часом між застосунками на екрані. Скільки з нього припадає саме на застосунок,
         * без root невідомо, але важкі застосунки так видно.
         */
        internal fun drainByApp(samples: List<BatterySample>, sessions: List<Session>): Map<String, Spent> {
            val fullMah = BatteryHistory.fullMah(samples)
            val result = mutableMapOf<String, Spent>()
            var first = 0
            samples.zipWithNext { start, end ->
                val timeMs = end.timeMs - start.timeMs
                if (end.isStart || start.isCharging || !start.isScreenOn || timeMs <= 0) return@zipWithNext
                val rate = BatteryHistory.spent(start, end, fullMah).first.coerceAtLeast(0.0) / timeMs
                while (first < sessions.size && sessions[first].to <= start.timeMs) first++
                for (index in first until sessions.size) {
                    val session = sessions[index]
                    if (session.from >= end.timeMs) break
                    val shared = minOf(session.to, end.timeMs) - maxOf(session.from, start.timeMs)
                    if (shared <= 0) continue
                    val known = result[session.packageName] ?: Spent(0, 0.0)
                    result[session.packageName] = Spent(known.timeMs + shared, known.percent + shared * rate)
                }
            }
            return result
        }
    }
}
