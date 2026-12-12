package com.pirlruc.medsilo.domain.person

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class PeopleCodecTest {
    private fun row(id: String, label: String) = PersonRecord(id, PersonRegistry.fileName(id), label)

    private val a = "0123456789abcdef"
    private val b = "fedcba9876543210"
    private val header = PeopleCodec.HEADER

    @Test
    fun anEmptyRegistryIsTheHeaderLineOnly() {
        assertEquals("medsilo.people.v1\n", PeopleCodec.encode(emptyList()))
        assertEquals(emptyList<PersonRecord>(), PeopleCodec.decode("medsilo.people.v1\n"))
    }

    @Test
    fun rowsRoundTripWithBarsAndSeveralScripts() {
        val rows = listOf(row(a, "Maria | da Silva"), row(b, "João Silva"), row("1111111111111111", "李雷"), row("2222222222222222", "مريم"))
        val text = checkNotNull(PeopleCodec.encode(rows))
        assertEquals(rows, PeopleCodec.decode(text))
        assertEquals(listOf("Maria | da Silva", "João Silva", "李雷", "مريم"), PeopleCodec.decode(text)?.map { it.label })
    }

    @Test
    fun decodingIsStrict() {
        val bad = listOf(
            "",
            "\n",
            header,
            "$header\nP|$a|Maria",
            "other.v1\nP|$a|Maria\n",
            "$header\n\n",
            "$header\nX|$a|Maria\n",
            "$header\nP|$a\n",
            "$header\nP|$a|\n",
            "$header\nP|$a| Maria\n",
            "$header\nP|$a|Maria \n",
            "$header\nP|$a|Mar\u0001ia\n",
            "$header\nP|$a|${"x".repeat(61)}\n",
            "$header\nP|default|Maria\n",
            "$header\nP|ABCDEF0123456789|Maria\n",
            "$header\nP|0123456789abcde|Maria\n",
            "$header\nP|0123456789abcdef0|Maria\n",
            "$header\nP|$a|Maria\nP|$a|Other\n",
            "$header\nP|$a|Maria\nbad\n",
            "$header\r\nP|$a|Maria\r\n",
        )
        bad.forEach { assertNull(PeopleCodec.decode(it), it) }
    }

    @Test
    fun theWriterRefusesRowsThatDoNotReadBackEqual() {
        assertNull(PeopleCodec.encode(listOf(row(a, "Maria"), row(a, "Other"))))
        assertNull(PeopleCodec.encode(listOf(row("default", "Maria"))))
        assertNull(PeopleCodec.encode(listOf(row(a, " Maria"))))
        assertNull(PeopleCodec.encode(listOf(row(a, "Line\nbreak"))))
        assertNull(PeopleCodec.encode(listOf(row(a, "x".repeat(61)))))
        assertNull(PeopleCodec.encode(listOf(PersonRecord(a, "elsewhere.db", "Maria"))))
        assertNull(PeopleCodec.encode(listOf(row(a, "Lone \uD800 surrogate"))))
        assertNotNull(PeopleCodec.encode(listOf(row(a, "x".repeat(60)))))
    }

    @Test
    fun namesAreTrimmedAndControlCharactersBecomeSpaces() {
        assertEquals("Maria", PersonNames.normalize("  Maria\t"))
        assertEquals("Ana Maria", PersonNames.normalize("Ana\nMaria"))
        assertEquals("李雷", PersonNames.normalize("李雷"))
        assertEquals("!!!", PersonNames.normalize("!!!"))
        assertNull(PersonNames.normalize("   "))
        assertNull(PersonNames.normalize("\u0000\n"))
        assertNull(PersonNames.normalize(""))
        assertNull(PersonNames.normalize("x".repeat(61)))
        assertEquals(60, PersonNames.normalize("x".repeat(60))?.length)
    }

    @Test
    fun theSameNameIgnoresCase() {
        assertTrue(PersonNames.same("Maria", "MARIA"))
        assertTrue(PersonNames.same("João", "joão"))
        assertFalse(PersonNames.same("Maria", "Maria "))
    }
}
