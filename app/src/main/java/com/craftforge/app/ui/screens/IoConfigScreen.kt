package com.craftforge.app.ui.screens

import android.content.Context
import android.text.format.Formatter
import android.widget.Toast
import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.core.content.edit
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.craftforge.app.R
import com.craftforge.app.service.LongTasks
import com.craftforge.app.ui.components.LoadingCards
import com.craftforge.app.ui.theme.AppIcons
import com.craftforge.app.ui.theme.SettingsBadgeRow
import com.craftforge.app.ui.theme.SettingsDivider
import com.craftforge.app.ui.theme.SettingsDropdownRow
import com.craftforge.app.ui.theme.SettingsNavigationRow
import com.craftforge.app.ui.theme.SettingsSwitchRow
import com.craftforge.app.ui.theme.StyledBlockCard
import com.craftforge.app.ui.theme.infoCardStyles
import com.craftforge.app.util.BootGuard
import com.craftforge.app.util.DataDisk
import com.craftforge.app.util.IO_SCHEDULER_KEYS
import com.craftforge.app.util.KernelOperationNotifier
import com.craftforge.app.util.KernelValidation
import com.craftforge.app.util.NodeLoads
import com.craftforge.app.util.NodeValues
import com.craftforge.app.util.RootManager
import com.craftforge.app.util.SavedNodeTweaks
import com.craftforge.app.util.TweakApplier
import com.craftforge.app.util.TweakPrefs
import com.craftforge.app.util.ZramApplyStage
import com.craftforge.app.util.StockValues
import com.craftforge.app.util.ZramChoice
import com.craftforge.app.util.ZramRecompression
import com.craftforge.app.util.ZramManager
import java.text.NumberFormat
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
fun IoConfigScreen(isRooted: Boolean, onNavigate: (TweaksRoute) -> Unit, onBack: () -> Unit) {
    val context = LocalContext.current
    val resources = LocalResources.current
    val prefs = TweakPrefs.open(context)
    val styles = infoCardStyles()
    val writer = rememberTweakWriter()
    val scrollState = rememberScrollState()

    val loadingText = stringResource(R.string.common_loading)
    val lockedText = stringResource(R.string.common_locked)
    val unknownText = stringResource(R.string.common_unknown)
    val virtualUnknownText = stringResource(R.string.common_virtual_unknown)

    val readAheadLevels = listOf(
        stringResource(R.string.io_readahead_128),
        stringResource(R.string.io_readahead_256),
        stringResource(R.string.io_readahead_512),
        stringResource(R.string.io_readahead_1024),
        stringResource(R.string.io_readahead_2048)
    )
    val nrRequestsLevels = listOf(
        stringResource(R.string.io_nr_requests_64),
        stringResource(R.string.io_nr_requests_128),
        stringResource(R.string.io_nr_requests_256),
        stringResource(R.string.io_nr_requests_512)
    )
    val swappinessLevels = listOf(
        stringResource(R.string.io_swappiness_0),
        stringResource(R.string.io_swappiness_30),
        stringResource(R.string.io_swappiness_60),
        stringResource(R.string.io_swappiness_100),
        stringResource(R.string.io_swappiness_150)
    )
    val pageClusterLevels = listOf(
        stringResource(R.string.io_page_cluster_0),
        stringResource(R.string.io_page_cluster_1),
        stringResource(R.string.io_page_cluster_2),
        stringResource(R.string.io_page_cluster_3)
    )
    val vfsLevels = listOf(
        stringResource(R.string.io_vfs_10),
        stringResource(R.string.io_vfs_50),
        stringResource(R.string.io_vfs_100),
        stringResource(R.string.io_vfs_150)
    )
    val watermarkLevels = listOf(
        stringResource(R.string.io_watermark_10),
        stringResource(R.string.io_watermark_50),
        stringResource(R.string.io_watermark_100),
        stringResource(R.string.io_watermark_200)
    )
    val dirtyRatioLevels = listOf(
        stringResource(R.string.io_dirty_ratio_5),
        stringResource(R.string.io_dirty_ratio_10),
        stringResource(R.string.io_dirty_ratio_20),
        stringResource(R.string.io_dirty_ratio_30)
    )
    val dirtyBgRatioLevels = listOf(
        stringResource(R.string.io_dirty_bg_ratio_2),
        stringResource(R.string.io_dirty_bg_ratio_5),
        stringResource(R.string.io_dirty_bg_ratio_10),
        stringResource(R.string.io_dirty_bg_ratio_15)
    )
    val dirtyTimes = listOf(
        DirtyTime("saved_dirty_expire", R.string.io_dirty_expire_title, R.string.io_dirty_expire_subtitle, listOf("1000", "3000", "6000")),
        DirtyTime("saved_dirty_writeback", R.string.io_dirty_writeback_title, R.string.io_dirty_writeback_subtitle, listOf("500", "1000", "3000"))
    )
    var currentDirtyTimes by remember { mutableStateOf<Map<String, String>>(emptyMap()) }

    var blockDevice by remember { mutableStateOf(virtualUnknownText) }
    var schedulerPaths by remember { mutableStateOf(emptyList<String>()) }
    var currentIo by remember { mutableStateOf(loadingText) }
    var schedulerChanges by remember { mutableIntStateOf(0) }
    var availableIos by remember { mutableStateOf(emptyList<String>()) }
    var currentReadAhead by remember { mutableStateOf(loadingText) }
    var readAheadPaths by remember { mutableStateOf(emptyList<String>()) }
    var ioStatsPaths by remember { mutableStateOf(emptyList<String>()) }
    var isIoStatsEnabled by remember { mutableStateOf(false) }
    var addRandomPaths by remember { mutableStateOf(emptyList<String>()) }
    var isAddRandomEnabled by remember { mutableStateOf(false) }
    var nrRequestsPaths by remember { mutableStateOf(emptyList<String>()) }
    var currentNrRequests by remember { mutableStateOf(loadingText) }

    var zramCompPath by remember { mutableStateOf<String?>(null) }
    var hasZramLevel by remember { mutableStateOf(false) }
    var currentZramComp by remember { mutableStateOf(loadingText) }
    var availableZramComps by remember { mutableStateOf(emptyList<String>()) }
    val zram by TweakApplier.zram.collectAsStateWithLifecycle()
    val scheduledZram by rememberFromPrefs(prefs) { TweakApplier.scheduledZram(prefs) }
    var currentZramSize by remember { mutableStateOf<Long?>(null) }
    var zramSizes by remember { mutableStateOf(emptyList<Long>()) }
    /** null — ядро не вміє стискати повторно, порожній — другого алгоритму не задано. */
    var currentSecondary by remember { mutableStateOf<String?>(null) }
    var currentDedup by remember { mutableStateOf<Boolean?>(null) }
    var askedDedup by rememberSaveable { mutableStateOf<Boolean?>(null) }
    val isRecompressing by TweakApplier.isRecompressing.collectAsStateWithLifecycle()
    var askedSecondary by rememberSaveable { mutableStateOf<String?>(null) }
    var askedAlgorithm by rememberSaveable { mutableStateOf<String?>(null) }
    var askedSize by rememberSaveable { mutableStateOf<Long?>(null) }

    var maxSwappiness by remember { mutableIntStateOf(200) }
    var swappinessPath by remember { mutableStateOf<String?>(null) }
    var swappinessPaths by remember { mutableStateOf(emptyList<String>()) }
    var currentSwappiness by remember { mutableStateOf(loadingText) }
    var pageClusterPath by remember { mutableStateOf<String?>(null) }
    var currentPageCluster by remember { mutableStateOf(loadingText) }
    var vfsPath by remember { mutableStateOf<String?>(null) }
    var currentVfs by remember { mutableStateOf(loadingText) }

    var mglruPath by remember { mutableStateOf<String?>(null) }
    var isMglruEnabled by remember { mutableStateOf(false) }
    var watermarkPath by remember { mutableStateOf<String?>(null) }
    var currentWatermark by remember { mutableStateOf(loadingText) }
    var dirtyRatioPath by remember { mutableStateOf<String?>(null) }
    var currentDirtyRatio by remember { mutableStateOf(loadingText) }
    var dirtyBgRatioPath by remember { mutableStateOf<String?>(null) }
    var currentDirtyBgRatio by remember { mutableStateOf(loadingText) }

    fun displayForRaw(raw: String?, options: List<String>): String {
        val clean = raw?.trim().orEmpty()
        if (clean.isBlank()) return unknownText
        return NodeValues.findOption(clean, options)
            ?: resources.getString(R.string.common_custom_format, clean)
    }

    fun zramStageText(stage: ZramApplyStage): String = when (stage) {
        ZramApplyStage.PREPARING -> resources.getString(R.string.zram_progress_preparing)
        ZramApplyStage.SWAPOFF -> resources.getString(R.string.zram_progress_swapoff)
        ZramApplyStage.RESETTING -> resources.getString(R.string.zram_progress_reset)
        ZramApplyStage.SETTING_ALGO -> resources.getString(R.string.zram_progress_set_algo)
        ZramApplyStage.RESTORING_SIZE -> resources.getString(R.string.zram_progress_restore_size)
        ZramApplyStage.REENABLING_SWAP -> resources.getString(R.string.zram_progress_reenable_swap)
        ZramApplyStage.VERIFYING -> resources.getString(R.string.zram_progress_verify)
        ZramApplyStage.DONE -> resources.getString(R.string.zram_progress_done)
    }

    // Перебудову міг почати й попередній екран чи профіль, тож після неї завжди читаємо, що вийшло.
    LaunchedEffect(zram == null, zramCompPath) {
        val path = zramCompPath
        if (zram != null || path == null) return@LaunchedEffect
        NodeLoads.load {
            val size = withContext(Dispatchers.IO) { readZramSize(path) }
            currentZramSize = size
            zramSizes = withContext(Dispatchers.IO) { zramSizes(size) }
            currentSecondary = withContext(Dispatchers.IO) { ZramManager.readSecondary(path.substringBeforeLast('/')) }
            currentDedup = withContext(Dispatchers.IO) {
                "${path.substringBeforeLast('/')}/use_dedup".takeIf { RootManager.nodeWritable(it, forceRefresh = true) }?.let { NodeValues.toBooleanOrNull(RootManager.readNode(it, forceRefresh = true)) }
            }
            val raw = withContext(Dispatchers.IO) { RootManager.readNode(path, forceRefresh = true) } ?: return@load
            availableZramComps = NodeValues.options(raw)
            currentZramComp = ZramManager.parseCurrentAlgorithm(raw)
            // На час перебудови swappiness дорівнює нулю, і саме його міг прочитати щойно відкритий екран.
            val swappiness = withContext(Dispatchers.IO) { RootManager.readNode("/proc/sys/vm/swappiness", forceRefresh = true) }
            if (swappinessPath != null && swappiness != null) currentSwappiness = displayForRaw(swappiness, swappinessLevels)
        }
    }

    var isLoading by remember { mutableStateOf(isRooted) }
    LaunchedEffect(isRooted) {
        if (isRooted) {
            isLoading = true
            NodeLoads.load {
                withContext(Dispatchers.IO) {
                    fun probeNode(vararg paths: String): Pair<String, String>? {
                        for (path in paths) {
                            val value = RootManager.readNode(path)?.trim().orEmpty()
                            if (value.isNotBlank() && RootManager.nodeWritable(path)) {
                                return path to value
                            }
                        }
                        return null
                    }

                    val disk = DataDisk.detect()
                    blockDevice = disk?.let { "${it.type} (${it.name})" } ?: virtualUnknownText

                    /** Перший вузол — на самому диску: його значення й показуємо. */
                    fun probeQueue(leaf: String): Pair<List<String>, String>? {
                        val paths = disk?.devicesFor(leaf).orEmpty().map { "/sys/block/$it/queue/$leaf" }
                        val main = paths.firstOrNull()?.let { probeNode(it) } ?: return null
                        return paths.filter { it == main.first || probeNode(it) != null } to main.second
                    }

                    val schedulerProbe = probeQueue("scheduler")
                    schedulerPaths = schedulerProbe?.first.orEmpty()
                    currentIo = schedulerProbe?.second?.let(NodeValues::selected) ?: unknownText
                    availableIos = schedulerProbe?.second?.let(NodeValues::options).orEmpty()

                    val readAheadProbe = probeQueue(DataDisk.READ_AHEAD)
                    readAheadPaths = readAheadProbe?.first.orEmpty()
                    currentReadAhead = readAheadProbe?.second?.let { resources.getString(R.string.io_kb_format, it) } ?: unknownText

                    val ioStatsProbe = probeQueue("iostats")
                    ioStatsPaths = ioStatsProbe?.first.orEmpty()
                    isIoStatsEnabled = ioStatsProbe?.second == "1"

                    val addRandomProbe = probeQueue("add_random")
                    addRandomPaths = addRandomProbe?.first.orEmpty()
                    isAddRandomEnabled = addRandomProbe?.second == "1"

                    val nrReqProbe = probeQueue("nr_requests")
                    nrRequestsPaths = nrReqProbe?.first.orEmpty()
                    currentNrRequests = displayForRaw(nrReqProbe?.second, nrRequestsLevels)

                    val zramCompProbe = ZramManager.sysPath()?.takeIf(ZramManager::canRebuild)?.let { probeNode("$it/comp_algorithm") }
                    zramCompPath = zramCompProbe?.first
                    hasZramLevel = zramCompPath?.let { RootManager.nodeExists(it.replace("comp_algorithm", "algorithm_params")) } == true
                    if (zramCompProbe != null) {
                        val raw = zramCompProbe.second
                        currentZramComp = ZramManager.parseCurrentAlgorithm(raw)
                        availableZramComps = NodeValues.options(raw)
                    }

                    val swappinessProbe = probeNode("/proc/sys/vm/swappiness")
                    swappinessPath = swappinessProbe?.first
                    swappinessPaths = SavedNodeTweaks.nodesOf("saved_swappiness").filter { RootManager.nodeExists(it) }
                    maxSwappiness = KernelValidation.maxSwappiness(System.getProperty("os.version"), swappinessProbe?.second?.toIntOrNull())
                    currentSwappiness = displayForRaw(swappinessProbe?.second, swappinessLevels)

                    val pcProbe = probeNode("/proc/sys/vm/page-cluster")
                    pageClusterPath = pcProbe?.first
                    currentPageCluster = displayForRaw(pcProbe?.second, pageClusterLevels)

                    val vfsProbe = probeNode("/proc/sys/vm/vfs_cache_pressure")
                    vfsPath = vfsProbe?.first
                    currentVfs = displayForRaw(vfsProbe?.second, vfsLevels)

                    val mglruProbe = probeNode("/sys/kernel/mm/lru_gen/enabled")
                    mglruPath = mglruProbe?.first
                    isMglruEnabled = NodeValues.toBooleanOrNull(mglruProbe?.second) == true

                    val wmProbe = probeNode("/proc/sys/vm/watermark_scale_factor")
                    watermarkPath = wmProbe?.first
                    currentWatermark = displayForRaw(wmProbe?.second, watermarkLevels)

                    val drProbe = probeNode("/proc/sys/vm/dirty_ratio")
                    dirtyRatioPath = drProbe?.first
                    currentDirtyRatio = displayForRaw(drProbe?.second, dirtyRatioLevels)

                    val dbgProbe = probeNode("/proc/sys/vm/dirty_background_ratio")
                    dirtyBgRatioPath = dbgProbe?.first
                    currentDirtyBgRatio = displayForRaw(dbgProbe?.second, dirtyBgRatioLevels)
                    currentDirtyTimes = dirtyTimes.mapNotNull { time ->
                        probeNode(*SavedNodeTweaks.nodesOf(time.key).toTypedArray())?.let { time.key to it.second }
                    }.toMap()
                }
                isLoading = false
            }
        } else {
            currentIo = lockedText
            currentReadAhead = lockedText
            currentNrRequests = lockedText
            currentZramComp = lockedText
            currentSwappiness = lockedText
            currentPageCluster = lockedText
            currentVfs = lockedText
            currentWatermark = lockedText
            currentDirtyRatio = lockedText
            currentDirtyBgRatio = lockedText
        }
    }

    /** Живе довше за екран: результат треба зберегти, навіть якщо екран закрили посеред операції. */
    fun applyZram(choice: ZramChoice) {
        tweakScope.launch(Dispatchers.IO) {
            val result = runCatching {
                LongTasks.run(context.applicationContext) {
                    TweakApplier.setZram(prefs, choice.algorithm, choice.sizeBytes, choice.secondary, choice.dedup) { stage, percent ->
                        KernelOperationNotifier.showProgress(context, zramStageText(stage), percent)
                    }
                }
            }.getOrElse(::failedResult)
            val text = when {
                result.ok -> R.string.zram_toast_success
                ZramManager.isSwapTooFull(result.err) && TweakApplier.isZramDeferred(prefs) -> R.string.zram_toast_deferred
                result.err == ZramManager.REASON_SIZE_IN_USE -> R.string.zram_toast_size_in_use
                result.err == "swapoff_timeout" -> R.string.zram_toast_slow
                result.err == ZramManager.REASON_LOW_MEMORY -> R.string.zram_toast_low_memory
                else -> R.string.zram_toast_failure
            }
            val message = if (text == R.string.zram_toast_failure) {
                resources.getString(text) + " " + context.kernelFailure(result.err)
            } else resources.getString(text)
            // Спливне повідомлення легко пропустити, тож причина лишається і в сповіщенні.
            KernelOperationNotifier.showFinished(context, if (result.ok) resources.getString(R.string.zram_progress_done) else message, result.ok)
            withContext(Dispatchers.Main) {
                Toast.makeText(context.applicationContext, message, Toast.LENGTH_LONG).show()
            }
        }
    }

    /** Живе довше за екран: на кількох гігабайтах ядро працює хвилини. */
    fun recompressZram() {
        tweakScope.launch(Dispatchers.IO) {
            val result = runCatching { LongTasks.run(context.applicationContext, R.string.zram_recompress_running) { TweakApplier.recompressZram() } }
                .getOrElse { ZramRecompression(0, failedResult(it).err) } ?: return@launch
            val error = result.error
            val message = when {
                error != null -> resources.getString(R.string.zram_recompress_failed) + " " + context.kernelFailure(error)
                result.savedKb == 0L -> resources.getString(R.string.zram_recompress_nothing)
                else -> resources.getString(R.string.zram_recompress_done, Formatter.formatShortFileSize(context, result.savedKb * 1024))
            }
            withContext(Dispatchers.Main) { Toast.makeText(context.applicationContext, message, Toast.LENGTH_LONG).show() }
        }
    }

    fun zramText(choice: ZramChoice) = choice.algorithm ?: choice.secondary ?: choice.dedup?.let { resources.getString(R.string.zram_dedup) } ?: resources.getString(R.string.io_zram_size_format, gibibytes(choice.sizeBytes ?: 0))

    fun scheduleZram(choice: ZramChoice, isCancelled: Boolean = false) {
        tweakScope.launch(Dispatchers.IO) {
            val isSaved = TweakApplier.scheduleZram(prefs, choice)
            if (isSaved && isCancelled) return@launch
            val message = if (isSaved) resources.getString(R.string.zram_scheduled, zramText(choice)) else resources.getString(R.string.action_failed)
            withContext(Dispatchers.Main) { Toast.makeText(context.applicationContext, message, Toast.LENGTH_LONG).show() }
        }
    }

    /** Теперішнє значення скасовує те, що чекало на перезавантаження, а другого з двох не чіпає. */
    fun keepZram(choice: ZramChoice) = if (scheduledZram != null) scheduleZram(choice, isCancelled = true) else applyZram(choice)

    if (askedAlgorithm != null || askedSize != null || askedSecondary != null || askedDedup != null) {
        val choice = ZramChoice(askedAlgorithm, askedSize, askedSecondary, askedDedup)
        fun close() {
            askedAlgorithm = null
            askedSize = null
            askedSecondary = null
            askedDedup = null
        }
        ZramTimeDialog(
            zramText(choice), runsOnBoot = prefs.getBoolean(BootGuard.KEY_RUN_ON_BOOT, false), onDismiss = ::close,
            onNow = { close(); applyZram(choice) }, onRestart = { close(); scheduleZram(choice) }
        )
    }

    ConfigScreenLayout(title = stringResource(R.string.io_screen_title), styles = styles, onBack = onBack) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(scrollState)
                .padding(bottom = 16.dp)
        ) {
            if (isLoading) {
                LoadingCards(styles)
                return@Column
            }
            if (isRooted) ImprovementsCard(TweaksRoute.IO_CONFIG, styles, onNavigate)
            val showStorageSection = schedulerPaths.isNotEmpty() || readAheadPaths.isNotEmpty() || nrRequestsPaths.isNotEmpty() || addRandomPaths.isNotEmpty() || ioStatsPaths.isNotEmpty() || !isRooted
            if (showStorageSection) {
                StyledBlockCard(styles = styles, title = stringResource(R.string.io_section_storage)) {
                    SettingsBadgeRow(
                        title = stringResource(R.string.io_device_type),
                        subtitle = stringResource(R.string.io_device_type_subtitle),
                        value = blockDevice,
                        isRooted = isRooted,
                        styles = styles
                    )

                    if (schedulerPaths.isNotEmpty() || !isRooted) {
                        SettingsDivider(styles)
                        SettingsDropdownRow(
                            title = stringResource(R.string.io_scheduler_title),
                            subtitle = stringResource(R.string.io_scheduler_subtitle),
                            currentValue = currentIo,
                            availableValues = availableIos,
                            isRooted = isRooted,
                            styles = styles
                        ) { selected ->
                            val lost = if (selected == currentIo) emptySet() else IO_SCHEDULER_KEYS
                            currentIo = selected
                            writer.write(resources.getString(R.string.io_scheduler_title), schedulerPaths, selected, "saved_scheduler", lost) {
                                currentIo = NodeValues.selected(it).ifBlank { unknownText }
                                schedulerChanges++
                            }
                        }
                    }

                    if (readAheadPaths.isNotEmpty() || !isRooted) {
                        SettingsDivider(styles)
                        SettingsDropdownRow(
                            title = stringResource(R.string.io_readahead_title),
                            subtitle = stringResource(R.string.io_readahead_subtitle),
                            currentValue = currentReadAhead,
                            availableValues = readAheadLevels,
                            isRooted = isRooted,
                            styles = styles
                        ) { selected ->
                            currentReadAhead = selected
                            val kb = selected.substringBefore(" ")
                            writer.write(resources.getString(R.string.io_readahead_title), readAheadPaths, kb, "saved_readahead") { currentReadAhead = if (it.isBlank()) unknownText else resources.getString(R.string.io_kb_format, it) }
                        }
                    }

                    if (nrRequestsPaths.isNotEmpty() || !isRooted) {
                        SettingsDivider(styles)
                        SettingsDropdownRow(
                            title = stringResource(R.string.io_queue_depth_title),
                            subtitle = stringResource(R.string.io_queue_depth_subtitle),
                            currentValue = currentNrRequests,
                            availableValues = nrRequestsLevels,
                            isRooted = isRooted,
                            styles = styles
                        ) { selected ->
                            currentNrRequests = selected
                            val value = selected.substringBefore(" ")
                            writer.write(resources.getString(R.string.io_queue_depth_title), nrRequestsPaths, value, "saved_nr_requests") { currentNrRequests = displayForRaw(it, nrRequestsLevels) }
                        }
                    }

                    if (addRandomPaths.isNotEmpty() || !isRooted) {
                        SettingsDivider(styles)
                        SettingsSwitchRow(
                            title = stringResource(R.string.io_add_random_title),
                            subtitle = stringResource(R.string.io_add_random_subtitle),
                            checked = isAddRandomEnabled,
                            enabled = isRooted,
                            styles = styles
                        ) { checked ->
                            isAddRandomEnabled = checked
                            val value = if (checked) "1" else "0"
                            writer.write(resources.getString(R.string.io_add_random_title), addRandomPaths, value, "saved_add_random") { isAddRandomEnabled = NodeValues.toBooleanOrNull(it) == true }
                        }
                    }

                    if (ioStatsPaths.isNotEmpty() || !isRooted) {
                        SettingsDivider(styles)
                        SettingsSwitchRow(
                            title = stringResource(R.string.io_iostats_title),
                            subtitle = stringResource(R.string.io_iostats_subtitle),
                            checked = isIoStatsEnabled,
                            enabled = isRooted,
                            styles = styles
                        ) { checked ->
                            isIoStatsEnabled = checked
                            val value = if (checked) "1" else "0"
                            writer.write(resources.getString(R.string.io_iostats_title), ioStatsPaths, value, "saved_iostats") { isIoStatsEnabled = NodeValues.toBooleanOrNull(it) == true }
                        }
                    }
                }
            }

            val showVmSection = zramCompPath != null || swappinessPath != null || pageClusterPath != null || vfsPath != null || !isRooted
            if (showVmSection) {
                StyledBlockCard(styles = styles, title = stringResource(R.string.io_section_vm)) {
                    if (zramCompPath != null || !isRooted) {
                        SettingsDropdownRow(
                            title = stringResource(R.string.io_zram_title),
                            subtitle = stringResource(R.string.io_zram_subtitle) +
                                if (hasZramLevel) " " + stringResource(R.string.io_zram_level_note) else "",
                            currentValue = currentZramComp,
                            availableValues = availableZramComps,
                            isRooted = isRooted,
                            styles = styles,
                            isBusy = zram != null,
                            progress = zram?.let { it.percent / 100f },
                            progressText = zram?.let { resources.getString(R.string.zram_row_progress_format, it.percent, zramStageText(it.stage)) }
                                ?: scheduledZram?.algorithm?.takeIf { it != currentZramComp }?.let { stringResource(R.string.zram_scheduled, it) }
                        ) { selected -> if (selected == currentZramComp) keepZram(ZramChoice(selected)) else askedAlgorithm = selected }

                        val sizes = zramSizes.associateBy { zramText(ZramChoice(sizeBytes = it)) }
                        SettingsDivider(styles)
                        SettingsDropdownRow(
                            title = stringResource(R.string.io_zram_size_title),
                            subtitle = stringResource(R.string.io_zram_size_subtitle),
                            currentValue = if (isRooted) currentZramSize?.let { zramText(ZramChoice(sizeBytes = it)) } ?: unknownText else lockedText,
                            availableValues = sizes.keys.toList(),
                            isRooted = isRooted,
                            styles = styles,
                            // Перебіг показує рядок алгоритму: перебудова одна на двох.
                            isBusy = zram != null,
                            progressText = scheduledZram?.sizeBytes?.takeIf { zram == null && it != currentZramSize }
                                ?.let { stringResource(R.string.zram_scheduled, zramText(ZramChoice(sizeBytes = it))) }
                        ) { selected ->
                            val choice = ZramChoice(sizeBytes = sizes[selected])
                            if (choice.sizeBytes == currentZramSize) keepZram(choice) else askedSize = choice.sizeBytes
                        }

                        currentDedup?.let { isOn ->
                            SettingsDivider(styles)
                            SettingsSwitchRow(stringResource(R.string.zram_dedup), stringResource(R.string.zram_dedup_help), isOn, styles, enabled = zram == null) { askedDedup = it }
                        }

                        currentSecondary?.let { secondary ->
                            SettingsDivider(styles)
                            SettingsDropdownRow(
                                title = stringResource(R.string.io_zram_recomp_title),
                                subtitle = stringResource(R.string.io_zram_recomp_subtitle),
                                currentValue = secondary.ifEmpty { stringResource(R.string.io_zram_recomp_none) },
                                availableValues = availableZramComps - currentZramComp,
                                isRooted = isRooted,
                                styles = styles,
                                isBusy = zram != null || isRecompressing,
                                progressText = scheduledZram?.secondary?.takeIf { zram == null && it != secondary }?.let { stringResource(R.string.zram_scheduled, it) }
                            ) { selected -> if (selected == secondary) keepZram(ZramChoice(secondary = selected)) else askedSecondary = selected }
                            if (secondary.isNotEmpty() && secondary != currentZramComp) SettingsNavigationRow(
                                title = stringResource(R.string.zram_recompress_title),
                                subtitle = stringResource(if (isRecompressing) R.string.zram_recompress_running else R.string.zram_recompress_text, secondary),
                                styles = styles, icon = AppIcons.Memory, enabled = zram == null && !isRecompressing, onClick = ::recompressZram
                            )
                        }
                    }

                    if (swappinessPath != null || !isRooted) {
                        if (zramCompPath != null || !isRooted) SettingsDivider(styles)
                        SettingsDropdownRow(
                            title = stringResource(R.string.io_zram_swappiness_title),
                            subtitle = stringResource(R.string.io_zram_swappiness_subtitle),
                            currentValue = currentSwappiness,
                            availableValues = swappinessLevels.filter { it.substringBefore(" ").toInt() <= maxSwappiness },
                            isRooted = isRooted,
                            styles = styles
                        ) { selected ->
                            currentSwappiness = selected
                            val value = selected.substringBefore(" ")
                            writer.write(resources.getString(R.string.io_zram_swappiness_title), swappinessPaths, value, "saved_swappiness") { currentSwappiness = displayForRaw(it, swappinessLevels) }
                        }
                    }

                    if (pageClusterPath != null || !isRooted) {
                        if (zramCompPath != null || swappinessPath != null || !isRooted) SettingsDivider(styles)
                        SettingsDropdownRow(
                            title = stringResource(R.string.io_page_cluster_title),
                            subtitle = stringResource(R.string.io_page_cluster_subtitle),
                            currentValue = currentPageCluster,
                            availableValues = pageClusterLevels,
                            isRooted = isRooted,
                            styles = styles
                        ) { selected ->
                            currentPageCluster = selected
                            val value = selected.substringBefore(" ")
                            writer.write(resources.getString(R.string.io_page_cluster_title), listOfNotNull(pageClusterPath), value, "saved_page_cluster") { currentPageCluster = displayForRaw(it, pageClusterLevels) }
                        }
                    }

                    if (vfsPath != null || !isRooted) {
                        if (zramCompPath != null || swappinessPath != null || pageClusterPath != null || !isRooted) SettingsDivider(styles)
                        SettingsDropdownRow(
                            title = stringResource(R.string.io_vfs_title),
                            subtitle = stringResource(R.string.io_vfs_subtitle),
                            currentValue = currentVfs,
                            availableValues = vfsLevels,
                            isRooted = isRooted,
                            styles = styles
                        ) { selected ->
                            currentVfs = selected
                            val value = selected.substringBefore(" ")
                            writer.write(resources.getString(R.string.io_vfs_title), listOfNotNull(vfsPath), value, "saved_vfs") { currentVfs = displayForRaw(it, vfsLevels) }
                        }
                    }
                }
            }

            if (isRooted) ExtraControls("Io", styles, refresh = schedulerChanges)
            val showAdvVmSection = mglruPath != null || watermarkPath != null || !isRooted
            if (showAdvVmSection) {
                StyledBlockCard(styles = styles, title = stringResource(R.string.io_section_adv_vm)) {
                    if (mglruPath != null || !isRooted) {
                        SettingsSwitchRow(
                            title = stringResource(R.string.io_mglru_title),
                            subtitle = stringResource(R.string.io_mglru_subtitle),
                            checked = isMglruEnabled,
                            enabled = isRooted,
                            styles = styles
                        ) { checked ->
                            isMglruEnabled = checked
                            val value = if (checked) "y" else "n"
                            writer.write(resources.getString(R.string.io_mglru_title), listOfNotNull(mglruPath), value, "saved_mglru") { isMglruEnabled = NodeValues.toBooleanOrNull(it) == true }
                        }
                    }

                    if (watermarkPath != null || !isRooted) {
                        if (mglruPath != null || !isRooted) SettingsDivider(styles)
                        SettingsDropdownRow(
                            title = stringResource(R.string.io_watermark_title),
                            subtitle = stringResource(R.string.io_watermark_subtitle),
                            currentValue = currentWatermark,
                            availableValues = watermarkLevels,
                            isRooted = isRooted,
                            styles = styles
                        ) { selected ->
                            currentWatermark = selected
                            val value = selected.substringBefore(" ")
                            writer.write(resources.getString(R.string.io_watermark_title), listOfNotNull(watermarkPath), value, "saved_watermark_scale") { currentWatermark = displayForRaw(it, watermarkLevels) }
                        }
                    }
                }
            }

            val showDirtySection = currentDirtyTimes.isNotEmpty() || dirtyRatioPath != null || dirtyBgRatioPath != null || !isRooted
            if (!showStorageSection && !showVmSection && !showAdvVmSection && !showDirtySection) NothingSupportedCard(styles)
            if (showDirtySection) {
                StyledBlockCard(styles = styles, title = stringResource(R.string.io_section_dirty)) {
                    if (dirtyRatioPath != null || !isRooted) {
                        SettingsDropdownRow(
                            title = stringResource(R.string.io_dirty_ratio_title),
                            subtitle = stringResource(R.string.io_dirty_ratio_subtitle),
                            currentValue = currentDirtyRatio,
                            availableValues = dirtyRatioLevels,
                            isRooted = isRooted,
                            styles = styles
                        ) { selected ->
                            currentDirtyRatio = selected
                            val value = selected.substringBefore(" ")
                            writer.write(resources.getString(R.string.io_dirty_ratio_title), listOfNotNull(dirtyRatioPath), value, "saved_dirty_ratio") { currentDirtyRatio = displayForRaw(it, dirtyRatioLevels) }
                        }
                    }

                    if (dirtyBgRatioPath != null || !isRooted) {
                        if (dirtyRatioPath != null || !isRooted) SettingsDivider(styles)
                        SettingsDropdownRow(
                            title = stringResource(R.string.io_dirty_bg_ratio_title),
                            subtitle = stringResource(R.string.io_dirty_bg_ratio_subtitle),
                            currentValue = currentDirtyBgRatio,
                            availableValues = dirtyBgRatioLevels,
                            isRooted = isRooted,
                            styles = styles
                        ) { selected ->
                            currentDirtyBgRatio = selected
                            val value = selected.substringBefore(" ")
                            writer.write(resources.getString(R.string.io_dirty_bg_ratio_title), listOfNotNull(dirtyBgRatioPath), value, "saved_dirty_bg_ratio") { currentDirtyBgRatio = displayForRaw(it, dirtyBgRatioLevels) }
                        }
                    }

                    dirtyTimes.filter { it.key in currentDirtyTimes }.forEach { time ->
                        SettingsDivider(styles)
                        val options = time.values.associateBy { stringResource(R.string.io_seconds, it.toInt() / 100) }
                        val raw = currentDirtyTimes.getValue(time.key)
                        SettingsDropdownRow(
                            title = stringResource(time.title),
                            subtitle = stringResource(time.subtitle),
                            currentValue = raw.toIntOrNull()?.let { stringResource(R.string.io_seconds, it / 100) } ?: raw,
                            availableValues = options.keys.toList(),
                            isRooted = isRooted,
                            styles = styles
                        ) { selected ->
                            val value = options.getValue(selected)
                            currentDirtyTimes = currentDirtyTimes + (time.key to value)
                            writer.write(resources.getString(time.title), SavedNodeTweaks.nodesOf(time.key), value, time.key) { currentDirtyTimes = currentDirtyTimes + (time.key to it) }
                        }
                    }
                }
            }
            if (isRooted) StorageCareCard(styles)
        }
    }
}

/** @param values соті частки секунди, як у ядрі. */
private class DirtyTime(val key: String, @param:StringRes val title: Int, @param:StringRes val subtitle: Int, val values: List<String>)

private fun readZramSize(algorithmPath: String): Long? =
    RootManager.readNode(algorithmPath.replace("comp_algorithm", "disksize"), forceRefresh = true)?.trim()?.toLongOrNull()?.takeIf { it > 0 }

/** Разом із теперішнім і заводським: до них завжди можна повернутися. */
private fun zramSizes(current: Long?): List<Long> {
    val total = RootManager.readNode(ZramManager.MEMINFO_PATH)?.lineSequence()?.firstOrNull { it.startsWith("MemTotal:") }
        ?.filter(Char::isDigit)?.toLongOrNull() ?: return emptyList()
    return ZramManager.sizeOptions(total, current, StockValues.default?.zram()?.sizeBytes)
}

/** Два знаки: заводський розмір не завжди круглий. */
internal fun gibibytes(bytes: Long): String = NumberFormat.getInstance().apply { maximumFractionDigits = 2 }.format(bytes / 1073741824.0)

@Composable
internal fun ZramTimeDialog(value: String, runsOnBoot: Boolean, onDismiss: () -> Unit, onNow: () -> Unit, onRestart: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.zram_time_title, value)) },
        text = {
            val text = stringResource(R.string.zram_time_text)
            Text(if (runsOnBoot) text else text + "\n\n" + stringResource(R.string.zram_time_boot), Modifier.verticalScroll(rememberScrollState()))
        },
        confirmButton = { TextButton(onClick = onRestart) { Text(stringResource(R.string.zram_time_restart)) } },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text(stringResource(R.string.common_cancel)) }
            TextButton(onClick = onNow) { Text(stringResource(R.string.zram_time_now)) }
        }
    )
}
