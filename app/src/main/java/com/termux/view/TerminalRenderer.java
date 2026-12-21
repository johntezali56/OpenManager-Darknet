package com.termux.view;

import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.PorterDuff;
import android.graphics.Rect;
import android.graphics.RectF;
import android.graphics.Typeface;
import android.os.Build;

import com.termux.terminal.TerminalBuffer;
import com.termux.terminal.TerminalEmulator;
import com.termux.terminal.TerminalRow;
import com.termux.terminal.TextStyle;

/**
 * Renderer of a {@link TerminalEmulator} into a {@link Canvas}.
 * <p/>
 * Saves font metrics, so needs to be recreated each time the typeface or font size changes.
 */
public final class TerminalRenderer {

    final int mTextSize;
    final Typeface mTypeface;
    private final Paint mTextPaint = new Paint();

    /** The width of a single mono spaced character obtained by {@link Paint#measureText(String)} on a single 'X'. */
    final float mFontWidth;
    /** The {@link Paint#getFontSpacing()}. See http://www.fampennings.nl/maarten/android/08numgrid/font.png */
    final int mFontLineSpacing;
    /** The {@link Paint#ascent()}. See http://www.fampennings.nl/maarten/android/08numgrid/font.png */
    private final int mFontAscent;
    /** The {@link #mFontLineSpacing} + {@link #mFontAscent}. */
    final int mFontLineSpacingAndAscent;

    private final float[] asciiMeasures = new float[127];

    /**
     * Measures, as {@link #mTextPaint} before any run: that one keeps the bold and italic of the
     * run painted last, which a width should not depend on.
     */
    private final Paint mMeasurePaint = new Paint();
    /**
     * Splits each row into the runs {@link #mRowPainter} paints, with the width and columns of each
     * code point worked out once for it.
     */
    private final TerminalRunWalker mRunWalker;
    /** Paints the runs of the row being rendered, reused for every row. */
    private final RowPainter mRowPainter = new RowPainter();
    /** Where a sixel cell is painted, reused for every one. */
    private final RectF mBitmapDestRect = new RectF();

    public TerminalRenderer(int textSize, Typeface typeface) {
        mTextSize = textSize;
        mTypeface = typeface;

        mTextPaint.setTypeface(typeface);
        mTextPaint.setAntiAlias(true);
        mTextPaint.setTextSize(textSize);

        mFontLineSpacing = (int) Math.ceil(mTextPaint.getFontSpacing());
        mFontAscent = (int) Math.ceil(mTextPaint.ascent());
        mFontLineSpacingAndAscent = mFontLineSpacing + mFontAscent;
        mFontWidth = mTextPaint.measureText("X");

        StringBuilder sb = new StringBuilder(" ");
        for (int i = 0; i < asciiMeasures.length; i++) {
            sb.setCharAt(0, (char) i);
            asciiMeasures[i] = mTextPaint.measureText(sb, 0, 1);
        }

        mMeasurePaint.setTypeface(typeface);
        mMeasurePaint.setAntiAlias(true);
        mMeasurePaint.setTextSize(textSize);
        mRunWalker = new TerminalRunWalker(new TerminalGlyphCache(mFontWidth, asciiMeasures, mMeasurePaint::measureText));
    }

    /** Render the terminal to a canvas with at a specified row scroll, and an optional rectangular selection. */
    public final void render(TerminalEmulator mEmulator, Canvas canvas, int topRow,
                             int selectionY1, int selectionY2, int selectionX1, int selectionX2) {
        final boolean reverseVideo = mEmulator.isReverseVideo();
        final int endRow = topRow + mEmulator.mRows;
        final int columns = mEmulator.mColumns;
        final int cursorCol = mEmulator.getCursorCol();
        final int cursorRow = mEmulator.getCursorRow();
        final boolean cursorVisible = mEmulator.shouldCursorBeVisible();
        final TerminalBuffer screen = mEmulator.getScreen();
        final int[] palette = mEmulator.mColors.mCurrentColors;
        final int cursorShape = mEmulator.getCursorStyle();

        if (reverseVideo)
            canvas.drawColor(palette[TextStyle.COLOR_INDEX_FOREGROUND], PorterDuff.Mode.SRC);

        final RowPainter painter = mRowPainter;
        painter.mEmulator = mEmulator;
        painter.mCanvas = canvas;
        painter.mPalette = palette;
        painter.mReverseVideo = reverseVideo;
        painter.mCursorShape = cursorShape;

        float heightOffset = mFontLineSpacingAndAscent;
        for (int row = topRow; row < endRow; row++) {
            heightOffset += mFontLineSpacing;

            final int cursorX = (row == cursorRow && cursorVisible) ? cursorCol : -1;
            int selx1 = -1, selx2 = -1;
            if (row >= selectionY1 && row <= selectionY2) {
                if (row == selectionY1) selx1 = selectionX1;
                selx2 = (row == selectionY2) ? selectionX2 : mEmulator.mColumns;
            }

            TerminalRow lineObject = screen.allocateFullLineIfNecessary(screen.externalToInternalRow(row));
            painter.mLine = lineObject.mText;
            painter.mY = heightOffset;
            mRunWalker.walk(lineObject, columns, cursorX, selx1, selx2, painter);
        }
        painter.mCanvas = null;
        painter.mEmulator = null;
        painter.mLine = null;
    }

    /** Paints what {@link TerminalRunWalker} finds in a row, as the renderer always did. */
    private final class RowPainter implements TerminalRunWalker.Runs {
        TerminalEmulator mEmulator;
        Canvas mCanvas;
        int[] mPalette;
        boolean mReverseVideo;
        int mCursorShape;
        char[] mLine;
        float mY;

        @Override
        public void run(int startColumn, int columns, int startIndex, int chars, float measuredWidth,
                        long style, boolean insideCursor, boolean insideSelection) {
            final int cursorColor = insideCursor ? mEmulator.mColors.mCurrentColors[TextStyle.COLOR_INDEX_CURSOR] : 0;
            final boolean invertCursorTextColor = insideCursor && mCursorShape == TerminalEmulator.TERMINAL_CURSOR_STYLE_BLOCK;
            drawTextRun(mCanvas, mLine, mPalette, mY, startColumn, columns, startIndex, chars, measuredWidth,
                cursorColor, mCursorShape, style, mReverseVideo || invertCursorTextColor || insideSelection);
        }

        @Override
        public void bitmap(int column, long style) {
            final TerminalBuffer screen = mEmulator.getScreen();
            final Bitmap bitmap = screen.getSixelBitmap(style);
            if (bitmap != null) {
                float left = column * mFontWidth;
                float top = mY - mFontLineSpacing;
                Rect bitmapSrcRect = screen.getSixelRect(style);
                mBitmapDestRect.set(left, top, left + mFontWidth, top + mFontLineSpacing);
                mCanvas.drawBitmap(bitmap, bitmapSrcRect, mBitmapDestRect, null);
            }
        }
    }

    private void drawTextRun(Canvas canvas, char[] text, int[] palette, float y, int startColumn, int runWidthColumns,
                             int startCharIndex, int runWidthChars, float mes, int cursor, int cursorStyle,
                             long textStyle, boolean reverseVideo) {
        int foreColor = TextStyle.decodeForeColor(textStyle);
        final int effect = TextStyle.decodeEffect(textStyle);
        int backColor = TextStyle.decodeBackColor(textStyle);
        final boolean bold = (effect & (TextStyle.CHARACTER_ATTRIBUTE_BOLD | TextStyle.CHARACTER_ATTRIBUTE_BLINK)) != 0;
        final boolean underline = (effect & TextStyle.CHARACTER_ATTRIBUTE_UNDERLINE) != 0;
        final boolean italic = (effect & TextStyle.CHARACTER_ATTRIBUTE_ITALIC) != 0;
        final boolean strikeThrough = (effect & TextStyle.CHARACTER_ATTRIBUTE_STRIKETHROUGH) != 0;
        final boolean dim = (effect & TextStyle.CHARACTER_ATTRIBUTE_DIM) != 0;

        if ((foreColor & 0xff000000) != 0xff000000) {
            // Let bold have bright colors if applicable (one of the first 8):
            if (bold && foreColor >= 0 && foreColor < 8) foreColor += 8;
            foreColor = palette[foreColor];
        }

        if ((backColor & 0xff000000) != 0xff000000) {
            backColor = palette[backColor];
        }

        // Reverse video here if _one and only one_ of the reverse flags are set:
        final boolean reverseVideoHere = reverseVideo ^ (effect & (TextStyle.CHARACTER_ATTRIBUTE_INVERSE)) != 0;
        if (reverseVideoHere) {
            int tmp = foreColor;
            foreColor = backColor;
            backColor = tmp;
        }

        float left = startColumn * mFontWidth;
        float right = left + runWidthColumns * mFontWidth;

        mes = mes / mFontWidth;
        boolean savedMatrix = false;
        if (Math.abs(mes - runWidthColumns) > 0.01) {
            canvas.save();
            canvas.scale(runWidthColumns / mes, 1.f);
            left *= mes / runWidthColumns;
            right *= mes / runWidthColumns;
            savedMatrix = true;
        }

        if (backColor != palette[TextStyle.COLOR_INDEX_BACKGROUND]) {
            // Only draw non-default background.
            mTextPaint.setColor(backColor);
            canvas.drawRect(left, y - mFontLineSpacingAndAscent + mFontAscent, right, y, mTextPaint);
        }

        if (cursor != 0) {
            mTextPaint.setColor(cursor);
            float cursorHeight = mFontLineSpacingAndAscent - mFontAscent;
            if (cursorStyle == TerminalEmulator.TERMINAL_CURSOR_STYLE_UNDERLINE) cursorHeight /= 4.f;
            else if (cursorStyle == TerminalEmulator.TERMINAL_CURSOR_STYLE_BAR) right -= (((right - left) * 3) / 4.f);
            canvas.drawRect(left, y - cursorHeight, right, y, mTextPaint);
        }

        if ((effect & TextStyle.CHARACTER_ATTRIBUTE_INVISIBLE) == 0) {
            if (dim) {
                int red = (0xFF & (foreColor >> 16));
                int green = (0xFF & (foreColor >> 8));
                int blue = (0xFF & foreColor);
                // Dim color handling used by libvte which in turn took it from xterm
                // (https://bug735245.bugzilla-attachments.gnome.org/attachment.cgi?id=284267):
                red = red * 2 / 3;
                green = green * 2 / 3;
                blue = blue * 2 / 3;
                foreColor = 0xFF000000 + (red << 16) + (green << 8) + blue;
            }

            mTextPaint.setFakeBoldText(bold);
            mTextPaint.setUnderlineText(underline);
            mTextPaint.setTextSkewX(italic ? -0.35f : 0.f);
            mTextPaint.setStrikeThruText(strikeThrough);
            mTextPaint.setColor(foreColor);

            // Blanks at the end of the run put no ink: a blank line or the rest of one after its
            // text goes to the text engine no more.
            final int inkedChars = TerminalGlyphCache.inkedChars(text, startCharIndex, runWidthChars, underline || strikeThrough);
            // The text alignment is the default Paint.Align.LEFT.
            if (inkedChars <= 0) {
                // Nothing to draw.
            } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                canvas.drawTextRun(text, startCharIndex, inkedChars, startCharIndex, inkedChars, left, y - mFontLineSpacingAndAscent, false, mTextPaint);
            } else {
                canvas.drawText(text, startCharIndex, inkedChars, left, y - mFontLineSpacingAndAscent, mTextPaint);
            }
        }

        if (savedMatrix) canvas.restore();
    }

    /**
     * Draws not-yet-echoed keys of a remote session (see {@link LocalEchoPredictor}) underlined at
     * their predicted cells, followed by the cursor.
     */
    final void renderPredictions(TerminalEmulator emulator, Canvas canvas, int topRow, LocalEchoPredictor predictor) {
        final int[] palette = emulator.mColors.mCurrentColors;
        final int foreColor = palette[TextStyle.COLOR_INDEX_FOREGROUND];
        final int backColor = palette[TextStyle.COLOR_INDEX_BACKGROUND];
        final int cursorColor = palette[TextStyle.COLOR_INDEX_CURSOR];
        final char[] glyph = new char[2];
        float lastRight = -1;
        float lastY = -1;
        mTextPaint.setFakeBoldText(false);
        mTextPaint.setTextSkewX(0.f);
        mTextPaint.setStrikeThruText(false);
        for (int i = 0; i < predictor.getPendingCount(); i++) {
            int screenIndex = predictor.getRow(i) - topRow;
            if (screenIndex < 0 || screenIndex >= emulator.mRows) continue;
            float y = mFontLineSpacingAndAscent + (screenIndex + 1) * mFontLineSpacing;
            float left = predictor.getCol(i) * mFontWidth;
            float right = left + mFontWidth;
            mTextPaint.setUnderlineText(false);
            mTextPaint.setColor(backColor);
            canvas.drawRect(left, y - mFontLineSpacingAndAscent + mFontAscent, right, y, mTextPaint);
            int length = Character.toChars(predictor.getCodePoint(i), glyph, 0);
            mTextPaint.setUnderlineText(true);
            mTextPaint.setColor(foreColor);
            canvas.drawText(glyph, 0, length, left, y - mFontLineSpacingAndAscent, mTextPaint);
            lastRight = right;
            lastY = y;
        }
        mTextPaint.setUnderlineText(false);
        if (lastRight >= 0 && lastRight + mFontWidth <= emulator.mColumns * mFontWidth) {
            mTextPaint.setColor(cursorColor != 0 ? cursorColor : foreColor);
            canvas.drawRect(lastRight, lastY - mFontLineSpacingAndAscent + mFontAscent, lastRight + mFontWidth, lastY, mTextPaint);
        }
    }

    public float getFontWidth() {
        return mFontWidth;
    }

    public int getFontLineSpacing() {
        return mFontLineSpacing;
    }
}
