package com.craftforge.app.util

import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class NodeLoadsTest {

    @get:Rule
    val tmp = TemporaryFolder()

    /** Застосунок вузлів сам не бачить, тож кожен запит іде до root, як на більшості телефонів. */
    @Before
    fun setUp() {
        NodeLoads.forget()
        RootManager.resetForTests(listOf(createFakeSu(tmp.root)), readsDirectly = false)
        // Знайдений su сам скидає все прочитане до нього.
        RootManager.hasRoot()
    }

    @After
    fun tearDown() {
        NodeLoads.forget()
        RootManager.resetForTests(emptyList())
    }

    private fun node(name: String, value: String) = File(tmp.root, name).apply { writeText(value) }

    private fun read(file: File) = RootManager.readNode(file.path, forceRefresh = true)

    private fun load(shown: MutableList<String?>, vararg nodes: File) = runBlocking {
        NodeLoads.load { shown += withContext(Dispatchers.IO) { nodes.joinToString(" ") { "${read(it)}" } } }
    }

    @Test
    fun `screen shows what was read ahead and then what is in the kernel`() {
        val first = node("a", "1")
        val second = node("b", "2")
        runBlocking { NodeLoads.preload(emptyList()) { withContext(Dispatchers.IO) { read(first); read(second) } } }
        second.writeText("3")
        val shown = mutableListOf<String?>()
        load(shown, first, second)
        assertEquals(listOf("1 2", "1 3"), shown)
        // І пам'ять тепер свіжа.
        load(shown, first, second)
        assertEquals("1 3", shown[2])
    }

    @Test
    fun `screen that was not read ahead is loaded once`() {
        val shown = mutableListOf<String?>()
        load(shown, node("a", "1"))
        assertEquals(listOf("1"), shown)
    }

    @Test
    fun `nothing stale is shown after a write`() {
        val node = node("a", "1")
        runBlocking { NodeLoads.preload(emptyList()) { read(node) } }
        assertTrue(RootManager.writeNode(node.path, "5").ok)
        val shown = mutableListOf<String?>()
        load(shown, node)
        assertEquals(listOf("5"), shown)
    }

    @Test
    fun `one pass asks the same only once, unless something was written`() {
        val node = node("a", "1")
        val shown = mutableListOf<String?>()
        runBlocking {
            NodeLoads.preload(emptyList()) {
                shown += read(node)
                node.writeText("2")
                shown += read(node)
                RootManager.writeNode(node.path, "3")
                shown += read(node)
            }
        }
        assertEquals(listOf("1", "1", "3"), shown)
    }

    @Test
    fun `write during loading repeats it`() {
        val node = node("a", "1")
        val shown = mutableListOf<String?>()
        runBlocking {
            NodeLoads.load {
                shown += read(node)
                if (shown.size == 1) runBlocking(Dispatchers.IO) { RootManager.writeNode(node.path, "7") }
            }
        }
        assertEquals(listOf("1", "7"), shown)
    }

    /** Інакше наступне звичайне читання прийняло б застаріле за щойно прочитане. */
    @Test
    fun `remembered values do not reach the common cache`() {
        val node = node("a", "1")
        runBlocking { NodeLoads.preload(emptyList()) { read(node) } }
        node.writeText("2")
        val plain = mutableListOf<String?>()
        runBlocking {
            NodeLoads.load {
                read(node)
                if (plain.isEmpty()) plain += Thread { plain += RootManager.readNode(node.path) }.run { start(); join(); "done" }
            }
        }
        assertEquals("2", RootManager.readNode(node.path))
    }

    @Test
    fun `outside of a screen the kernel is always asked`() {
        val node = node("a", "1")
        runBlocking { NodeLoads.preload(emptyList()) { read(node) } }
        node.writeText("2")
        assertEquals("2", read(node))
    }

    @Test
    fun `one request answers for dozens of nodes`() {
        val nodes = (1..40).map { node("n$it", "$it") }
        val commands = nodes.flatMap { RootManager.nodeCommands(it.path) }
        val answers = RootManager.execBatch(commands)
        assertEquals(commands.toSet(), answers.keys)
        assertEquals((1..40).map { listOf("1", "1", "$it") }, nodes.map { node -> RootManager.nodeCommands(node.path).map { answers.getValue(it).out } })
    }

    @Test
    fun `batch keeps every answer apart`() {
        val commands = listOf("echo a; echo b", "exit 3", "printf ''", "cat '/no such'", "echo \"it's\"", "echo last")
        val answers = RootManager.execBatch(commands)
        assertEquals(commands.toSet(), answers.keys)
        assertEquals(listOf("a\nb", "", "", "", "it's", "last"), commands.map { answers.getValue(it).out })
        assertEquals(listOf(0, 3, 0, 1, 0, 0), commands.map { answers.getValue(it).code })
    }

    @Test
    fun `interrupted answer keeps what came before`() {
        val answers = NodeLoads.parseBatch(listOf("x", "y"), "M", "1\n\nM 0 0\n2\n")
        assertEquals(mapOf("x" to "1"), answers.mapValues { it.value.out })
        assertTrue(NodeLoads.parseBatch(listOf("x"), "M", "").isEmpty())
    }

    @Test
    fun `long batch is split`() {
        val commands = (1..30).map { "echo $it ${"x".repeat(5_000)}" }
        assertEquals(commands.toSet(), RootManager.execBatch(commands).keys)
    }
}
