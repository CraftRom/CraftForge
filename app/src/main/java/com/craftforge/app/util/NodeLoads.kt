package com.craftforge.app.util

import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.asContextElement
import kotlinx.coroutines.withContext

/**
 * Прискорює відкриття екранів, які читають ядро через root. Кожне таке читання — окремий запит до оболонки, і на
 * екран їх припадають десятки. Тут відповіді запам'ятовуються, тож екран спершу показує відоме, а потім звіряє все
 * з ядром одним спільним запитом.
 *
 * Діє лише всередині [load] і [preload]. Записи, служба й перевірка після запису завжди звертаються до ядра самі.
 */
internal object NodeLoads {

    /** @param isStale відповіді могли застаріти, тож у загальний кеш вузлів їм не можна. */
    private class Scope(known: Map<String, RootManager.CmdResult>, val isStale: Boolean, val epoch: Int) {
        /** Сюди ж іде прочитане по ходу: різні частини екрана питають про той самий накопичувач і кластери. */
        val known = ConcurrentHashMap(known)
        val asked: MutableSet<String> = ConcurrentHashMap.newKeySet()
    }

    private val current = ThreadLocal<Scope?>()
    private val memory = ConcurrentHashMap<String, RootManager.CmdResult>()

    /** Змінюється з кожним записом: прочитане до нього вже нічого не варте. */
    private val epoch = AtomicInteger()

    val isStale: Boolean get() = current.get()?.isStale == true

    /** Поза завантаженням екрана не робить нічого. */
    fun answer(command: String, live: () -> RootManager.CmdResult): RootManager.CmdResult {
        val scope = current.get() ?: return live()
        scope.asked += command
        // Після запису відповіді цього проходу вже не дійсні, навіть якщо сам він ще триває.
        if (scope.epoch == epoch.get()) scope.known[command]?.let { return it }
        return live().also {
            if (it.code >= 0) scope.known[command] = it
            keep(scope.epoch, command, it)
        }
    }

    /** Від'ємний код означає, що відповіла не команда, а сама оболонка: її могли закрити чи не дочекатися. */
    private fun keep(at: Int, command: String, result: RootManager.CmdResult) {
        if (result.code < 0) return
        memory[command] = result
        // Запис міг статися між перевіркою і збереженням.
        if (at != epoch.get()) memory.remove(command, result)
    }

    fun forget() {
        epoch.incrementAndGet()
        memory.clear()
    }

    private suspend fun <T> within(scope: Scope, action: suspend () -> T): T = withContext(current.asContextElement(scope)) { action() }

    /**
     * Завантажує екран: [action] читає вузли й показує прочитане. Якщо щось відоме заздалегідь, виконується двічі —
     * одразу з пам'яті та ще раз зі свіжими значеннями.
     */
    suspend fun load(action: suspend () -> Unit) {
        val known = memory.toMap()
        var asked: Set<String> = emptySet()
        if (known.isNotEmpty()) {
            val scope = Scope(known, isStale = true, epoch.get())
            within(scope, action)
            asked = scope.asked
        }
        repeat(MAX_PASSES) {
            val at = epoch.get()
            within(Scope(read(asked, at), isStale = false, at), action)
            // Поки читали, щось записали: на екрані могло лишитися попереднє значення.
            if (at == epoch.get()) return
        }
    }

    /**
     * Читає наперед, щоб [load] мав що показати. [commands] — те, що відомо заздалегідь, одним запитом.
     *
     * @return про що питали насправді.
     */
    suspend fun preload(commands: Collection<String>, action: suspend () -> Unit): Set<String> {
        val at = epoch.get()
        val scope = Scope(read(commands, at), isStale = false, at)
        within(scope, action)
        return scope.asked
    }

    private suspend fun read(commands: Collection<String>, at: Int): Map<String, RootManager.CmdResult> {
        if (commands.isEmpty()) return emptyMap()
        return withContext(Dispatchers.IO) { RootManager.execBatch(commands.toList()) }.onEach { (command, result) -> keep(at, command, result) }
    }

    /** Кілька команд в одному запиті. Кожна у власній підоболонці: `exit` в одній не зупиняє решти. */
    internal fun batchScript(commands: List<String>, mark: String): String = commands.withIndex().joinToString("\n") { (index, command) ->
        "( eval ${RootManager.shellQuote(command)} ) 2>/dev/null; printf '\\n%s %s %s\\n' '$mark' $index \$?"
    } + "\ntrue"

    /** Обірвана відповідь не губить прочитаного до неї. */
    internal fun parseBatch(commands: List<String>, mark: String, out: String): Map<String, RootManager.CmdResult> {
        val found = mutableMapOf<String, RootManager.CmdResult>()
        var rest = out
        while (true) {
            val at = rest.indexOf("$mark ").takeIf { it >= 0 } ?: return found
            val line = rest.substring(at).substringBefore('\n')
            val (index, code) = line.removePrefix("$mark ").trim().split(' ').map { it.toIntOrNull() }.takeIf { it.size == 2 } ?: return found
            val command = index?.let(commands::getOrNull)
            if (command != null && code != null) found[command] = RootManager.CmdResult(code, rest.substring(0, at).trim(), "", used = "batch")
            rest = rest.substring(at + line.length)
        }
    }

    fun newMark() = "__CF_B_${UUID.randomUUID()}"

    private const val MAX_PASSES = 3

    /** Без постійної сесії весь запит іде одним аргументом `su -c`, а його довжину ядро обмежує. */
    const val MAX_BATCH_CHARS = 48_000
}
