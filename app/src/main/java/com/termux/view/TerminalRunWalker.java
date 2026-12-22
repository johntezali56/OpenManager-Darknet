package com.termux.view;

import com.termux.terminal.TerminalRow;
import com.termux.terminal.TextStyle;
import com.termux.terminal.WcWidth;

/**
 * Splits a row into the runs the renderer paints with one call each: cells of one style, all
 * inside or all outside the cursor and the selection, and with no character drawn scaled among
 * them unless they are all of one kind ({@link TerminalGlyphCache#isUniformCell(int, int)}) and
 * width. Apart from the canvas, so that what is painted can be checked without one.
 */
final class TerminalRunWalker {

    /** Receives the runs of a row, from left to right. */
    interface Runs {
        /**
         * A run of {@code columns} columns from {@code startColumn}, in {@code chars} chars of the
         * row from {@code startIndex}, {@code measuredWidth} wide as painted.
         */
        void run(int startColumn, int columns, int startIndex, int chars, float measuredWidth,
                 long style, boolean insideCursor, boolean insideSelection);

        /** A cell of a sixel image. */
        void bitmap(int column, long style);
    }

    private final TerminalGlyphCache mGlyphs;

    TerminalRunWalker(TerminalGlyphCache glyphs) {
        mGlyphs = glyphs;
    }

    /**
     * @param cursorX   the column of the cursor in this row, or -1.
     * @param selx1     the first selected column, -1 when none or from the start.
     * @param selx2     the last selected column, -1 when none.
     */
    void walk(TerminalRow lineObject, int columns, int cursorX, int selx1, int selx2, Runs runs) {
        final TerminalGlyphCache glyphs = mGlyphs;
        final char[] line = lineObject.mText;
        final int charsUsedInLine = lineObject.getSpaceUsed();

        long lastRunStyle = 0;
        boolean lastRunInsideCursor = false;
        boolean lastRunInsideSelection = false;
        int lastRunStartColumn = -1;
        int lastRunStartIndex = 0;
        boolean lastRunFontWidthMismatch = false;
        // Whether the run is of characters of isUniformCell() measured to this one width,
        // with no combining character among them, which the next such character may join.
        boolean lastRunJoinable = false;
        float lastRunLetterWidth = 0.f;
        int currentCharIndex = 0;
        float measuredWidthForRun = 0.f;

        for (int column = 0; column < columns; ) {
            final char charAtIndex = line[currentCharIndex];
            final boolean charIsHighsurrogate = Character.isHighSurrogate(charAtIndex);
            final int charsForCodePoint = charIsHighsurrogate ? 2 : 1;
            final int codePoint = charIsHighsurrogate ? Character.toCodePoint(charAtIndex, line[currentCharIndex + 1]) : charAtIndex;
            final long style = lineObject.getStyle(column);
            if (TextStyle.isTerminalBitmap(style)) {
                runs.bitmap(column, style);
                column += 1;
                measuredWidthForRun = 0.f;
                lastRunStyle = 0;
                lastRunInsideCursor = false;
                lastRunStartColumn = column + 1;
                lastRunStartIndex = currentCharIndex;
                lastRunFontWidthMismatch = false;
                lastRunJoinable = false;
                currentCharIndex += charsForCodePoint;
                continue;
            }
            // Check if the measured text width for this code point is not the same as that expected by wcwidth().
            // This could happen for some fonts which are not truly monospace, or for more exotic characters such as
            // smileys which android font renders as wide.
            // If this is detected, we draw this code point scaled to match what wcwidth() expects.
            final int flags = glyphs.lookup(codePoint, line, currentCharIndex, charsForCodePoint);
            final float measuredCodePointWidth = glyphs.mWidth;
            final int codePointWcWidth = TerminalGlyphCache.columns(flags);
            final boolean insideCursor = (cursorX == column || (codePointWcWidth == 2 && cursorX == column + 1));
            final boolean insideSelection = column >= selx1 && column <= selx2;
            final boolean fontWidthMismatch = (flags & TerminalGlyphCache.FLAG_MISMATCH) != 0;
            // Such characters from a fallback font (CJK in a Latin monospace font) were a scaled
            // run each, a call to the text engine per cell: a line of them is now one run,
            // scaled as each one was.
            final boolean uniformLetter = (flags & TerminalGlyphCache.FLAG_UNIFORM) != 0;
            final boolean joinsLastRun = uniformLetter && lastRunJoinable && measuredCodePointWidth == lastRunLetterWidth;

            if (style != lastRunStyle || insideCursor != lastRunInsideCursor || insideSelection != lastRunInsideSelection
                || ((fontWidthMismatch || lastRunFontWidthMismatch) && !joinsLastRun)) {
                if (column == 0 || column == lastRunStartColumn) {
                    // Skip first column as there is nothing to draw, just record the current style.
                } else {
                    runs.run(lastRunStartColumn, column - lastRunStartColumn, lastRunStartIndex,
                        currentCharIndex - lastRunStartIndex, measuredWidthForRun,
                        lastRunStyle, lastRunInsideCursor, lastRunInsideSelection);
                }
                measuredWidthForRun = 0.f;
                lastRunStyle = style;
                lastRunInsideCursor = insideCursor;
                lastRunInsideSelection = insideSelection;
                lastRunStartColumn = column;
                lastRunStartIndex = currentCharIndex;
                lastRunFontWidthMismatch = fontWidthMismatch;
                lastRunJoinable = uniformLetter;
                lastRunLetterWidth = measuredCodePointWidth;
            }
            measuredWidthForRun += measuredCodePointWidth;
            column += codePointWcWidth;
            currentCharIndex += charsForCodePoint;
            final int endOfCodePoint = currentCharIndex;
            // Eat combining chars so that they are treated as part of the last non-combining code point,
            // instead of e.g. being considered inside the cursor in the next run.
            while (currentCharIndex < charsUsedInLine && isZeroWidthAt(line, currentCharIndex)) {
                currentCharIndex += Character.isHighSurrogate(line[currentCharIndex]) ? 2 : 1;
            }
            // A combining character may have a width of its own in a font, which would push the
            // letters after it in the same run.
            if (currentCharIndex != endOfCodePoint) lastRunJoinable = false;
        }

        runs.run(lastRunStartColumn, columns - lastRunStartColumn, lastRunStartIndex,
            currentCharIndex - lastRunStartIndex, measuredWidthForRun,
            lastRunStyle, lastRunInsideCursor, lastRunInsideSelection);
    }

    /** {@code WcWidth.width(line, index) <= 0}, without the table for the printable ASCII. */
    private static boolean isZeroWidthAt(char[] line, int index) {
        final char c = line[index];
        if (c >= 0x20 && c < 0x7F) return false;
        return WcWidth.width(line, index) <= 0;
    }
}
