package com.craftforge.app.util

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PrivateDnsTest {

    private val system = mutableMapOf<String, String>()
    private val written = mutableListOf<String>()
    private var isSaved = true
    private var answers = true

    private val dns = PrivateDns({ command ->
        val out = command.split("; ").mapNotNull { part ->
            val words = part.split(' ')
            if (words[1] == "get") return@mapNotNull system[words[3]] ?: "null"
            written += words[3]
            if (isSaved) system[words[3]] = words[4].trim('\'')
            null
        }
        RootManager.CmdResult(0, out.joinToString("\n"), "")
    }) { answers }

    private fun host(name: String) = DnsChoice(DnsChoice.Mode.HOST, name)

    @Test
    fun `server is written before the mode and everything can be undone`() {
        assertEquals(DnsChoice(DnsChoice.Mode.AUTO), dns.read())
        assertEquals(DnsResult.DONE, dns.set(host("dns.google")))
        assertEquals(listOf("private_dns_specifier", "private_dns_mode"), written)
        assertEquals(host("dns.google"), dns.read())
        assertEquals(DnsResult.DONE, dns.set(DnsChoice(DnsChoice.Mode.OFF)))
        assertEquals("off", system["private_dns_mode"])
        assertEquals(DnsResult.DONE, dns.set(DnsChoice(DnsChoice.Mode.AUTO)))
    }

    @Test
    fun `server that does not answer never reaches the system`() {
        answers = false
        assertEquals(DnsResult.NO_ANSWER, dns.set(host("dns.google")))
        assertEquals(DnsResult.BAD_ADDRESS, dns.set(host("1.1.1.1")))
        assertEquals(DnsResult.BAD_ADDRESS, dns.set(DnsChoice(DnsChoice.Mode.HOST)))
        assertTrue(written.isEmpty())
        assertEquals("the way back needs no server", DnsResult.DONE, dns.set(DnsChoice(DnsChoice.Mode.AUTO)))
    }

    @Test
    fun `refusal of the system is noticed`() {
        isSaved = false
        assertEquals(DnsResult.REFUSED, dns.set(host("dns.google")))
        assertNull(PrivateDns({ RootManager.CmdResult(-1, "", "no_shizuku") }) { true }.read())
    }

    @Test
    fun `empty server left by the system does not hide the mode`() {
        system["private_dns_mode"] = "off"
        system["private_dns_specifier"] = ""
        assertEquals(DnsChoice(DnsChoice.Mode.OFF), dns.read())
        assertEquals(DnsResult.DONE, dns.set(DnsChoice(DnsChoice.Mode.AUTO)))
    }

    @Test
    fun `mode is left alone when the server was not saved`() {
        val commands = mutableListOf<String>()
        val refusing = PrivateDns({ commands += it; RootManager.CmdResult(255, "", "denied") }) { true }
        assertEquals(DnsResult.REFUSED, refusing.set(host("dns.google")))
        assertTrue(commands.none { "private_dns_mode" in it })
    }

    @Test
    fun `empty values are matched to their keys`() {
        val values = mapOf("system a" to "", "system b" to "60", "system c" to "null")
        val exec = { command: String ->
            RootManager.CmdResult(0, command.split("; ").joinToString("\n") { values.getValue(it.removePrefix("settings get ")) }.trim(), "")
        }
        assertEquals(listOf(null, "60", null), readSettings(values.keys.toList(), exec))
        assertNull(readSettings(listOf("system a")) { RootManager.CmdResult(-1, "", "no_shizuku") })
    }

    @Test
    fun `only server names are accepted`() {
        assertEquals("abc123.dns.nextdns.io", PrivateDns.clean(" TLS://abc123.dns.NextDNS.io "))
        DnsServer.entries.forEach { assertEquals(it.host, PrivateDns.clean(it.host)) }
        listOf("", "1.1.1.1", "https://dns.google/dns-query", "localhost", "-a.com", "a b.com", "a..com", "x'; reboot.com", "${"a".repeat(64)}.com")
            .forEach { assertNull(it, PrivateDns.clean(it)) }
    }
}
