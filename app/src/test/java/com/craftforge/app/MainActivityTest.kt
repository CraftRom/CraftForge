package com.craftforge.app

import android.Manifest
import android.app.Activity
import android.content.Intent
import android.content.pm.PackageManager
import androidx.activity.result.contract.ActivityResultContracts.RequestMultiplePermissions
import com.craftforge.app.util.RootManager
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.android.controller.ActivityController
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class MainActivityTest {

    private var screen: ActivityController<MainActivity>? = null

    @Before
    fun setUp() = RootManager.resetForTests(emptyList())

    /** Незакритий екран щосекунди опитував би пристрій і далі, і його команди потрапляли б у підставну оболонку інших тестів. */
    @After
    fun tearDown() {
        screen?.close()
        RootManager.resetForTests(emptyList())
    }

    private fun open(): MainActivity = Robolectric.buildActivity(MainActivity::class.java).also { screen = it }.setup().get()

    private fun awaitRootCheck(): Boolean? {
        val end = System.nanoTime() + 5_000_000_000
        while (RootManager.rootState == null && System.nanoTime() < end) Thread.sleep(20)
        return RootManager.rootState
    }

    @Test
    fun `root is asked for only after the notification request is answered`() {
        val activity = open()
        Thread.sleep(500)
        assertNull("Вікно root-менеджера сховалося б за запитом системи", RootManager.rootState)

        val request = shadowOf(activity).lastRequestedPermission
        val answer = Intent()
            .putExtra(RequestMultiplePermissions.EXTRA_PERMISSIONS, request.requestedPermissions)
            .putExtra(RequestMultiplePermissions.EXTRA_PERMISSION_GRANT_RESULTS, intArrayOf(PackageManager.PERMISSION_DENIED))
        activity.activityResultRegistry.dispatchResult(request.requestCode, Activity.RESULT_OK, answer)
        assertEquals(false, awaitRootCheck())
    }

    @Test
    fun `root is asked for at once when notifications are allowed`() {
        shadowOf(RuntimeEnvironment.getApplication()).grantPermissions(Manifest.permission.POST_NOTIFICATIONS)
        open()
        assertEquals(false, awaitRootCheck())
    }
}
