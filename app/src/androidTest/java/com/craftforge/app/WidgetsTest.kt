package com.craftforge.app

import android.appwidget.AppWidgetHost
import android.appwidget.AppWidgetHostView
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProviderInfo
import android.content.Context
import android.view.View
import android.widget.RemoteViews
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/** Вигляд віджета малює чужий процес: недозволений елемент макета видно лише там. */
@RunWith(AndroidJUnit4::class)
class WidgetsTest {

    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val app = instrumentation.targetContext
    private val manager = AppWidgetManager.getInstance(app)
    private val host = Host(app)

    private class Host(context: Context) : AppWidgetHost(context, 1) {
        override fun onCreateView(context: Context, id: Int, info: AppWidgetProviderInfo?): AppWidgetHostView = Frame(context)
    }

    private class Frame(context: Context) : AppWidgetHostView(context) {
        @Volatile var isFilled = false
        @Volatile var isBroken = false

        override fun updateAppWidget(views: RemoteViews?) {
            super.updateAppWidget(views)
            if (views != null) isFilled = true
        }

        override fun getErrorView(): View {
            isBroken = true
            return super.getErrorView()
        }
    }

    @After
    fun tearDown() {
        instrumentation.runOnMainSync { host.stopListening() }
        host.deleteHost()
        shell("appwidget revokebind --package ${app.packageName} --user 0")
    }

    @Test
    fun everyWidgetIsDrawn() {
        shell("appwidget grantbind --package ${app.packageName} --user 0")
        val providers = manager.getInstalledProvidersForPackage(app.packageName, null)
        assertEquals(6, providers.size)
        instrumentation.runOnMainSync { host.startListening() }

        val frames = providers.associate { info ->
            val id = host.allocateAppWidgetId()
            assertTrue("${info.provider} is not bound", manager.bindAppWidgetIdIfAllowed(id, info.provider))
            lateinit var frame: Frame
            instrumentation.runOnMainSync { frame = host.createView(app, id, info) as Frame }
            info.provider.shortClassName to frame
        }
        await { frames.values.all { it.isFilled } }
        assertEquals("Widgets without content", emptySet<String>(), frames.filterValues { !it.isFilled }.keys)
        assertEquals("Widgets the launcher cannot draw", emptySet<String>(), frames.filterValues { it.isBroken }.keys)
    }
}
