package com.craftforge.app.util

import android.annotation.SuppressLint
import java.lang.reflect.Method

/** Системні властивості (`getprop`): публічного API немає, але читання через рефлексію дозволене. */
object SystemProps {
    @get:SuppressLint("PrivateApi")
    private val getter: Method? by lazy {
        runCatching {
            Class.forName("android.os.SystemProperties").getMethod("get", String::class.java, String::class.java)
        }.getOrNull()
    }

    fun get(key: String): String =
        runCatching { getter?.invoke(null, key, "") as? String }.getOrNull().orEmpty().trim()
}
