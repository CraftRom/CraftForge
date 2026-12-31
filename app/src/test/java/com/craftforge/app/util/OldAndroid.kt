package com.craftforge.app.util

import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf

/** До Android 13 закриті приймачі захищає власний дозвіл застосунку. Телефон надає його під час встановлення, а Robolectric — ні. */
fun grantReceiverPermission() = RuntimeEnvironment.getApplication().let {
    shadowOf(it).grantPermissions("${it.packageName}.DYNAMIC_RECEIVER_NOT_EXPORTED_PERMISSION")
}
