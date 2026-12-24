package com.craftforge.app.util

/**
 * Захист від бутлупу для змін, які переживають перезавантаження. Застосунок запускається надто пізно, тож
 * стежить скрипт, який Magisk, KernelSU чи APatch виконують на початку кожного завантаження. Якщо система не
 * піднялася або її процеси весь час падають, він повертає початкові значення й перезавантажує телефон. Після
 * першого вдалого завантаження скрипт видаляє себе.
 */
class BootRescue(private val folder: String = "/data/adb") {

    private val path = "$folder/service.d/craftforge-rescue.sh"
    private val counter = "$folder/craftforge-boots"

    fun install(restore: List<String>): RootManager.CmdResult = RootManager.execRoot(
        "[ -d $folder ] && mkdir -p $folder/service.d && rm -f $counter && " +
            "printf %s ${RootManager.shellQuote(script(restore))} > $path && chmod 755 $path"
    )

    fun remove(): RootManager.CmdResult = RootManager.execRoot("rm -f $path $counter")

    /** Усе у функції: оболонка має прочитати скрипт повністю, перш ніж він видалить сам себе. */
    internal fun script(restore: List<String>, tickSec: Int = 5): String = """
        |#!/system/bin/sh
        |finish() { rm -f $counter $path; sync; }
        |undo() {
        |${restore.joinToString("\n")}
        |finish
        |reboot
        |}
        |pids() { echo "${'$'}(pidof system_server) ${'$'}(pidof com.android.systemui)"; }
        |main() {
        |  boots=${'$'}(cat $counter 2>/dev/null || echo 0)
        |  [ "${'$'}boots" -ge $MAX_BOOTS ] && { undo; return; }
        |  echo ${'$'}((boots+1)) > $counter; sync
        |  i=0
        |  while [ "${'$'}(getprop sys.boot_completed)" != 1 ]; do
        |    i=${'$'}((i+1)); [ ${'$'}i -gt $BOOT_TICKS ] && { undo; return; }
        |    sleep $tickSec
        |  done
        |  sleep $tickSec; i=0; crashes=0; last=${'$'}(pids)
        |  while [ ${'$'}i -lt $WATCH_TICKS ]; do
        |    sleep $tickSec; i=${'$'}((i+1)); now=${'$'}(pids)
        |    [ "${'$'}now" = "${'$'}last" ] || crashes=${'$'}((crashes+1))
        |    last=${'$'}now
        |  done
        |  if [ ${'$'}crashes -ge $MAX_CRASHES ]; then undo; else finish; fi
        |}
        |main
        |exit 0
        |""".trimMargin()

    private companion object {
        const val MAX_BOOTS = 2

        /** П'ять хвилин: після оновлення система завантажується довго. */
        const val BOOT_TICKS = 60
        const val WATCH_TICKS = 24
        const val MAX_CRASHES = 3
    }
}
