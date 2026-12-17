package com.pirlruc.medsilo.domain.export.ics

import io.kotest.property.Arb
import io.kotest.property.arbitrary.Codepoint
import io.kotest.property.arbitrary.arabic
import io.kotest.property.arbitrary.ascii
import io.kotest.property.arbitrary.choice
import io.kotest.property.arbitrary.egyptianHieroglyphs
import io.kotest.property.arbitrary.int
import io.kotest.property.arbitrary.printableAscii
import io.kotest.property.arbitrary.string
import io.kotest.property.checkAll
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class IcsTextTest {
    private fun strings(): Arb<String> = Arb.choice(
        Arb.string(0, 400, Codepoint.printableAscii()),
        Arb.string(0, 400, Codepoint.ascii()),
        Arb.string(0, 200, Codepoint.arabic()),
        Arb.string(0, 120, Codepoint.egyptianHieroglyphs()),
    )

    @Test
    fun escapeHandlesTheFiveSpecialsAndDropsControls() {
        assertEquals("a\\\\b\\;c\\,d\\ne\\nf\\ng", IcsText.escape("a\\b;c,d\ne\r\nf\rg"))
        assertEquals("ab", IcsText.escape("a\u0000\u0007\tb\u007F"))
        assertEquals("", IcsText.escape(""))
        assertEquals("ç😀", IcsText.escape("ç😀"))
    }

    @Test
    fun anUnpairedSurrogateBecomesTheReplacementCharacterSoTheOutputIsValidUtf8() {
        assertEquals("a�b�", IcsText.escape("a\uD800b\uDC00"))
        IcsUnfolder.decode(IcsText.fold("X:" + IcsText.escape("a\uD800b")).toByteArray(Charsets.UTF_8))
    }

    @Test
    fun foldKeepsAShortLineWholeAndEndsItWithCrlf() {
        assertEquals("SUMMARY:Appointment\r\n", IcsText.fold("SUMMARY:Appointment"))
        val exactly75 = "A".repeat(75)
        assertEquals(exactly75 + "\r\n", IcsText.fold(exactly75))
        assertEquals("A".repeat(75) + "\r\n B\r\n", IcsText.fold("A".repeat(75) + "B"))
    }

    @Test
    fun foldNeverSplitsAMultibyteSequenceNorASurrogatePair() {
        // 74 ASCII octets, then a 2-octet letter would reach 76: it moves whole to the next line.
        assertEquals("A".repeat(74) + "\r\n ç\r\n", IcsText.fold("A".repeat(74) + "ç"))
        // The same for a 4-octet emoji at 72 octets (72 + 4 = 76).
        assertEquals("A".repeat(72) + "\r\n 😀\r\n", IcsText.fold("A".repeat(72) + "😀"))
        // A continuation line holds up to 74 octets of content after its space.
        val folded = IcsText.fold("B".repeat(75 + 74 + 1))
        assertEquals(listOf(75, 75, 2), folded.removeSuffix("\r\n").split("\r\n").map { it.length })
    }

    @Test
    fun utf8SizeMatchesTheEncoder() {
        listOf(0x41, 0x7F, 0x80, 0x7FF, 0x800, 0xFFFF, 0x10000, 0x1F600).forEach {
            assertEquals(String(Character.toChars(it)).toByteArray(Charsets.UTF_8).size, IcsText.utf8Size(it))
        }
    }

    @Test
    fun everyFoldedLineIsAtMost75OctetsAndUnfoldingRestoresTheLine(): Unit = runBlocking {
        checkAll(strings(), Arb.int(0, 30)) { raw, prefix ->
            val line = "K".repeat(prefix) + ":" + IcsText.escape(raw)
            val bytes = IcsText.fold(line).toByteArray(Charsets.UTF_8)
            IcsUnfolder.physicalLines(bytes).forEach { assertTrue(it.toByteArray(Charsets.UTF_8).size <= IcsText.MAX_LINE_OCTETS) }
            assertEquals(listOf(line), IcsUnfolder.unfold(bytes))
        }
    }

    @Test
    fun escapeThenUnfoldThenUnescapeRoundTripsAsciiAndMultibyteText(): Unit = runBlocking {
        checkAll(strings()) { raw ->
            val bytes = IcsText.fold("DESCRIPTION:" + IcsText.escape(raw)).toByteArray(Charsets.UTF_8)
            assertEquals(IcsUnfolder.normalised(raw), IcsUnfolder.value(IcsUnfolder.unfold(bytes), "DESCRIPTION"))
        }
    }
}
