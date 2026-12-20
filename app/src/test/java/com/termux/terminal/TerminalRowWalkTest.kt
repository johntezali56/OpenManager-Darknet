/*
 * Copyright (c) 2026 OpenManager
 * All Rights Reserved.
 */

package com.termux.terminal

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Random

/**
 * [TerminalRow.findStartOfColumn] walks from the cell written last instead of column 0: it must
 * find what a walk from column 0 finds, whatever was written where.
 */
class TerminalRowWalkTest {

    /** Every kind of cell the row stores differently: one java char or two, wide, combining. */
    private val codePoints = intArrayOf(
        'a'.code,
        ' '.code,
        0x00E9, // é.
        0x4E2D, // CJK ideograph, wide.
        0x1F600, // Emoji, wide in two java chars.
        0x10400, // Deseret letter, one column in two java chars.
        0x0301, // Combining acute accent.
        0x1D167, // Combining musical symbol, in two java chars.
    )

    @Test
    fun walkFromTheLastWriteFindsWhatAWalkFromColumnZeroFinds() {
        val columns = 40
        val random = Random(20261220L)
        repeat(300) {
            val row = TerminalRow(columns, TextStyle.NORMAL)
            repeat(200) {
                val codePoint = codePoints[random.nextInt(codePoints.size)]
                // The emulator never puts a wide character in the last column.
                val lastColumn = if (WcWidth.width(codePoint) == 2) columns - 2 else columns - 1
                row.setChar(random.nextInt(lastColumn + 1), codePoint, TextStyle.NORMAL)
                // Ask left and right of the last write, so walks start from both.
                repeat(3) {
                    val column = random.nextInt(columns + 1)
                    assertEquals("column $column", startOfColumnFromZero(row, columns, column), row.findStartOfColumn(column))
                }
            }
            for (column in 0..columns) {
                assertEquals("column $column", startOfColumnFromZero(row, columns, column), row.findStartOfColumn(column))
            }
        }
    }

    @Test
    fun columnsPastTheIndexTheWalkStartHoldsAreStillFound() {
        // 31 java chars a column put the last columns past the biggest index a walk may start at.
        val columns = 2140
        val row = TerminalRow(columns, TextStyle.NORMAL)
        for (column in 0 until columns) {
            row.setChar(column, 'a'.code, TextStyle.NORMAL)
            repeat(15) { row.setChar(column, 0x1D167, TextStyle.NORMAL) }
        }
        assertTrue(row.spaceUsed > 0xFFFF)
        for (column in (0..columns step 11) + (columns - 40..columns)) {
            assertEquals("column $column", startOfColumnFromZero(row, columns, column), row.findStartOfColumn(column))
        }
    }

    /** [TerminalRow.findStartOfColumn] as it was before, walking from column 0 every time. */
    private fun startOfColumnFromZero(row: TerminalRow, columns: Int, column: Int): Int {
        if (column == columns) return row.spaceUsed
        val text = row.mText
        var currentColumn = 0
        var currentCharIndex = 0
        while (true) {
            var newCharIndex = currentCharIndex
            val c = text[newCharIndex++]
            val codePoint = if (Character.isHighSurrogate(c)) Character.toCodePoint(c, text[newCharIndex++]) else c.code
            val width = WcWidth.width(codePoint)
            if (width > 0) {
                currentColumn += width
                if (currentColumn == column) {
                    // The combining characters after a cell are part of it.
                    while (newCharIndex < row.spaceUsed) {
                        val next = text[newCharIndex]
                        val nextCodePoint = if (Character.isHighSurrogate(next)) Character.toCodePoint(next, text[newCharIndex + 1]) else next.code
                        if (WcWidth.width(nextCodePoint) > 0) break
                        newCharIndex += Character.charCount(nextCodePoint)
                    }
                    return newCharIndex
                } else if (currentColumn > column) {
                    return currentCharIndex
                }
            }
            currentCharIndex = newCharIndex
        }
    }
}
