package com.fongmi.android.tv.diagnostics;

import android.app.ActivityManager;
import android.app.ApplicationExitInfo;
import android.content.Context;
import android.os.Build;

import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/**
 * The source classes the previous process was creating when a native crash ended it (JarLoader leaves
 * them out afterwards). Only where the system says how the process ended (Android 11+): on older systems
 * a class left in the trail could as well belong to a process the user closed, and nothing is concluded.
 */
public final class PluginDeaths {

    // The exit record is written a moment after the trail's last change; a record further away is another process's.
    static final long SAME_DEATH_MS = 30_000;

    private PluginDeaths() {
    }

    public static Set<String> creating(Context context) {
        String trail = CrashTrail.leftRaw();
        List<String> names = CrashTrail.creating(trail);
        if (names.isEmpty() || Build.VERSION.SDK_INT < 30) return Collections.emptySet();
        ActivityManager manager = context.getSystemService(ActivityManager.class);
        ApplicationExitInfo last = null;
        for (ApplicationExitInfo exit : manager.getHistoricalProcessExitReasons(null, 0, 3)) {
            if (context.getPackageName().equals(exit.getProcessName()) && (last == null || exit.getTimestamp() > last.getTimestamp())) last = exit;
        }
        if (last == null || !ended(last.getReason() == ApplicationExitInfo.REASON_CRASH_NATIVE, CrashTrail.writtenAt(trail), last.getTimestamp())) return Collections.emptySet();
        return new LinkedHashSet<>(names);
    }

    /** A native crash, recorded just after the trail was last written. */
    static boolean ended(boolean nativeCrash, long trailAt, long exitAt) {
        return nativeCrash && trailAt > 0 && exitAt >= trailAt - 1_000 && exitAt - trailAt <= SAME_DEATH_MS;
    }
}
