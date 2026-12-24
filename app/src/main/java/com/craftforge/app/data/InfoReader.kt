package com.craftforge.app.data

import android.content.Context
import androidx.annotation.StringRes
import com.craftforge.app.R
import com.craftforge.app.util.RootManager
import com.craftforge.app.util.SystemProps
import java.io.File

/** Спільне для всіх частин, що збирають дані про пристрій. */
abstract class InfoReader(context: Context) {
    protected val appContext: Context = context.applicationContext
    protected val unknown: String = appContext.getString(R.string.common_unknown)

    protected fun str(@StringRes id: Int, vararg args: Any): String = appContext.getString(id, *args)

    protected fun String?.orUnknown(fallback: String = unknown): String =
        this?.trim()?.takeIf(String::isNotEmpty) ?: fallback

    protected fun prop(key: String, def: String = ""): String = SystemProps.get(key).ifEmpty { def }

    protected fun readFirstLine(path: String): String? = runCatching {
        File(path).takeIf { it.exists() && it.canRead() }?.bufferedReader()?.use { reader ->
            reader.readLine()?.trim()?.takeIf(String::isNotEmpty)
        }
    }.getOrNull()

    /** Перший вузол, що має значення; через root, якщо SELinux не дає прочитати напряму. */
    protected fun readFirstNode(paths: List<String>, isRooted: Boolean): String? =
        paths.firstNotNullOfOrNull(::readFirstLine)
            ?: if (isRooted) RootManager.readNodes(paths).let { values -> paths.firstNotNullOfOrNull(values::get) } else null
}
