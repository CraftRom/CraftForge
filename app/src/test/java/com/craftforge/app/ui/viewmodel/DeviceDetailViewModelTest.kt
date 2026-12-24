package com.craftforge.app.ui.viewmodel

import com.craftforge.app.util.RootManager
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
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "uk")
class DeviceDetailViewModelTest {

    @Before
    fun setUp() = RootManager.resetForTests(emptyList())

    @After
    fun tearDown() = RootManager.resetForTests(emptyList())

    @Test
    fun `data is localized and polling stops with the observer`() = runBlocking {
        val viewModel = DeviceDetailViewModel(RuntimeEnvironment.getApplication())
        val observer = launch(Dispatchers.IO) { viewModel.observe() }
        withTimeout(30_000) { while (viewModel.batteryDetailsData.value.isEmpty()) delay(50) }

        assertEquals("Пристрій", viewModel.headData.value.first().label)
        val rootAccess = viewModel.systemData.value.flatMap { it.items }.first { it.label == "Root-доступ" }
        assertEquals("Немає", rootAccess.value)

        observer.cancelAndJoin()
        val snapshot = viewModel.batteryDetailsData.value
        delay(3_000)
        assertTrue(snapshot === viewModel.batteryDetailsData.value)
    }
}
