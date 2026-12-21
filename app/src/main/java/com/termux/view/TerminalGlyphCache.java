package com.termux.view;

import com.termux.terminal.WcWidth;

import java.util.Arrays;

/**
 * What the renderer needs to know of each code point it paints: its width as painted, its width in
 * columns, whether the two disagree and whether it may join a run of its kind (see
 * {@link #isUniformCell(int, int)}). Everything is worked out once per code point, so painting a
 * cell is a table lookup: before, every cell of every frame also asked {@link WcWidth} and divided
 * its width by the font width.
 * <p>
 * Past ASCII the code points go to a hash table of {@link #SLOTS} slots, open addressed with
 * linear probing from the slot of a Fibonacci hash, {@code (cp * 0x9E3779B1) >>> 20}. Before, it
 * was a table of 2048 slots taken by the low 11 bits of the code point, one code point each, and
 * Unicode blocks start at multiples of 2048 or near them: Braille (U+2800) took the slots of the C1
 * controls and Latin-1 (U+0080), box drawing (U+2500) those of the Cyrillic supplement (U+0500), so
 * a graph of btop next to "°C" or "ñ" measured both again in every cell, every frame, and any two
 * ideographs 2048 apart did the same. Now a code point is measured once and kept until
 * {@link #MAX_ENTRIES} different ones were met, when the table starts over: at most half full, a
 * lookup takes {@code (1 + 1/(1 - α)) / 2 ≤ 1.5} probes on average for a load α. The golden ratio
 * spreads any run of consecutive code points evenly over the table (three-distance theorem), so a
 * block keeps its probes short where the low bits made one cluster of two aligned blocks.
 */
final class TerminalGlyphCache {

    /** Measures text as painted, as {@code Paint.measureText(char[], int, int)}. */
    interface Measurer {
        float measure(char[] text, int index, int count);
    }

    static final int SLOT_BITS = 12;
    static final int SLOTS = 1 << SLOT_BITS;
    /** The code points kept at most, half of {@link #SLOTS}. */
    static final int MAX_ENTRIES = SLOTS / 2;
    /** The fractional part of the golden ratio in 32 bits, 2^32 / φ. */
    static final int FIBONACCI_MULTIPLIER = 0x9E3779B1;

    /** The width in columns, {@link WcWidth#width(int)}, is the flags shifted right by this. */
    static final int COLUMNS_SHIFT = 2;
    /** The width as painted is not that of the columns of the code point. */
    static final int FLAG_MISMATCH = 1;
    /** {@link #FLAG_MISMATCH} and {@link #isUniformCell(int, int)}: it may join a run of its kind. */
    static final int FLAG_UNIFORM = 2;

    private final float mFontWidth;
    private final float[] mAsciiWidths;
    private final int[] mAsciiFlags;
    private final Measurer mMeasurer;

    /** The code point of each slot, -1 in an empty one. */
    private final int[] mCodePoints = new int[SLOTS];
    private final float[] mWidths = new float[SLOTS];
    private final int[] mFlags = new int[SLOTS];

    /** The width as painted of the code point looked up last. */
    float mWidth;
    /** The code points kept. */
    private int mSize;
    /** Calls to the {@link Measurer} for code points kept, which painting made. */
    int mMeasures;
    /** Probes past the first slot. */
    int mProbes;
    /** Times the table was full and started over. */
    int mClears;

    /**
     * @param asciiWidths the width of each code point below its length, measured beforehand; each
     *                    of them is looked up there and never measured again.
     */
    TerminalGlyphCache(float fontWidth, float[] asciiWidths, Measurer measurer) {
        mFontWidth = fontWidth;
        mAsciiWidths = asciiWidths;
        mMeasurer = measurer;
        mAsciiFlags = new int[asciiWidths.length];
        for (int codePoint = 0; codePoint < asciiWidths.length; codePoint++) {
            mAsciiFlags[codePoint] = flagsOf(codePoint, asciiWidths[codePoint]);
        }
        Arrays.fill(mCodePoints, -1);
    }

    static int slot(int codePoint) {
        return (codePoint * FIBONACCI_MULTIPLIER) >>> (32 - SLOT_BITS);
    }

    /** The width in columns kept in the flags, {@link WcWidth#width(int)}. */
    static int columns(int flags) {
        return flags >> COLUMNS_SHIFT;
    }

    /**
     * The flags of the code point in {@code chars} chars at {@code index} of {@code line}, with its
     * width as painted left in {@link #mWidth}.
     */
    int lookup(int codePoint, char[] line, int index, int chars) {
        if (codePoint < mAsciiWidths.length) {
            mWidth = mAsciiWidths[codePoint];
            return mAsciiFlags[codePoint];
        }
        // A broken surrogate pair is measured as it is, never kept for a real code point.
        if (chars != Character.charCount(codePoint)) {
            final float width = mMeasurer.measure(line, index, chars);
            mWidth = width;
            return flagsOf(codePoint, width);
        }
        int slot = slot(codePoint);
        for (int held; (held = mCodePoints[slot]) != -1; slot = (slot + 1) & (SLOTS - 1)) {
            if (held == codePoint) {
                mWidth = mWidths[slot];
                return mFlags[slot];
            }
            mProbes++;
        }
        if (mSize == MAX_ENTRIES) {
            // More different code points than a screen holds but for text made up to show them.
            Arrays.fill(mCodePoints, -1);
            mSize = 0;
            mClears++;
            slot = slot(codePoint);
        }
        final float width = mMeasurer.measure(line, index, chars);
        mMeasures++;
        final int flags = flagsOf(codePoint, width);
        mCodePoints[slot] = codePoint;
        mWidths[slot] = width;
        mFlags[slot] = flags;
        mSize++;
        mWidth = width;
        return flags;
    }

    /**
     * The renderer's own test: a code point is drawn scaled when its width as painted is more than
     * a hundredth of a column away from its width in columns.
     */
    private int flagsOf(int codePoint, float width) {
        final int columns = WcWidth.width(codePoint);
        int flags = columns << COLUMNS_SHIFT;
        if (Math.abs(width / mFontWidth - columns) > 0.01) {
            flags |= FLAG_MISMATCH;
            if (isUniformCell(codePoint, columns)) flags |= FLAG_UNIFORM;
        }
        return flags;
    }

    /**
     * Characters a font draws one width apart with nothing between them: ideographs, kana and
     * Hangul syllables in two columns, and box drawing, block elements and Braille patterns in one,
     * made to join or line up. From a fallback font several of them can be painted as one scaled
     * run and still land each in its own columns, as when painted one by one. Punctuation, symbols
     * and emoji are left out, since a font may space or join them by what is beside them.
     */
    static boolean isUniformCell(int codePoint, int columns) {
        if (columns == 2) {
            return (codePoint >= 0x4E00 && codePoint <= 0x9FFF) // CJK Unified Ideographs.
                || (codePoint >= 0x3400 && codePoint <= 0x4DBF) // CJK Unified Ideographs Extension A.
                || (codePoint >= 0x3041 && codePoint <= 0x3096) // Hiragana letters.
                || (codePoint >= 0x30A1 && codePoint <= 0x30FA) // Katakana letters.
                || (codePoint >= 0xAC00 && codePoint <= 0xD7A3); // Hangul syllables.
        }
        return columns == 1
            && ((codePoint >= 0x2500 && codePoint <= 0x259F) // Box drawing and block elements.
            || (codePoint >= 0x2800 && codePoint <= 0x28FF)); // Braille patterns, the dots of terminal graphs.
    }

    /**
     * How many of the {@code count} chars at {@code start} need to go to the text engine: a run
     * ending in blanks, as most lines do, leaves them out, since a space puts no ink and the text
     * is drawn from the left, so the glyphs before keep their places. With an underline or a
     * strike through a space does put ink, and every char is kept. The background and the cursor
     * of the run are painted over all of its columns all the same.
     */
    static int inkedChars(char[] text, int start, int count, boolean decorated) {
        if (decorated) return count;
        int end = start + count;
        while (end > start && text[end - 1] == ' ') end--;
        return end - start;
    }
}
