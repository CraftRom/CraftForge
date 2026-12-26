package com.craftforge.app.ui.viewmodel

import android.content.Context
import android.content.ContextWrapper
import com.craftforge.app.data.DeviceInfoProvider
import com.craftforge.app.data.LiveStats
import com.craftforge.app.util.RootManager
import com.craftforge.app.util.createFakeSu
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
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
}
