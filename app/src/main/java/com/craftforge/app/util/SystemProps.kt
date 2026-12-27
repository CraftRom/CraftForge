package com.craftforge.app.util

import android.annotation.SuppressLint
import com.craftforge.app.data.DeviceFacts
import com.craftforge.app.shell.ShizukuAccess
import com.craftforge.app.shell.ShizukuState
import java.lang.reflect.Method
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** Системні властивості (`getprop`): публічного API немає, але читання через рефлексію дозволене. */
object SystemProps {
    @get:SuppressLint("PrivateApi")
    private val getter: Method? by lazy {
        runCatching {
            Class.forName("android.os.SystemProperties").getMethod("get", String::class.java, String::class.java)
        }.getOrNull()
    }

    private val _hidden = MutableStateFlow<Map<String, String>>(emptyMap())

    /** Мітки прошивки, яких SELinux не показує застосункам: так буває на LineageOS. */
    val hidden: StateFlow<Map<String, String>> = _hidden.asStateFlow()

    fun get(key: String): String = own(key).ifEmpty { _hidden.value[key].orEmpty() }

    private fun own(key: String): String =
        runCatching { getter?.invoke(null, key, "") as? String }.getOrNull().orEmpty().trim()

    /** Дочитує сховані мітки, якщо права вже надано; сам прав не просить. Викликати поза головним потоком. */
    fun loadHidden() {
        if (_hidden.value.isNotEmpty() || DeviceFacts.detectRom(::get) != null) return
        val command = DeviceFacts.CUSTOM_ROM_PROPS.joinToString("; ") { "echo \"$it=\$(getprop $it)\"" }
        val result = when {
            RootManager.rootState == true -> RootManager.execRoot(command)
            ShizukuAccess.state.value == ShizukuState.READY -> ShizukuAccess.exec(command)
            else -> return
        }
        _hidden.value = result.out.lineSequence().map { it.substringBefore('=') to it.substringAfter('=', "").trim() }
            .filter { (key, value) -> key in DeviceFacts.CUSTOM_ROM_PROPS && value.isNotEmpty() }.toMap()
    }

    internal fun resetForTests() {
        _hidden.value = emptyMap()
    }
}
