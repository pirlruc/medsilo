package com.pirlruc.medsilo.domain.record

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test

class FtsQueryTest {
    @Test
    fun wordsBecomeQuotedPrefixTermsJoinedByAnd() {
        assertEquals("\"dor*\" \"cabe*\"", FtsQuery.build("  dor,  cabe "))
        assertEquals("\"café*\"", FtsQuery.build("café"))
    }

    @Test
    fun operatorsQuotesAndColumnFiltersLoseTheirMeaning() {
        assertEquals("\"title*\" \"OR*\" \"x*\" \"NEAR*\"", FtsQuery.build("title: OR \"x\"* NEAR("))
        assertNull(FtsQuery.build("\"*()-:^"))
        assertNull(FtsQuery.build(""))
        assertNull(FtsQuery.build("   "))
    }

    @Test
    fun termsAndLengthsAreCapped() {
        val many = (1..12).joinToString(" ") { "w$it" }
        assertEquals(FtsQuery.MAX_TERMS, FtsQuery.build(many)?.split(" ")?.size)
        val long = FtsQuery.build("a".repeat(200)).orEmpty()
        assertEquals(FtsQuery.MAX_TERM_LENGTH + 3, long.length)
    }
}
