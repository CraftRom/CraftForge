package com.craftforge.app.shell

import com.craftforge.app.util.RootManager

/** Хто виконує команди. Порядок важливий: наступний рівень може все, що й попередній. */
enum class PrivilegeLevel { NONE, SHELL, ROOT }

/**
 * Дії, для яких вистачає прав shell: пакети, дозволи, системні налаштування. Вузли ядра сюди не
 * належать, їх змінює лише [RootManager].
 */
object Privileged {

    /** Викликати поза головним потоком. */
    fun level(): PrivilegeLevel = when {
        RootManager.hasRoot() -> PrivilegeLevel.ROOT
        ShizukuAccess.state.value != ShizukuState.READY -> PrivilegeLevel.NONE
        ShizukuAccess.uid == 0 -> PrivilegeLevel.ROOT
        else -> PrivilegeLevel.SHELL
    }

    fun exec(command: String, timeoutSec: Long = 30): RootManager.CmdResult =
        if (RootManager.hasRoot()) RootManager.execRoot(command, timeoutSec) else ShizukuAccess.exec(command, timeoutSec)
}
