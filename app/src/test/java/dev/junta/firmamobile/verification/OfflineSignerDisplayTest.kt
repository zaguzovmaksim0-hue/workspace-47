package dev.junta.firmamobile.verification

import kotlin.random.Random
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class OfflineSignerDisplayTest {
    @Test
    fun namesStayReadableWithoutSplittingUnicodeOrJoiningLines() {
        assertEquals("CN=María José", offlineDisplayText("CN=María\r\nJosé"))
        assertEquals("CN=王𠮷", offlineDisplayText("CN=王𠮷"))
        assertEquals("AB CD", offlineDisplayText("AB\u202e\u200b\u2029CD"))
        assertEquals("x".repeat(255), offlineDisplayText("x".repeat(255) + "𠮷"))
    }

    @Test
    fun seededNamesAreBoundedSingleLineAndIdempotent() {
        val random = Random(47_728)
        val fragments = listOf(
            "Ana", "Ó", "王", "𠮷", " ", "\r", "\n", "\t", "\u0000", "\u200e", "\u200f",
            "\u200b", "\u2028", "\u2029", "\u202a", "\u202e", "\u2068", "\u2069", "\uD800", "\uDC00",
        )
        val forbidden = setOf(
            Character.CONTROL.toInt(), Character.FORMAT.toInt(), Character.SURROGATE.toInt(),
            Character.LINE_SEPARATOR.toInt(), Character.PARAGRAPH_SEPARATOR.toInt(),
        )
        repeat(512) {
            val name = buildString { repeat(random.nextInt(600)) { append(fragments.random(random)) } }
            val label = offlineDisplayText(name)
            assertTrue(label.length <= 256)
            assertTrue(label.codePoints().noneMatch { Character.getType(it) in forbidden })
            assertEquals(label, offlineDisplayText(label))
        }
    }
}
