package com.fongmi.android.tv.diagnostics;

import android.app.ActivityManager;
import android.app.ApplicationExitInfo;
import android.content.Context;
import android.os.Build;

import androidx.annotation.RequiresApi;

import java.util.Collections;
import java.util.List;

/**
 * The source classes the previous process was creating when a native crash ended it (JarLoader leaves
 * them out afterwards), each with the plugin package it was being made from. Only where the
 * system says how the process ended (Android 11+): on older systems a class left in the trail could as
 * well belong to a process the user closed, and nothing is concluded.
 */
public final class PluginDeaths {

    // The exit record is written a moment after the trail's last change; a record further away is another process's.
    static final long SAME_DEATH_MS = 30_000;

    private PluginDeaths() {
    }

    /**
     * The signal of a native crash the system recorded only as an ending by a signal (REASON_SIGNALED, 2), or "".
     * 44 of the 58 native crashes of real devices in the logs up to 3.8.1 came that way (a 32-bit TV 14 times in a day,
     * status=11), with no crash record and no stack, and none of them was counted. SIGKILL is left out: the system, a
     * cleaner app or the plugin itself may have sent it, and nothing says which.
     */
    static String crashSignal(int reason, int status) {
        if (reason != ApplicationExitInfo.REASON_SIGNALED) return "";
        return switch (status) {
            case 4 -> "SIGILL";
            case 5 -> "SIGTRAP";
            case 6 -> "SIGABRT";
            case 7 -> "SIGBUS";
            case 8 -> "SIGFPE";
            case 11 -> "SIGSEGV";
            default -> "";
        };
    }

    /** The process crashed in native code, whichever way the system wrote it down. */
    static boolean crashed(int reason, int status) {
        return reason == ApplicationExitInfo.REASON_CRASH_NATIVE || !crashSignal(reason, status).isEmpty();
    }

    public static List<CrashTrail.Creating> creating(Context context) {
        String trail = CrashTrail.leftRaw();
        List<CrashTrail.Creating> names = CrashTrail.creating(trail);
        if (names.isEmpty() || Build.VERSION.SDK_INT < 30) return Collections.emptyList();
        ApplicationExitInfo last = last(context);
        if (last == null || !ended(crashed(last.getReason(), last.getStatus()), CrashTrail.writtenAt(trail), last.getTimestamp())) return Collections.emptyList();
        return names;
    }

    /** How the last main process ended, as the system wrote it down. */
    @RequiresApi(30)
    private static ApplicationExitInfo last(Context context) {
        ActivityManager manager = context.getSystemService(ActivityManager.class);
        ApplicationExitInfo last = null;
        for (ApplicationExitInfo exit : manager.getHistoricalProcessExitReasons(null, 0, 3)) {
            if (context.getPackageName().equals(exit.getProcessName()) && (last == null || exit.getTimestamp() > last.getTimestamp())) last = exit;
        }
        return last;
    }

    /**
     * The process before this one crashed, in Java or in native code. Older systems (below Android 11) keep no record, and
     * on newer ones it may be missing: then it is an ending with a page of the app in front. Asked only for a page Android
     * brings back; one the user closed has none. A Java crash behind another app is not told: the crash screen's library
     * then ends the process by SIGKILL.
     */
    public static boolean crashed(Context context) {
        String trail = CrashTrail.leftRaw();
        if (Build.VERSION.SDK_INT < 30) return CrashTrail.inFront(trail);
        try {
            ApplicationExitInfo last = last(context);
            if (last != null) return crashed(last.getReason(), last.getStatus(), last.getTimestamp(), trail, CrashTrail.leftNativeRaw());
        } catch (RuntimeException unknown) {
            // The trail alone.
        }
        return CrashTrail.inFront(trail);
    }

    /** A record from before that process last wrote is an earlier one's (CrashTrail.endedAt, as the log judges it). */
    static boolean crashed(int reason, int status, long exitAt, String trail, String state) {
        if (!CrashTrail.endedAt(exitAt, trail, state)) return CrashTrail.inFront(trail);
        return reason == ApplicationExitInfo.REASON_CRASH || crashed(reason, status);
    }

    /** A native crash, recorded just after the trail was last written. */
    static boolean ended(boolean nativeCrash, long trailAt, long exitAt) {
        return nativeCrash && trailAt > 0 && exitAt >= trailAt - 1_000 && exitAt - trailAt <= SAME_DEATH_MS;
    }
}
