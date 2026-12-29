package com.craftforge.app.shell

import com.craftforge.app.util.RootManager

/** Хто виконує команди. Порядок важливий: наступний рівень може все, що й попередній. */
enum class PrivilegeLevel { NONE, SHELL, ROOT }

/**
 * Дії, для яких вистачає прав shell: пакети, дозволи, системні налаштування. Вузли ядра сюди не
 * належать, їх змінює лише [RootManager].
 */
object Privileged {

    /**
     * Де root уже відмовив, а Shizuku готова, su перед кожною командою не запускаємо: це десяток зайвих процесів,
     * а менеджер міг би ще й питати щоразу. Знову root перевіряють запуск застосунку та екрани, яким він потрібен.
     */
    private fun hasRoot(): Boolean =
        if (RootManager.rootState == false && ShizukuAccess.state.value == ShizukuState.READY) false else RootManager.hasRoot()

    /** Викликати поза головним потоком. */
    fun level(): PrivilegeLevel = when {
        hasRoot() -> PrivilegeLevel.ROOT
        ShizukuAccess.state.value != ShizukuState.READY -> PrivilegeLevel.NONE
        ShizukuAccess.uid == 0 -> PrivilegeLevel.ROOT
        else -> PrivilegeLevel.SHELL
    }

    fun exec(command: String, timeoutSec: Long = 30): RootManager.CmdResult =
        if (hasRoot()) RootManager.execRoot(command, timeoutSec) else ShizukuAccess.exec(command, timeoutSec)

    /**
     * Для того, що триває довше за кілька секунд. Спільна сесія root виконує команди по черзі, тож профілі, твіки
     * й показники ядра чекали б, доки ця завершиться.
     */
    fun execLong(command: String, timeoutSec: Long): RootManager.CmdResult =
        if (hasRoot()) RootManager.execRootIsolated(command, timeoutSec) else ShizukuAccess.exec(command, timeoutSec)
}
