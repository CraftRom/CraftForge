package com.craftforge.app.ui

import android.content.Context
import android.util.Log
import com.craftforge.app.data.HiddenSettingsResolver
import com.craftforge.app.data.ResolvedHiddenSetting
import com.craftforge.app.ui.screens.Improvements
import com.craftforge.app.ui.screens.loadControls
import com.craftforge.app.util.AutoProfiles
import com.craftforge.app.util.CpuTopology
import com.craftforge.app.util.CpuTweak
import com.craftforge.app.util.DataDisk
import com.craftforge.app.util.GpuController
import com.craftforge.app.util.KernelControlEngine
import com.craftforge.app.util.NodeLoads
import com.craftforge.app.util.QuestionMemory
import com.craftforge.app.util.RootManager
import com.craftforge.app.util.SavedNodeTweaks
import com.craftforge.app.util.SystemApp
import com.craftforge.app.util.SystemApps
import com.craftforge.app.util.TweakPrefs
import com.craftforge.app.util.ZramManager
import com.craftforge.app.util.kernelOptions
import java.io.File
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Читає все потрібне сторінкам, поки грає заставка, щоб жодна з них не показувала завантаження. */
internal object Preloader {

    /** Останній відомий перелік: сторінка показує його одразу, а потім звіряє. */
    @Volatile
    var apps: List<SystemApp>? = null

    @Volatile
    var hidden: List<ResolvedHiddenSetting>? = null

    /** @param withRoot без нього не чіпаємо su: вікно root-менеджера могло б накрити запит дозволу. */
    suspend fun run(context: Context, withRoot: Boolean) = withContext(Dispatchers.IO) {
        val app = context.applicationContext
        coroutineScope {
            launch { step("apps") { apps = SystemApps(app).list() } }
            launch { step("hidden") { hidden = HiddenSettingsResolver(app).resolve() } }
            if (withRoot) launch { kernel(app) }
        }
    }

    suspend fun kernel(app: Context) = withContext(Dispatchers.IO) {
        if (!RootManager.hasRoot()) return@withContext
        val memory = QuestionMemory(File(app.noBackupFilesDir, "node-questions"))
        val asked = NodeLoads.preload((memory.load().orEmpty() + commands()).distinct()) {
            step("cpu") {
                KernelControlEngine.warmUpBackgroundScan()
                val clusters = CpuTopology.detectCpuClusters()
                clusters.forEach { KernelControlEngine.readClusterRuntimeSnapshot(it) }
                CpuTopology.clusterSpeeds(clusters)
                KernelControlEngine.supportedTweaks().forEach { KernelControlEngine.readTweak(it) }
            }
            step("storage", ::storage)
            for (group in kernelOptions.map { it.group }.distinct()) step(group) { loadControls(group, isPreload = true) }
            step("gpu") { GpuController.default.read() }
            step("improvements") { Improvements.refresh(TweakPrefs.open(app), AutoProfiles.get(app)) }
        }
        memory.save(asked)
    }

    /** Те, про що сторінки точно запитають. Решту шляхів видно лише на самому телефоні, і їх знає [QuestionMemory]. */
    internal fun commands(): List<String> {
        // Порогів міграції наперед не читаємо: на Snapdragon 8 Elite Gen 5 саме читання закриває сусідні.
        val scheduler = CpuTweak.entries.filterNot { it.isThreshold || it == CpuTweak.THERMAL }.flatMap { it.nodes }
        val options = kernelOptions.flatMap { it.allPaths }.filter { it.startsWith("/") && '*' !in it }
        val saved = SavedNodeTweaks.nodeKeys.flatMap(SavedNodeTweaks::nodesOf)
        return (saved + options + scheduler + TCP_LIST).distinct().flatMap(RootManager::nodeCommands)
    }

    private fun storage() {
        fun read(path: String) {
            RootManager.nodeWritable(path)
            RootManager.readNode(path, forceRefresh = true)
        }
        DataDisk.detect()?.let { disk ->
            for (leaf in listOf("scheduler", DataDisk.READ_AHEAD, "iostats", "add_random", "nr_requests")) {
                disk.devicesFor(leaf).forEach { read("/sys/block/$it/queue/$leaf") }
            }
        }
        val zram = ZramManager.sysPath() ?: return
        ZramManager.canRebuild(zram)
        ZramManager.readSecondary(zram)
        for (leaf in listOf("comp_algorithm", "disksize", "use_dedup", "algorithm_params")) if (RootManager.nodeExists("$zram/$leaf")) read("$zram/$leaf")
    }

    /** Невдача одного кроку лише означає, що його сторінка завантажиться сама. */
    private suspend fun step(name: String, action: suspend () -> Unit) {
        val started = System.nanoTime()
        try {
            action()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w(TAG, "$name: ${e.javaClass.simpleName}")
        }
        Log.d(TAG, "$name: ${(System.nanoTime() - started) / 1_000_000} ms")
    }

    private const val TAG = "Preloader"
    private const val TCP_LIST = "/proc/sys/net/ipv4/tcp_available_congestion_control"
}
