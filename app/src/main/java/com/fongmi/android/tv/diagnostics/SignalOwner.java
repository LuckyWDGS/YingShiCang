package com.fongmi.android.tv.diagnostics;

import android.os.Build;

import com.fongmi.android.tv.App;

/**
 * The functions that handle a signal in this process (scripts/native/signals/signals.c, a read and nothing else): 0 is the
 * signal's default action, 1 ignored, -1 not told.
 */
final class SignalOwner {

    private static final boolean TRANSLATED = translated();
    private static final boolean LOADED = !TRANSLATED && load();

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

    private static boolean translated() {
        try {
            return translated(Build.SUPPORTED_ABIS[0], App.get().getApplicationInfo().nativeLibraryDir);
        } catch (RuntimeException unknown) {
            return false;
        }
    }

    /**
     * An x86 device that translates the package's ARM code (LDPlayer, some boxes). Every handler of the system is the
     * translator's there, and its threads may stop at a lock of its own while plugins start (LDPlayer 2026-12-28, 3.9.1
     * as well): a look that runs ARM code would join them.
     */
    static boolean translated(String processor, String libraries) {
        return processor.startsWith("x86") && libraries.substring(libraries.lastIndexOf('/') + 1).startsWith("arm");
    }

    /** What stands for the handlers where nobody is asked. */
    static String untold() {
        return TRANSLATED ? "kernel=translated" : "kernel=?";
    }

    static boolean available() {
        return LOADED;
    }

    /** What the last sigaction() asked for: behind the runtime's own handler where the runtime has claimed the signal. */
    static native long chained(int signal);

    /** What the kernel calls. */
    static native long kernel(int signal);
}
