package com.craftforge.app.ui.screens

import android.Manifest.permission.ACCESS_BACKGROUND_LOCATION
import android.Manifest.permission.ACCESS_FINE_LOCATION
import android.Manifest.permission.CAMERA
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isSelectable
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextReplacement
import com.craftforge.app.ui.theme.DeviceTheme
import com.craftforge.app.ui.theme.infoCardStyles
import com.craftforge.app.util.AccessGroup
import com.craftforge.app.util.AppAccess
import com.craftforge.app.util.DnsChoice
import com.craftforge.app.util.DnsResult
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "uk-w600dp-h1800dp")
class AppAccessScreenTest {

    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    private val maps = AppAccess("x.maps", "Maps", setOf(ACCESS_FINE_LOCATION, ACCESS_BACKGROUND_LOCATION), isProtected = false)
    private val camera = AppAccess("x.camera", "Shots", setOf(CAMERA), isProtected = true)

    @Test
    fun `background location is taken away separately`() {
        val calls = mutableListOf<Triple<String, AccessGroup, Boolean>>()
        compose.setContent { DeviceTheme { AppGrants(listOf(maps, camera), true, false, infoCardStyles(), {}) { app, group, background -> calls += Triple(app.packageName, group, background) } } }
        compose.onNodeWithText("Maps").assertDoesNotExist()
        compose.onNodeWithText("Shots").performClick()
        compose.onNodeWithText("Забрати доступ").assertDoesNotExist()
        compose.onNodeWithText("Закрити").performClick()
        compose.onNodeWithText("Розташування · 1").performClick()
        compose.onNodeWithText("Maps").performClick()
        compose.onNodeWithText("Забрати лише у фоні").performClick()
        assertEquals(listOf(Triple("x.maps", AccessGroup.LOCATION, true)), calls)
    }

    @Test
    fun `dns choice is shown and a wrong name cannot be applied`() {
        val chosen = mutableListOf<DnsChoice>()
        compose.setContent {
            DeviceTheme {
                Column(Modifier.verticalScroll(rememberScrollState())) {
                    PrivateDnsCards(DnsChoice(DnsChoice.Mode.HOST, "dns.quad9.net"), null, DnsResult.NO_ANSWER) { chosen += it }
                }
            }
        }
        compose.onNode(isSelectable() and hasText("Quad9")).assertIsSelected()
        compose.onNodeWithText("Сервер не відповідає", substring = true).assertExists()
        compose.onNodeWithText("Автоматично").performClick()
        val apply = compose.onNodeWithText("Перевірити й увімкнути")
        compose.onNode(hasSetTextAction()).performScrollTo().performTextReplacement("1.1.1.1")
        apply.assertIsNotEnabled()
        compose.onNode(hasSetTextAction()).performTextReplacement("me.dns.nextdns.io")
        apply.performScrollTo().assertIsEnabled().performClick()
        assertTrue(chosen == listOf(DnsChoice(DnsChoice.Mode.AUTO), DnsChoice(DnsChoice.Mode.HOST, "me.dns.nextdns.io")))
    }
}
