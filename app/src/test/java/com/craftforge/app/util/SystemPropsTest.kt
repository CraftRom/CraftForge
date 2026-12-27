package com.craftforge.app.util

import com.craftforge.app.data.DeviceFacts
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class SystemPropsTest {

    @get:Rule
    val tmp = TemporaryFolder()

    @Before
    fun setUp() {
        SystemProps.resetForTests()
        val getprop = "getprop() { [ \"\$1\" = ro.lineage.version ] && echo 24.0-20261010-UNOFFICIAL-Mi439; }; export -f getprop"
        RootManager.resetForTests(listOf(createFakeSu(tmp.root, getprop)))
    }

    @After
    fun tearDown() {
        SystemProps.resetForTests()
        RootManager.resetForTests(listOf("su"))
    }

    @Test
    fun `firmware hidden from apps is recognized once root is granted`() {
        SystemProps.loadHidden()
        assertNull("root is not asked for", DeviceFacts.detectRom(SystemProps::get))
        RootManager.hasRoot()
        SystemProps.loadHidden()
        val rom = DeviceFacts.detectRom(SystemProps::get)
        assertEquals("LineageOS" to "24.0", rom?.name to rom?.version)
        assertEquals(setOf("ro.lineage.version"), SystemProps.hidden.value.keys)
    }
}
