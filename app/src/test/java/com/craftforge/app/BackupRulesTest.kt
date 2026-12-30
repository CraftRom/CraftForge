package com.craftforge.app

import org.junit.Assert.assertEquals
import org.junit.Test
import org.w3c.dom.Element
import java.io.File
import javax.xml.parsers.DocumentBuilderFactory

/** Винятки перелічено вручну, тож нове сховище легко забути, і стан одного телефона потрапив би на інший. */
class BackupRulesTest {

    /** Вигляд і автоматична перевірка оновлень від пристрою не залежать. */
    private val portable = setOf("Appearance.xml", "Updates.xml")

    private val code = File("src/main/java").walk().filter { it.extension == "kt" }.map { it.readText() }.joinToString("\n")

    private fun excluded(section: String, domain: String): Set<String> {
        val rules = DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(File("src/main/res/xml/data_extraction_rules.xml"))
        val nodes = (rules.getElementsByTagName(section).item(0) as Element).getElementsByTagName("exclude")
        return (0 until nodes.length).map { nodes.item(it) as Element }.filter { it.getAttribute("domain") == domain }.map { it.getAttribute("path") }.toSet()
    }

    @Test
    fun `state of this phone never reaches another one`() {
        val prefs = Regex("getSharedPreferences\\(\"(\\w+)\"").findAll(code).map { "${it.groupValues[1]}.xml" }.toSet() + "TweaksPrefs.xml"
        val files = Regex("filesDir, \"([^\"]+)\"\\)").findAll(code).map { it.groupValues[1] }.toSet() + setOf("charge-limit", "charge-threshold")
        for (section in listOf("cloud-backup", "device-transfer")) {
            assertEquals(section, prefs - portable, excluded(section, "sharedpref"))
            assertEquals(section, files, excluded(section, "file"))
        }
    }
}
