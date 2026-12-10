package com.pirlruc.medsilo.domain.lab

import com.pirlruc.medsilo.domain.lab.parse.DecimalParser

/** Jazzer entry for the number scanner: any text gives a bounded number or null, never an exception. */
class DecimalParserFuzz {
    companion object {
        @JvmStatic
        fun fuzzerTestOneInput(data: ByteArray) {
            val flags = data.firstOrNull()?.toInt() ?: 0
            val text = String(data, minOf(1, data.size), maxOf(0, data.size - 1), Charsets.UTF_8)
            val parsed = DecimalParser.parse(text, countUnit = flags and 1 == 1)
            if (parsed != null) {
                check(parsed.value.scale() <= 9) { "more than 9 fraction digits" }
                check(parsed.value.precision() - parsed.value.scale() <= 15) { "more than 15 integer digits" }
            }
        }
    }
}
