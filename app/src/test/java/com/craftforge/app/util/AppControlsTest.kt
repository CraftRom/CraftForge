package com.craftforge.app.util

import android.content.Context
import android.content.pm.ApplicationInfo
import android.content.pm.PackageInfo
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class AppControlsTest {

    private val app: Context = RuntimeEnvironment.getApplication()
    private val commands = mutableListOf<String>()
    private var level = "10"
    private var uids = "none"
    private var obeys = true
    private var isGame = false
    private var gameMode = "standard"
    private var gameScale = "-1.0"
    private var gameFps = "0"

    // Рядки з GameManagerShellCommand в Android 14.
    private val gameModes get() = if (isGame) "x.game current mode: $gameMode, available game modes: [standard,performance,custom]"
        else "x.game current mode: unsupported, available game modes: []"
    private val gameConfig get() = "x.game interventions: \n[Name:x.game Modes: {2=[Game Mode:2,Scaling:0.9,Use Angle:false,Fps:90,Loading Boost Duration:-1], " +
        "4=[Game Mode:4,Scaling:$gameScale,Use Angle:false,Fps:$gameFps,Loading Boost Duration:-1]}]"
    private val controls = AppControls(app) { command ->
        commands += command
        val out = when {
            "get-standby-bucket" in command -> level
            "set-standby-bucket" in command -> "".also { if (obeys) level = "40" }
            "game list-modes" in command -> gameModes
            "game list-configs" in command -> gameConfig
            "game mode" in command -> "".also { if (obeys) gameMode = Regex("--user 0 (\\w+) ").find(command)!!.groupValues[1] }
            "game set" in command -> "".also {
                if (obeys) {
                    gameMode = "custom"
                    gameScale = Regex("--downscale (\\S+)").find(command)!!.groupValues[1].replace("disable", "-1.0")
                    gameFps = Regex("--fps (\\d+)").find(command)?.groupValues?.get(1) ?: "0"
                    if ("&& cmd game mode --user 0 standard" in command) gameMode = "standard"
                }
            }
            "netpolicy list" in command -> "Restrict background blacklisted UIDs: $uids"
            "netpolicy add" in command -> "".also { if (obeys) uids = "10100 10201" }
            "netpolicy remove" in command -> "".also { uids = "10100" }
            else -> ""
        }
        RootManager.CmdResult(0, out, "")
    }

    @Before
    fun setUp() = listOf("x.game" to 10201, "com.miui.home" to 10202).forEach { (name, id) ->
        shadowOf(app.packageManager).installPackage(PackageInfo().apply {
            packageName = name
            applicationInfo = ApplicationInfo().apply {
                packageName = name
                uid = id
                sourceDir = "/data/app/$name"
                flags = ApplicationInfo.FLAG_INSTALLED
            }
        })
    }

    @Test
    fun `changes are read back`() {
        val game = listOf("x.game")
        assertEquals(AppControlState(StandbyBucket.ACTIVE, false), controls.read(game))
        assertNull(controls.setBucket(game, StandbyBucket.RARE))
        assertNull(controls.setDataRestricted(game, true))
        assertEquals(AppControlState(StandbyBucket.RARE, true), controls.read(game))
        assertNull(controls.setDataRestricted(game, false))
        assertNull(controls.stop(game))
        assertTrue(commands.last(), commands.last().startsWith("am force-stop --user 0 "))
        obeys = false
        assertEquals("code 0", controls.setBucket(game, StandbyBucket.RESTRICTED))
        assertEquals("code 0", controls.setDataRestricted(game, true))
    }

    @Test
    fun `game mode and resolution are read back`() {
        val game = listOf("x.game")
        assertNull(controls.read(game)!!.game)
        isGame = true
        val modes = setOf(GameMode.STANDARD, GameMode.PERFORMANCE, GameMode.CUSTOM)
        assertEquals(GameState(GameMode.STANDARD, modes, 100), controls.read(game)!!.game)
        assertNull(controls.setGameMode(game, GameMode.PERFORMANCE))
        assertEquals(GameState(GameMode.PERFORMANCE, modes, 100), controls.read(game)!!.game)

        assertNull(controls.setGameScale(game, 70))
        assertEquals(GameState(GameMode.CUSTOM, modes, 70), controls.read(game)!!.game)
        assertTrue(commands.any { it.startsWith("cmd game set --user 0 --downscale 0.70 ") })
        assertNull(controls.setGameScale(game, 100))
        assertEquals(GameState(GameMode.STANDARD, modes, 100), controls.read(game)!!.game)

        // Частоту кадрів власного режиму задано в системній панелі: повна роздільність її не скасовує.
        gameMode = "custom"
        gameFps = "60"
        assertNull(controls.setGameScale(game, 50))
        assertNull(controls.setGameScale(game, 100))
        assertEquals("custom" to "60", gameMode to gameFps)

        obeys = false
        assertEquals("code 0", controls.setGameMode(game, GameMode.BATTERY))
        assertEquals("code 0", controls.setGameScale(game, 80))
        assertEquals("protected", controls.setGameScale(listOf("com.miui.home"), 80))
    }

    @Test
    fun `older Android does not tell the game mode`() {
        assertNull(AppControls.parseGameModes("Game manager (game) commands:\n  help\n  mode [--user <USER_ID>] [1|2|3|standard|performance|battery] <PACKAGE_NAME>"))
        assertNull(AppControls.parseGameModes("Package x.mail is not of game type, to use the game mode commands"))
        assertNull(AppControls.parseCustomConfig("x.game interventions: \n No intervention found for package x.game"))
    }

    @Test
    fun `apps the phone needs are left alone`() {
        val home = listOf("com.miui.home")
        assertNull(controls.read(home))
        assertEquals("protected", controls.stop(home))
        assertEquals("protected", controls.setBucket(home, StandbyBucket.RARE))
        assertEquals("protected", controls.setDataRestricted(home, true))
        assertTrue(commands.isEmpty())
    }

    @Test
    fun `unknown answers are not taken for a state`() {
        level = "5"
        assertNull(controls.read(listOf("x.game"))!!.bucket)
        assertNull(AppControls.parseUids("Error: unknown list"))
        assertEquals(emptySet<Int>(), AppControls.parseUids("Restrict background blacklisted UIDs: none"))
        assertEquals(setOf(10123, 10200), AppControls.parseUids("Restrict background blacklisted UIDs: 10123 10200 "))
    }
}
