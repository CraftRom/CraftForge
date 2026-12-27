package com.craftforge.app.util

import android.annotation.SuppressLint
import android.content.BroadcastReceiver
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.content.IntentFilter
import java.util.concurrent.ConcurrentLinkedQueue
import org.robolectric.RuntimeEnvironment

/** Рахує звернення до системи: "battery" та назви служб. */
class CountingContext : ContextWrapper(RuntimeEnvironment.getApplication()) {
    val calls = ConcurrentLinkedQueue<String>()
    fun count(name: String) = calls.count { it == name }
    override fun getApplicationContext(): Context = this
    override fun getSystemService(name: String): Any? = super.getSystemService(name).also { calls += name }

    @SuppressLint("UnspecifiedRegisterReceiverFlag")
    override fun registerReceiver(receiver: BroadcastReceiver?, filter: IntentFilter?): Intent? {
        calls += "battery"
        return super.registerReceiver(receiver, filter)
    }
}
