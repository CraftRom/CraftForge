package com.craftforge.app.ui.viewmodel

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
    fun `device data does not wait for the root prompt`() = runBlocking {
        val answered = folder.newFile("answered").apply { delete() }
        RootManager.resetForTests(listOf(createFakeSu(folder.root, "while [ ! -e '${answered.path}' ]; do sleep 0.1; done")))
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
        withTimeout(10_000) { while (viewModel.rootAccess() != "Немає") delay(50) }

        observer.cancelAndJoin()
        val snapshot = viewModel.batteryDetailsData.value
        delay(3_000)
        assertTrue(snapshot === viewModel.batteryDetailsData.value)
    }
}
