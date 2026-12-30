package com.craftforge.app.ui.viewmodel

import android.content.Context
import android.content.ContextWrapper
import android.os.SystemClock
import com.craftforge.app.data.DeviceInfoProvider
import com.craftforge.app.data.DynamicDeviceInfo
import com.craftforge.app.data.LivePart
import com.craftforge.app.data.LiveStats
import com.craftforge.app.ui.screens.InfoTab
import com.craftforge.app.util.CountingContext
import com.craftforge.app.util.GpuLoad
import com.craftforge.app.util.RootManager
import com.craftforge.app.util.createFakeSu
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.util.TimeZone

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "uk")
class DeviceDetailViewModelTest {

    @get:Rule
    val folder = TemporaryFolder()

    @Before
    fun setUp() = RootManager.resetForTests(emptyList())

    @After
    fun tearDown() = RootManager.resetForTests(emptyList())

    private fun DeviceDetailViewModel.rootAccess() =
        systemData.value.flatMap { it.items }.first { it.label == "Root-доступ" }.value

    @Test
    fun `missing optional services do not block tablet details`() {
        val calls = mutableListOf<String>()
        val tablet = object : ContextWrapper(RuntimeEnvironment.getApplication()) {
            override fun getApplicationContext(): Context = this
            override fun getSystemService(name: String): Any? {
                calls += name
                return when (name) {
                    TELEPHONY_SERVICE, SENSOR_SERVICE, DISPLAY_SERVICE, CONNECTIVITY_SERVICE -> null
                    else -> super.getSystemService(name)
                }
            }
        }
        val provider = DeviceInfoProvider(tablet)
        provider.homeStats(LiveStats())
        assertTrue(Context.TELEPHONY_SERVICE !in calls)
        assertTrue(Context.CONNECTIVITY_SERVICE !in calls)
        assertTrue(Context.DISPLAY_SERVICE !in calls)
        val details = provider.getStaticDeviceInfo()
        assertNull(details.activeModemCount)
        assertTrue(details.sensors.isEmpty())
        val dynamic = provider.getDynamicDeviceInfo()
        assertEquals(0, dynamic.displayRefreshRate)
        assertNull(dynamic.wifiStandard)
        val sample = dynamic.copy(cpuFrequencies = listOf(2016, 2304), cpuTemperatureC = 48.2f)
        val first = LiveStats().next(sample, 100L to 50L, emptyList())
        assertEquals(0, first.cores.first().maxMhz)
        val second = first.next(
            sample.copy(cpuFrequencies = listOf(800, 0), cpuTemperatureC = null),
            100L to 50L, listOf(2016, 2304)
        )
        assertEquals(listOf(2016f, 800f), second.cores.first().frequency.points)
        assertEquals(2016, second.cores.first().maxMhz)
        assertNull(second.cores.last().frequency.last)
        assertNull(second.cpuTemperature.last)
    }

    @Test
    fun `device data does not wait for the root prompt`() = runBlocking {
        val answered = folder.newFile("answered").apply { delete() }
        RootManager.resetForTests(listOf(createFakeSu(folder.root, "while [ ! -e '${answered.path}' ]; do sleep 0.1; done")))
        launch(Dispatchers.IO) { RootManager.hasRoot() }
        val viewModel = DeviceDetailViewModel(RuntimeEnvironment.getApplication())
        val observer = launch(Dispatchers.IO) { viewModel.observe() }
        withTimeout(20_000) { while (viewModel.batteryDetailsData.value.isEmpty()) delay(50) }
        assertEquals("Перевіряється…", viewModel.rootAccess())

        answered.createNewFile()
        withTimeout(20_000) { while (viewModel.rootAccess() != "Надано") delay(50) }
        observer.cancelAndJoin()
    }

    @Test
    fun `data is localized and polling stops with the observer`() = runBlocking {
        val viewModel = DeviceDetailViewModel(RuntimeEnvironment.getApplication())
        val observer = launch(Dispatchers.IO) { viewModel.observe() }
        withTimeout(30_000) { while (viewModel.batteryDetailsData.value.isEmpty()) delay(50) }

        assertEquals("Пристрій", viewModel.overviewData.value.single().title)
        launch(Dispatchers.IO) { RootManager.hasRoot() }
        withTimeout(10_000) { while (viewModel.rootAccess() != "Немає") delay(50) }

        observer.cancelAndJoin()
        val snapshot = viewModel.batteryDetailsData.value
        delay(3_000)
        assertTrue(snapshot === viewModel.batteryDetailsData.value)
    }

    @Test
    fun `home watches only live values and hands over to the details`() = runBlocking {
        val viewModel = DeviceDetailViewModel(RuntimeEnvironment.getApplication())
        val initial = viewModel.live.value
        val home = launch(Dispatchers.IO) { viewModel.observe(detailed = false) }
        withTimeout(20_000) { while (viewModel.live.value === initial) delay(50) }
        assertTrue(viewModel.overviewData.value.isEmpty())

        // Новий екран починає, не чекаючи, поки зупиниться попередній.
        home.cancel()
        val details = launch(Dispatchers.IO) { viewModel.observe() }
        withTimeout(30_000) { while (viewModel.connectivityData.value.isEmpty()) delay(50) }
        details.cancelAndJoin()
    }

    @Test
    fun `density changed while the app runs is shown`() = runBlocking {
        val viewModel = DeviceDetailViewModel(RuntimeEnvironment.getApplication()).apply { refreshIntervalMs = 50 }
        fun density() = viewModel.displayCameraData.value.flatMap { it.items }.firstOrNull { it.value.endsWith(" DPI") }?.value
        val observer = launch(Dispatchers.IO) { viewModel.observe() }
        withTimeout(30_000) { while (density() == null) delay(10) }
        val sensors = viewModel.overviewData.value
        RuntimeEnvironment.setQualifiers("+xxhdpi")
        withTimeoutOrNull(10_000) { while (density() != "480 DPI") delay(10) }
        assertEquals("480 DPI", density())
        assertTrue("the slow part is not collected again", sensors === viewModel.overviewData.value)
        observer.cancelAndJoin()
    }

    @Test
    fun `new time zone is shown without a restart`() = runBlocking {
        val before = TimeZone.getDefault()
        try {
            TimeZone.setDefault(TimeZone.getTimeZone("Europe/Kyiv"))
            val viewModel = DeviceDetailViewModel(RuntimeEnvironment.getApplication()).apply { refreshIntervalMs = 50 }
            fun zone() = viewModel.systemData.value.flatMap { it.items }.firstOrNull { it.label == "Часовий пояс" }?.value.orEmpty()
            val observer = launch(Dispatchers.IO) { viewModel.observe() }
            withTimeout(30_000) { while (zone().isEmpty()) delay(10) }
            val first = zone()
            TimeZone.setDefault(TimeZone.getTimeZone("Asia/Tokyo"))
            withTimeoutOrNull(10_000) { while (zone() == first) delay(10) }
            assertTrue(zone(), "Tokyo" in zone())
            observer.cancelAndJoin()
        } finally {
            TimeZone.setDefault(before)
        }
    }

    /** Попередні значення застарівають: далі кожне читання видно за зверненням до системи. */
    private fun expireCaches() = SystemClock.setCurrentTimeMillis(SystemClock.uptimeMillis() + 60_000)

    @Test
    fun `hidden groups are read once and then kept`() {
        val app = CountingContext()
        val provider = DeviceInfoProvider(app)
        fun read(vararg parts: LivePart): Set<String> {
            app.calls.clear()
            provider.getDynamicDeviceInfo(100L to 50L, parts.toSet())
            return app.calls.toSet()
        }
        // Температурний стан процесора читається через POWER_SERVICE.
        val first = read(LivePart.DISPLAY)
        assertTrue(first.containsAll(setOf("battery", Context.POWER_SERVICE, Context.CONNECTIVITY_SERVICE)))
        expireCaches()
        val camera = read(LivePart.DISPLAY)
        assertTrue(camera.toString(), Context.DISPLAY_SERVICE in camera)
        assertTrue(camera.none { it == "battery" || it == Context.POWER_SERVICE || it == Context.CONNECTIVITY_SERVICE })
        assertEquals(setOf(Context.POWER_SERVICE), read(LivePart.CPU))
        assertTrue("battery" in read(LivePart.BATTERY))
        assertTrue(Context.CONNECTIVITY_SERVICE in read(LivePart.NETWORK))
    }

    @Test
    fun `only the visible tab is measured and a new one does not wait its turn`() = runBlocking {
        val app = CountingContext()
        val viewModel = DeviceDetailViewModel(app).apply { refreshIntervalMs = 50 }
        suspend fun await(message: String, condition: () -> Boolean) {
            withTimeoutOrNull(30_000) { while (!condition()) delay(10); true } ?: throw AssertionError(message)
        }
        suspend fun awaitCpuPasses(more: Int) = app.count(Context.POWER_SERVICE).let { before ->
            await("no CPU readings") { app.count(Context.POWER_SERVICE) >= before + more }
        }
        val observer = launch(Dispatchers.IO) { viewModel.observe() }
        await("nothing is loaded") { viewModel.batteryDetailsData.value.isNotEmpty() }
        viewModel.show(InfoTab.CPU_GPU.parts)
        // Прохід, який уже тривав, міг ще стосуватися всіх вкладок.
        awaitCpuPasses(2)
        expireCaches()
        val battery = app.count("battery")
        awaitCpuPasses(3)
        assertEquals(battery, app.count("battery"))

        // Наступний плановий прохід настав би значно пізніше за межу очікування.
        viewModel.refreshIntervalMs = 600_000
        delay(500)
        viewModel.show(InfoTab.BATTERY.parts)
        await("the opened tab waits its turn") { app.count("battery") > battery }
        observer.cancelAndJoin()
    }

    @Test
    fun `rotation and return to the screen keep one loop and the collected details`() = runBlocking {
        val app = CountingContext()
        val viewModel = DeviceDetailViewModel(app).apply { refreshIntervalMs = 50 }
        viewModel.show(InfoTab.CPU_GPU.parts)
        var screen = launch(Dispatchers.IO) { viewModel.observe() }
        withTimeout(30_000) { while (viewModel.connectivityData.value.isEmpty()) delay(10) }
        val sensors = app.count(Context.SENSOR_SERVICE)
        val details = viewModel.overviewData.value
        repeat(3) {
            // Нова Activity починає спостерігати, коли стара ще не зупинилася.
            val old = screen
            screen = launch(Dispatchers.IO) { viewModel.observe() }
            old.cancelAndJoin()
        }
        val passes = app.count(Context.POWER_SERVICE)
        withTimeout(30_000) { while (app.count(Context.POWER_SERVICE) < passes + 3) delay(10) }
        assertEquals(sensors, app.count(Context.SENSOR_SERVICE))
        assertTrue(details === viewModel.overviewData.value)

        screen.cancelAndJoin()
        val stopped = app.calls.size
        delay(500)
        assertEquals("a loop is left behind", stopped, app.calls.size)
    }

    @Test
    fun `a missing reading names the reason and a known one names the source`() {
        val viewModel = DeviceDetailViewModel(RuntimeEnvironment.getApplication())
        val provider = DeviceInfoProvider(RuntimeEnvironment.getApplication())
        val static = provider.getStaticDeviceInfo()
        val silent = provider.getDynamicDeviceInfo().copy(
            cpuFrequencies = listOf(0, 0), cpuGovernor = null, cpuTemperatureC = null, cpuUsagePercent = null, isCpuUsagePending = false,
            gpuLoad = null, gpuSource = null, batteryTemperatureC = null, isRooted = false
        )
        fun show(dynamic: DynamicDeviceInfo): Map<String, String> {
            viewModel.updateDynamicData(static, dynamic, setOf(LivePart.CPU, LivePart.BATTERY))
            return (viewModel.cpuGpuData.value + viewModel.batteryDetailsData.value).flatMap { it.items }.associate { it.label to it.value }
        }
        val readings = listOf(
            "Завантаження CPU (усі ядра)", "Частоти за даними драйвера", "Температура CPU", "Частота GPU за даними драйвера", "Навантаження GPU"
        )
        val withoutRoot = show(silent)
        readings.forEach { assertEquals(it, "Без root недоступно", withoutRoot[it]) }
        assertEquals("Система не повідомляє", withoutRoot["Температура"])
        assertTrue("Джерело частоти" !in withoutRoot && "Джерело даних GPU" !in withoutRoot)
        assertTrue(withoutRoot["Останній вимір"].orEmpty().matches(Regex("\\d{1,2}:\\d{2}:\\d{2}.*")))

        val rooted = show(silent.copy(isRooted = true, isCpuUsagePending = true))
        assertEquals("Потрібен ще один вимір", rooted[readings.first()])
        readings.drop(1).forEach { assertEquals(it, "Драйвер не повідомляє", rooted[it]) }

        // Справжній нуль лишається нулем.
        val known = show(silent.copy(cpuFrequencies = listOf(1800, 0), cpuUsagePercent = 0, gpuLoad = GpuLoad(null, 0), gpuSource = "/sys/gpu/load"))
        assertEquals("0%", known[readings.first()])
        assertEquals("1800 MHz, —", known["Частоти за даними драйвера"])
        assertTrue("Джерело частоти" in known)
        assertEquals("0%", known["Навантаження GPU"])
        assertEquals("Без root недоступно", known["Частота GPU за даними драйвера"])
        assertEquals("/sys/gpu/load", known["Джерело даних GPU"])
    }
}
