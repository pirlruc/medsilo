package com.pirlruc.medsilo.domain.lab

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertSame
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class OcrTextCapTest {
    private val limit = OcrText.MAX_STORED_BYTES

    private fun bytes(text: String): Int = text.toByteArray(Charsets.UTF_8).size

    @Test
    fun theLimitIs64KiBOfUtf8() {
        assertEquals(65_536, limit)
    }

    @Test
    fun aShortTextIsReturnedAsIs() {
        val text = "Glicose 95 mg/dL\nCreatinina 0,9"
        assertSame(text, OcrText.capForStorage(text))
        assertEquals("", OcrText.capForStorage(""))
    }

    @Test
    fun aTextExactlyAtTheLimitIsKept() {
        val text = "a".repeat(limit)
        assertEquals(text, OcrText.capForStorage(text))
        assertEquals(limit, bytes(OcrText.capForStorage(text + "b")))
    }

    @Test
    fun theCutIsOnTheLastLineBreakThatFits() {
        val line = "x".repeat(99) + "\n"
        val text = line.repeat(1_000)
        val capped = OcrText.capForStorage(text)
        assertTrue(bytes(capped) <= limit)
        assertFalse(capped.endsWith("\n"))
        assertTrue(capped.split('\n').all { it.length == 99 })
        assertEquals(655, capped.split('\n').size)
    }

    @Test
    fun multiByteCharactersAreCountedInBytes() {
        val text = "é".repeat(limit)
        val capped = OcrText.capForStorage(text)
        assertEquals(limit, bytes(capped))
        assertEquals(limit / 2, capped.length)
        val three = OcrText.capForStorage("€".repeat(limit))
        assertEquals(limit / 3, three.length)
        assertTrue(bytes(three) <= limit)
    }

    @Test
    fun anAstralCharacterIsNeverSplit() {
        val text = "a" + "😀".repeat(limit)
        val capped = OcrText.capForStorage(text)
        assertTrue(bytes(capped) <= limit)
        assertEquals(1 + (limit - 1) / 4, capped.codePointCount(0, capped.length))
        assertFalse(Character.isHighSurrogate(capped.last()))
        assertEquals(capped.length, capped.codePointCount(0, capped.length) + capped.count { Character.isHighSurrogate(it) })
    }

    @Test
    fun aLoneSurrogateDoesNotBreakTheCount() {
        val capped = OcrText.capForStorage("\uD83D" + "a".repeat(limit))
        assertTrue(bytes(capped) <= limit)
    }

    @Test
    fun cappingIsIdempotent() {
        val inputs = listOf(
            "a\n".repeat(limit),
            "é\n".repeat(limit),
            "😀".repeat(limit),
            "no break ".repeat(limit),
        )
        for (text in inputs) {
            val once = OcrText.capForStorage(text)
            assertEquals(once, OcrText.capForStorage(once))
            assertTrue(bytes(once) <= limit)
        }
    }
}
