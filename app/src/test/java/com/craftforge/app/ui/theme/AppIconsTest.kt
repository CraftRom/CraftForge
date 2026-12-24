package com.craftforge.app.ui.theme

import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.VectorPath
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class AppIconsTest {

    private val icons = AppIcons::class.java.declaredMethods
        .filter { it.returnType == ImageVector::class.java && it.parameterCount == 0 }.map { it.invoke(AppIcons) as ImageVector }

    @Test
    fun `icons are unique and share one stroke`() {
        assertTrue("${icons.size}", icons.size > 40)
        val paths = icons.map { icon -> icon.root.single() as VectorPath }
        paths.forEach {
            assertEquals(2f, it.strokeLineWidth)
            assertEquals(StrokeCap.Round, it.strokeLineCap)
            assertEquals(null, it.fill)
        }
        assertEquals(icons.size, paths.map { it.pathData }.distinct().size)
    }
}
