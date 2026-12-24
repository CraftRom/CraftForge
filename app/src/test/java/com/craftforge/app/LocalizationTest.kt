package com.craftforge.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.w3c.dom.Element
import java.io.File
import javax.xml.parsers.DocumentBuilderFactory

class LocalizationTest {

    private val base = strings("values")
    private val ukrainian = strings("values-uk")

    @Test
    fun `placeholders match in every language`() {
        val placeholder = Regex("%\\d+\\$[.\\d]*[a-z]")
        ukrainian.forEach { (key, text) ->
            assertEquals(key, placeholder.findAll(base.getValue(key)).map { it.value }.sorted().toList(),
                placeholder.findAll(text).map { it.value }.sorted().toList())
        }
    }

    /** Значення для ядра береться з підпису до дужки, тож переклад не має його змінювати. */
    @Test
    fun `translated options keep the kernel value`() {
        val options = base.filterValues { Regex("[\\d ]+ \\(.+\\)").matches(it) }
        assertTrue(options.size > 20)
        options.forEach { (key, text) ->
            assertEquals(key, text.substringBefore(" ("), ukrainian.getValue(key).substringBefore(" ("))
        }
    }

    private fun strings(folder: String): Map<String, String> {
        val nodes = DocumentBuilderFactory.newInstance().newDocumentBuilder()
            .parse(File("src/main/res/$folder/strings.xml")).getElementsByTagName("string")
        return (0 until nodes.length).map { nodes.item(it) as Element }.associate { it.getAttribute("name") to it.textContent }
    }
}
