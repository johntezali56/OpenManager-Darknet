/*
 * Copyright (c) 2026 OpenManager
 * All Rights Reserved.
 */

package com.termux.terminal

import org.junit.Assert.assertEquals
import org.junit.Assert.fail
import org.junit.Test

class WcWidthTableTest {

    /** The packed table must give, for every code point, what the rules and tables of WcWidth give. */
    @Test
    fun tableGivesTheWidthOfTheRules() {
        var wrong = 0
        val firstWrong = StringBuilder()
        for (codePoint in 0..Character.MAX_CODE_POINT) {
            val fromTable = WcWidth.width(codePoint)
            val fromRules = WcWidth.widthUncached(codePoint)
            if (fromTable != fromRules && wrong++ < 10) {
                firstWrong.append(String.format("U+%04X: table %d, rules %d%n", codePoint, fromTable, fromRules))
            }
        }
        if (wrong > 0) fail("$wrong code points differ:\n$firstWrong")
    }

    @Test
    fun knownWidths() {
        assertEquals(1, WcWidth.width('a'.code))
        assertEquals(0, WcWidth.width(0x0301)) // Combining acute accent.
        assertEquals(1, WcWidth.width(0x2500)) // Box drawing.
        assertEquals(1, WcWidth.width(0x2800)) // Braille.
        assertEquals(2, WcWidth.width(0x4E2D)) // CJK ideograph.
        assertEquals(2, WcWidth.width(0xAC00)) // Hangul syllable.
        assertEquals(2, WcWidth.width(0x1F600)) // Emoji.
        assertEquals(2, WcWidth.width(0x20000)) // CJK extension B, past the table.
    }

    @Test
    fun widthOfCharsReadsASurrogatePair() {
        val text = (String(Character.toChars(0x1F600)) + "a").toCharArray()
        assertEquals(2, WcWidth.width(text, 0))
        assertEquals(1, WcWidth.width(text, 2))
    }
}
