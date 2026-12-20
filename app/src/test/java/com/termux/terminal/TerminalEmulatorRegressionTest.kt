/*
 * Copyright (c) 2026 OpenManager
 * All Rights Reserved.
 */

package com.termux.terminal

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Sequences that closed the app or broke the screen. An exception in the middle of a sequence is
 * caught and logged by [TerminalEmulator.append], so these check that nothing was logged.
 */
class TerminalEmulatorRegressionTest {

    private class Output : TerminalOutput() {
        var colorsChanged = 0
        var failOnTitle = false

        override fun write(data: ByteArray, offset: Int, count: Int) {}
        override fun titleChanged(oldTitle: String?, newTitle: String?) {
            if (failOnTitle) throw IllegalStateException("title $newTitle")
        }
        override fun onCopyTextToClipboard(text: String?) {}
        override fun onPasteTextFromClipboard() {}
        override fun onBell() {}
        override fun onColorsChanged() {
            colorsChanged++
        }
    }

    private class Client : TerminalSessionClient {
        val errors = mutableListOf<String>()

        override fun onTextChanged(changedSession: TerminalSession) {}
        override fun onTitleChanged(changedSession: TerminalSession) {}
        override fun onSessionFinished(finishedSession: TerminalSession) {}
        override fun onCopyTextToClipboard(session: TerminalSession, text: String?) {}
        override fun onPasteTextFromClipboard(session: TerminalSession?) {}
        override fun onBell(session: TerminalSession) {}
        override fun onColorsChanged(session: TerminalSession) {}
        override fun onTerminalCursorStateChange(state: Boolean) {}
        override fun setTerminalShellPid(session: TerminalSession, pid: Int) {}
        override fun getTerminalCursorStyle(): Int? = null
        override fun logError(tag: String?, message: String?) {
            errors.add(message.orEmpty())
        }
        override fun logWarn(tag: String?, message: String?) {}
        override fun logInfo(tag: String?, message: String?) {}
        override fun logDebug(tag: String?, message: String?) {}
        override fun logVerbose(tag: String?, message: String?) {}
        override fun logStackTraceWithMessage(tag: String?, message: String?, e: Exception?) {
            errors.add(message.orEmpty())
        }
        override fun logStackTrace(tag: String?, e: Exception?) {
            errors.add(e.toString())
        }
    }

    private val output = Output()
    private val client = Client()
    private val emulator = TerminalEmulator(output, COLUMNS, ROWS, 10, 20, 100, client)

    private fun feed(text: String) {
        val bytes = text.toByteArray(Charsets.UTF_8)
        emulator.append(bytes, bytes.size)
    }

    private fun rowText(row: Int): String = emulator.screen.getSelectedText(0, row, COLUMNS - 1, row).trimEnd()

    private fun isBold(row: Int, column: Int): Boolean =
        TextStyle.decodeEffect(emulator.screen.getStyleAt(row, column)) and TextStyle.CHARACTER_ATTRIBUTE_BOLD != 0

    @Test
    fun resettingAColorSkipsWhatIsNoColorOfTheTable() {
        val colors = emulator.mColors.mCurrentColors
        // Creating the emulator reset the colors once already.
        val changedBefore = output.colorsChanged
        feed("\u001b]4;1;#ff0000\u0007")
        assertEquals(0xffff0000.toInt(), colors[1])

        feed("\u001b]104;x\u0007\u001b]104;300\u0007\u001b]104;-1\u0007\u001b]104;;\u0007")
        assertEquals("no color of the table was named", 0xffff0000.toInt(), colors[1])
        assertEquals(changedBefore + 1, output.colorsChanged)

        feed("\u001b]104;x;1\u0007ok")
        assertEquals(TerminalColors.COLOR_SCHEME.mDefaultColors[1], colors[1])
        assertEquals(changedBefore + 2, output.colorsChanged)
        assertEquals("ok", rowText(0))
        assertEquals(emptyList<String>(), client.errors)
    }

    @Test
    fun changingAttributesInAnAreaWithOriginModeStaysOnTheScreen() {
        // Top margin at line 5 and the area as tall as the screen: the bottom went past it.
        feed("\u001b[5;24r\u001b[?6h\u001b[1;1;24;80;1\$r")
        assertEquals(emptyList<String>(), client.errors)
        assertFalse(isBold(3, 0))
        assertTrue(isBold(4, 0))
        assertTrue(isBold(ROWS - 1, 0))

        // Left margin at column 11 and the area as wide as the screen: the right side went past it.
        feed("\u001b[?69h\u001b[11;80s\u001b[1;1;24;80;4\$r")
        assertEquals(emptyList<String>(), client.errors)
    }

    @Test
    fun wideCharacterRightOfTheRightMarginIsLeftOut() {
        // Right margin at column 10 and the cursor in the last column of the screen, past it.
        feed("\u001b[?69h\u001b[1;10s\u001b[1;80H中")
        assertEquals(emptyList<String>(), client.errors)
        assertEquals("", rowText(0))

        feed("\r\nok")
        assertEquals("ok", rowText(1))
    }

    @Test
    fun madeUpSixelSizeDoesNotReserveGigabytes() {
        // Before, the args buffer was grown to a thousand million chars before any image data.
        feed("\u001bP0;1;q\"1;1;1000000000;1#0;2;100;0;0#0~~~~\u001b\\ok")
        assertTrue(client.errors.toString(), client.errors.none { it.startsWith("Skipped a byte") })
        assertTrue(emulator.screen.getSelectedText(0, 0, COLUMNS - 1, ROWS - 1).contains("ok"))
    }

    @Test
    fun outputThatFailsSkipsOnlyTheByteItFailedOn() {
        output.failOnTitle = true
        feed("\u001b]0;one\u0007ok")
        assertEquals("ok", rowText(0))
        assertEquals(1, client.errors.size)
        assertTrue(client.errors[0].startsWith("Skipped a byte"))

        repeat(10) { feed("\u001b]0;title $it\u0007") }
        assertEquals("at most 5 are logged", 5, client.errors.size)

        output.failOnTitle = false
        feed("\r\n\u001b]0;fine\u0007fine")
        assertEquals("fine", rowText(1))
    }

    private companion object {
        const val COLUMNS = 80
        const val ROWS = 24
    }
}
