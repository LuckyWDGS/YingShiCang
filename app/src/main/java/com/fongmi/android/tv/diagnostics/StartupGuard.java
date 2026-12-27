package com.fongmi.android.tv.diagnostics;

import android.os.Build;

import com.fongmi.android.tv.App;
import com.fongmi.android.tv.BuildConfig;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;

/**
 * Stops a start-up crash loop. Two Android 15 phones (2026-11-17, 2026-11-21) died about a second after
 * every launch inside a source plugin's own packed native library (SIGABRT, a JNI call on null), 14 times;
 * each launch loaded the same configuration and the same plugin again, and both users got out only by
 * clearing the app's data. The app cannot repair a plugin, but it can stop loading it by itself.
 *
 * A configuration load arms the guard; staying alive 15s after the load, a failed load, or the app going
 * to the background disarms it. A process that ended while armed counts once. After two in a row the
 * configuration is no longer loaded automatically; a load the user asks for starts the count again.
 * Asked for while loading is paused, that load is one try: a process that ends during it leaves loading
 * paused at the very next launch. A TV on 2026-11-28 (Android 14, the same plugin crash) was paused as
 * designed, and each 重新加载 its user picked then took two more crashes, the second from an automatic
 * load, before the pause came back.
 * The state is a small file, written at once: a native crash runs no handler.
 *
 * A process ended on purpose is not a crash (Android 11+, where the system says how it ended): closed by
 * the user or the system at the user's request, stopped, or replaced by an installation. A Xiaomi TV on
 * 2026-11-28 (Android 14) had loading paused after two such endings within seconds of a load, and a
 * phone on 2026-12-06 was counted six times as it installed packages. The record has to be newer than
 * the moment the guard was armed, or it is another process's and the ending counts as before.
 */
public final class StartupGuard {

    static final int LIMIT = 2;
    static final long STABLE_MS = 15_000;

    /** An automatic load refused because the last launches did not survive it. */
    public static final class Paused extends IllegalStateException {
    }

    static final class State {
        int deaths;
        boolean armed;
        // The load in hand, or the last one, was asked for by the user while loading was paused.
        boolean retried;

        static State parse(String text) {
            State state = new State();
            String[] parts = text == null ? new String[0] : text.trim().split(" ");
            if (parts.length != 2 && !(parts.length == 3 && "1".equals(parts[2]))) return state;
            try {
                state.deaths = Math.max(0, Math.min(99, Integer.parseInt(parts[0])));
                state.armed = "1".equals(parts[1]);
                state.retried = parts.length == 3;
            } catch (NumberFormatException ignored) {
            }
            return state;
        }

        String encode() {
            return deaths + " " + (armed ? "1" : "0") + (retried ? " 1" : "");
        }

        /** A new process: the one before it ended while armed, or it did not. */
        void started() {
            started(false);
        }

        /** The same, when the system says how it ended: an ending asked for is not held against the load. */
        void started(boolean onPurpose) {
            if (armed && !onPurpose) deaths++;
            armed = false;
        }

        boolean paused() {
            return deaths >= LIMIT;
        }

        /** Paused again straight after a load the user asked for: asking once more will most likely end the same way. */
        boolean retryFailed() {
            return retried && paused();
        }

        void loading(boolean automatic) {
            if (!automatic) {
                // Asked for while paused: one death short of the limit, so ending the same way pauses at once.
                retried = paused();
                deaths = retried ? LIMIT - 1 : 0;
            }
            armed = true;
        }

        void disarm() {
            armed = false;
            retried = false;
        }

        void stable() {
            deaths = 0;
            armed = false;
            retried = false;
        }
    }

    private static State state = new State();
    private static File file;
    private static int generation;
    // Each load's own entry on the crash trail. A load that is replaced ends on its own thread after the new one began
    // (BaseConfig.load), and must not take the new one's entry with it.
    private static final ThreadLocal<Long> TRAIL = new ThreadLocal<>();

    private StartupGuard() {
    }

    /** Once per main process, before anything loads a configuration. */
    public static synchronized void install(File target) {
        if (file != null || !mainProcess()) return;
        file = target;
        try {
            if (target.isFile()) state = State.parse(new String(Files.readAllBytes(target.toPath()), StandardCharsets.UTF_8));
        } catch (Exception ignored) {
        }
        boolean armed = state.armed;
        int reason = armed ? endedOnPurpose(target.lastModified()) : -1;
        state.started(reason >= 0);
        store();
        if (armed && reason >= 0) DiagnosticLog.write(App.get(), "startup_guard", "ended_on_purpose reason=" + reason);
        else if (armed) DiagnosticLog.write(App.get(), "startup_guard", "ended_while_loading count=" + state.deaths + (state.paused() ? " paused" : "") + (state.retryFailed() ? " after_retry" : ""));
    }

    /** The system's reason when the last process was ended on purpose after the guard was armed, else -1. */
    private static int endedOnPurpose(long armedAt) {
        if (Build.VERSION.SDK_INT < 30) return -1;
        try {
            android.app.ActivityManager manager = App.get().getSystemService(android.app.ActivityManager.class);
            android.app.ApplicationExitInfo last = null;
            for (android.app.ApplicationExitInfo exit : manager.getHistoricalProcessExitReasons(null, 0, 3)) {
                if (BuildConfig.APPLICATION_ID.equals(exit.getProcessName()) && (last == null || exit.getTimestamp() > last.getTimestamp())) last = exit;
            }
            return last != null && onPurpose(last.getReason(), last.getTimestamp(), armedAt) ? last.getReason() : -1;
        } catch (Throwable unknown) {
            return -1;
        }
    }

    /**
     * ApplicationExitInfo reasons that are somebody's decision: REASON_PERMISSION_CHANGE (8),
     * REASON_USER_REQUESTED (10), REASON_USER_STOPPED (11), REASON_PACKAGE_STATE_CHANGE (15),
     * REASON_PACKAGE_UPDATED (16). The record is this ending's only when written after the guard was armed
     * (the two clocks are read a moment apart).
     */
    static boolean onPurpose(int reason, long exitAt, long armedAt) {
        boolean asked = reason == 8 || reason == 10 || reason == 11 || reason == 15 || reason == 16;
        return asked && armedAt > 0 && exitAt >= armedAt - 1_000;
    }

    public static synchronized boolean paused() {
        return state.paused();
    }

    /** Loading is paused because the load the user asked for after a pause ended the same way. */
    public static synchronized boolean retryFailed() {
        return state.retryFailed();
    }

    /** A configuration load begins; one the user asked for starts the count again. */
    public static synchronized void loading(boolean automatic) {
        generation++;
        state.loading(automatic);
        store();
        // On the crash trail too: a load that ends the process before any plugin call left no last_run (below
        // Android 11), and nothing said that it was the load. A catalog's line takes over from its catalog.
        leaveTrail();
        TRAIL.set(CrashTrail.begin("config.load"));
    }

    private static void leaveTrail() {
        Long entry = TRAIL.get();
        if (entry != null) CrashTrail.end(entry);
        TRAIL.remove();
    }

    /** The load failed in the ordinary way: nothing to hold against the configuration. */
    public static synchronized void failed() {
        generation++;
        state.disarm();
        store();
        leaveTrail();
    }

    /** The load finished; still being here in 15s clears the count. */
    public static synchronized void loaded() {
        leaveTrail();
        int expected = generation;
        App.post(() -> stable(expected), STABLE_MS);
    }

    /** No screen of the app is in front any more: an ending from here on is not a start-up crash. */
    public static synchronized void background() {
        if (!state.armed) return;
        state.disarm();
        store();
    }

    private static synchronized void stable(int expected) {
        if (expected != generation) return;
        boolean changed = state.armed || state.deaths > 0;
        state.stable();
        if (changed) store();
    }

    private static void store() {
        if (file == null) return;
        try {
            Files.write(file.toPath(), state.encode().getBytes(StandardCharsets.UTF_8));
        } catch (Exception ignored) {
            // Diagnostics-grade: a full disk must not stop the app.
        }
    }

    /** The crash screen runs in its own process; its start is not a restart of the app. */
    public static boolean mainProcess() {
        try {
            String name = Build.VERSION.SDK_INT >= 28 ? android.app.Application.getProcessName()
                    : new String(Files.readAllBytes(new File("/proc/self/cmdline").toPath()), StandardCharsets.UTF_8).trim().replace("\0", "");
            return name.isEmpty() || BuildConfig.APPLICATION_ID.equals(name);
        } catch (Exception unknown) {
            return true;
        }
    }
}
