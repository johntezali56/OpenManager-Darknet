package com.termux.terminal;

/**
 * Feeds the process output to the emulator on the main thread in slices, for at most a time
 * budget per message, so that a burst ({@code cat} of a big log, {@code find /}, a full-screen
 * redraw) cannot hold the main thread for a whole 64 KiB queue at once.
 * <p>
 * A frame lasts {@code 1000 / 60 = 16.7} ms (8.3 ms at 120 Hz); input, layout and drawing need
 * their share of it. Parsing for at most {@link #FRAME_BUDGET_NANOS} and then letting the looper
 * run the pending frame bounds the longest block to the budget plus one slice, whatever the size
 * of the burst and the speed of the phone; the bytes per message adapt to how fast this phone
 * parses this output. The slice is small enough that checking the clock after each one costs
 * nothing measurable, and reading a slice frees room in the queue at once, so the reader thread
 * keeps filling it while the main thread parses.
 */
final class TerminalOutputDrain {

    /** Non-blocking read of up to {@code buffer.length} bytes; 0 or less when there are none. */
    interface Source {
        int read(byte[] buffer);
    }

    interface Sink {
        void accept(byte[] buffer, int length);
    }

    interface Clock {
        long nanoTime();
    }

    static final int SLICE_BYTES = 8 * 1024;
    /** A quarter of a 60 Hz frame. */
    static final long FRAME_BUDGET_NANOS = 4_000_000L;

    private final byte[] mSlice;
    private final Clock mClock;
    private int mLastBytes;

    TerminalOutputDrain() {
        this(SLICE_BYTES, System::nanoTime);
    }

    TerminalOutputDrain(int sliceBytes, Clock clock) {
        mSlice = new byte[Math.max(1, sliceBytes)];
        mClock = clock;
    }

    /** Bytes the last {@link #drain} or {@link #drainAll} passed to the sink. */
    int getLastBytes() {
        return mLastBytes;
    }

    /**
     * Passes slices to [sink] until the source is empty or [budgetNanos] are spent (always at
     * least one slice). Returns whether bytes may remain: then call it again from a new message.
     */
    boolean drain(Source source, Sink sink, long budgetNanos) {
        mLastBytes = 0;
        long start = mClock.nanoTime();
        while (true) {
            int read = source.read(mSlice);
            if (read <= 0) return false;
            sink.accept(mSlice, read);
            mLastBytes += read;
            // A short slice emptied the queue; more output posts a message of its own.
            if (read < mSlice.length) return false;
            if (mClock.nanoTime() - start >= budgetNanos) return true;
        }
    }

    /** Passes everything to [sink], as before the process exit is printed. */
    int drainAll(Source source, Sink sink) {
        int total = 0;
        while (true) {
            int read = source.read(mSlice);
            if (read <= 0) break;
            sink.accept(mSlice, read);
            total += read;
        }
        mLastBytes = total;
        return total;
    }
}
