package com.craftforge.app.util

import android.app.Application
import androidx.test.core.app.ApplicationProvider
import com.craftforge.app.data.RomMatch
import java.io.File
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class SystemFlagsTest {

    @get:Rule
    val folder = TemporaryFolder()

    private lateinit var store: File
    private lateinit var controller: SystemFlagController

    @Before
    fun setUp() {
        store = folder.newFolder("store")
        val prelude = """
            export STORE=${store.path}
            getprop() { cat "${'$'}STORE/${'$'}1" 2>/dev/null || true; }
            setprop() { [ -e "${'$'}STORE/deny_${'$'}1" ] && return 1; printf %s "${'$'}2" > "${'$'}STORE/${'$'}1"; }
            settings() {
              case ${'$'}1 in
                get) cat "${'$'}STORE/${'$'}3" 2>/dev/null || echo null;;
                put) printf %s "${'$'}4" > "${'$'}STORE/${'$'}3";;
                delete) rm -f "${'$'}STORE/${'$'}3";;
              esac
            }
            export -f getprop setprop settings
        """.trimIndent()
        RootManager.resetForTests(listOf(createFakeSu(folder.root, prelude)))
        controller = SystemFlagController(TweakPrefs.open(ApplicationProvider.getApplicationContext<Application>()), BootRescue(folder.newFolder("adb").path))
    }

    @After
    fun tearDown() = RootManager.resetForTests(listOf("su"))

    private fun value(key: String) = File(store, key).takeIf { it.exists() }?.readText()

    @Test
    fun `turning a flag off restores what was there before`() {
        File(store, "persist.sys.computility.cpulevel").writeText("3")
        assertTrue(controller.enable(SystemFlag.FLAGSHIP_LEVEL).ok)
        assertEquals("6", value("persist.sys.computility.cpulevel"))
        assertEquals(FlagState.ON, controller.state(SystemFlag.FLAGSHIP_LEVEL))

        assertTrue(controller.disable(SystemFlag.FLAGSHIP_LEVEL).ok)
        assertEquals("3", value("persist.sys.computility.cpulevel"))
        assertEquals("", value("persist.sys.computility.gpulevel"))
        assertEquals(FlagState.OFF, controller.state(SystemFlag.FLAGSHIP_LEVEL))
    }

    @Test
    fun `an unset system setting is deleted again`() {
        assertTrue(controller.enable(SystemFlag.GESTURE_LINE).ok)
        assertEquals("1", value("hide_gesture_line"))
        assertTrue(controller.disable(SystemFlag.GESTURE_LINE).ok)
        assertEquals(null, value("hide_gesture_line"))
    }

    @Test
    fun `a rejected value rolls back the whole flag`() {
        File(store, "persist.sys.computility.cpulevel").writeText("3")
        File(store, "deny_persist.sys.computility.gpulevel").createNewFile()
        assertFalse(controller.enable(SystemFlag.FLAGSHIP_LEVEL).ok)
        assertEquals("3", value("persist.sys.computility.cpulevel"))
        assertEquals(FlagState.OFF, controller.state(SystemFlag.FLAGSHIP_LEVEL))
    }

    @Test
    fun `a flag enabled by the firmware is left alone`() {
        File(store, "hide_gesture_line").writeText("1")
        assertEquals(FlagState.NATIVE, controller.state(SystemFlag.GESTURE_LINE))
    }

    @Test
    fun `visual level matches the version of HyperOS`() {
        fun enable(major: Int): String? {
            val prefs = TweakPrefs.open(ApplicationProvider.getApplicationContext<Application>())
            val flags = SystemFlagController(prefs, BootRescue(folder.newFolder().path), major)
            assertTrue(flags.enable(SystemFlag.ADVANCED_TEXTURES).ok)
            return value("persist.sys.advanced_visual_release").also { assertTrue(flags.disable(SystemFlag.ADVANCED_TEXTURES).ok) }
        }
        assertEquals("4", enable(3))
        assertEquals("6", enable(4))
    }

    @Test
    fun `android flags are offered on every phone that reads them`() {
        assertEquals(listOf(SystemFlag.MOBILE_DATA_ON_DEMAND), SystemFlag.availableOn(null, sdk = 31))
        assertEquals(listOf(SystemFlag.MOBILE_DATA_ON_DEMAND, SystemFlag.KEEP_CHILD_PROCESSES), SystemFlag.availableOn(null, sdk = 32))
    }

    /** На відміну від прапорців прошивки, типове значення тут відоме. */
    @Test
    fun `android flag turned on in developer options can be turned off`() {
        File(store, "mobile_data_always_on").writeText("0")
        assertEquals(FlagState.ON, controller.state(SystemFlag.MOBILE_DATA_ON_DEMAND))
        assertTrue(controller.disable(SystemFlag.MOBILE_DATA_ON_DEMAND).ok)
        assertEquals(null, value("mobile_data_always_on"))
        assertEquals(FlagState.OFF, controller.state(SystemFlag.MOBILE_DATA_ON_DEMAND))
    }

    @Test
    fun `settings flags work through a shell without root`() {
        RootManager.resetForTests(emptyList())
        val values = mutableMapOf<String, String>()
        val shell = SystemFlagController(TweakPrefs.open(ApplicationProvider.getApplicationContext<Application>()), BootRescue(folder.root.path), exec = {
            val words = it.split(" ")
            when (words[1]) {
                "put" -> values[words[3]] = words[4].trim('\'')
                "delete" -> values.remove(words[3])
            }
            RootManager.CmdResult(0, if (words[1] == "get") values[words[3]] ?: "null" else "", "")
        })
        assertEquals(SystemFlag.entries - SystemFlag.ADVANCED_TEXTURES - SystemFlag.FLAGSHIP_LEVEL, SystemFlag.entries.filter { it.worksWithShell })
        assertTrue(shell.enable(SystemFlag.GESTURE_LINE).ok)
        assertEquals("1", values["hide_gesture_line"])
        assertTrue(shell.disable(SystemFlag.GESTURE_LINE).ok)
        assertTrue(values.isEmpty())
    }

    /** Запускає скрипт завантаження з підставними командами; повертає, чи просив він перезавантажити. */
    private fun boot(completed: Boolean, crashing: Boolean = false): Boolean {
        val script = File(folder.root, "adb/service.d/craftforge-rescue.sh")
        val rebooted = File(folder.root, "rebooted").apply { delete() }
        val stubs = """
            getprop() { if [ "${'$'}1" = sys.boot_completed ]; then echo ${if (completed) 1 else 0}; else cat "${store.path}/${'$'}1" 2>/dev/null; fi; }
            setprop() { printf %s "${'$'}2" > "${store.path}/${'$'}1"; }
            pidof() { ${if (crashing) "date +%N" else "echo 1"}; }
            sleep() { :; }
            sync() { :; }
            reboot() { touch ${rebooted.path}; }
        """.trimIndent()
        assertEquals(0, ProcessBuilder("bash", "-c", stubs + "\n" + script.readText()).start().waitFor())
        return rebooted.exists()
    }

    private fun rescueInstalled() = File(folder.root, "adb/service.d/craftforge-rescue.sh").exists()

    @Test
    fun `phone that does not start gets its values back`() {
        for (crashing in listOf(false, true)) {
            File(store, "persist.sys.computility.cpulevel").writeText("3")
            assertTrue(controller.enable(SystemFlag.FLAGSHIP_LEVEL).ok)
            assertTrue(boot(completed = crashing, crashing = crashing))
            assertEquals("3", value("persist.sys.computility.cpulevel"))
            assertFalse(rescueInstalled())
            assertEquals(FlagState.OFF, controller.state(SystemFlag.FLAGSHIP_LEVEL))
        }
    }

    @Test
    fun `repeated restarts before the end of boot restore the values`() {
        assertTrue(controller.enable(SystemFlag.FLAGSHIP_LEVEL).ok)
        File(folder.root, "adb/craftforge-boots").writeText("2")
        assertTrue(boot(completed = true))
        assertEquals("", value("persist.sys.computility.cpulevel"))
    }

    @Test
    fun `successful boot keeps the flag and removes the script`() {
        assertTrue(controller.enable(SystemFlag.FLAGSHIP_LEVEL).ok)
        assertTrue(rescueInstalled())
        assertFalse(boot(completed = true))
        assertFalse(rescueInstalled())
        assertEquals(FlagState.ON, controller.state(SystemFlag.FLAGSHIP_LEVEL))
        assertTrue(controller.disable(SystemFlag.FLAGSHIP_LEVEL).ok)
        assertFalse(rescueInstalled())
    }

    @Test
    fun `flags depend on the hyper os version`() {
        fun flags(name: String, version: String) = SystemFlag.availableOn(RomMatch(name, name, version)).filter { !it.isAndroid }
        assertEquals(emptyList<SystemFlag>(), flags("MIUI", "14.0.6.0"))
        assertEquals(listOf(SystemFlag.GESTURE_LINE), flags("HyperOS", "1.0.5.0"))
        assertEquals(SystemFlag.entries.filter { !it.isAndroid }, flags("HyperOS", "4.0.1.0"))
    }

    @Test
    fun `properties are not changed when the boot protection cannot be installed`() {
        val unprotected = SystemFlagController(
            TweakPrefs.open(ApplicationProvider.getApplicationContext<Application>()), BootRescue(File(folder.root, "missing").path)
        )
        assertFalse(unprotected.enable(SystemFlag.FLAGSHIP_LEVEL).ok)
        assertEquals(null, value("persist.sys.computility.cpulevel"))
        assertEquals(FlagState.OFF, unprotected.state(SystemFlag.FLAGSHIP_LEVEL))
        assertTrue(unprotected.enable(SystemFlag.GESTURE_LINE).ok)
    }
}
