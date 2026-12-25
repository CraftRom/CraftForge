package com.craftforge.app.util

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class MediaTekOppTest {
    @Test
    fun `rows keep their driver indices across gaps and malformed entries`() {
        val raw = "[ 3] Freq = 500000, volt: 7\n[01] freq: unknown\n[00] freq: 950000, volt: 9"
        assertEquals(mapOf(3 to 500000L, 0 to 950000L), MediaTekOpp.parse(raw))
    }

    @Test
    fun `ambiguous indices do not expose frequency controls`() {
        assertTrue(MediaTekOpp.parse("[0] freq: 900000\n[00] freq: 400000").isEmpty())
        assertTrue(MediaTekOpp.parse("[1] freq: 0").isEmpty())
    }
}
