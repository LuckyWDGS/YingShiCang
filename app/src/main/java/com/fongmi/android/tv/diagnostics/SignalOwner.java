package com.fongmi.android.tv.diagnostics;

/**
 * The functions that handle a signal in this process (scripts/native/signals/signals.c, a read and nothing else): 0 is the
 * signal's default action, 1 ignored, -1 not told.
 */
final class SignalOwner {

    private static final boolean LOADED = load();

    private SignalOwner() {
    }

    private static boolean load() {
        try {
            System.loadLibrary("yscsignals");
            return true;
        } catch (Throwable missing) {
            // Diagnostics only: a package without the library still tells the libraries and the threads.
            return false;
        }
    }

    static boolean available() {
        return LOADED;
    }

    /** What the last sigaction() asked for: behind the runtime's own handler where the runtime has claimed the signal. */
    static native long chained(int signal);

    /** What the kernel calls. */
    static native long kernel(int signal);
}
