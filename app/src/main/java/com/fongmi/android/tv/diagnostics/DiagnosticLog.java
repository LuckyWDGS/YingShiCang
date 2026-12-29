package com.fongmi.android.tv.diagnostics;

import android.content.Context;
import android.os.Process;
import java.io.File;
import java.io.IOException;
import java.time.Instant;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;

/** Bounded, asynchronous diagnostics. Never uses the player network client. */
public final class DiagnosticLog {
    public static final long MAX_BYTES = 10_000_000L;
    private static final String CRASH_EXIT_SEEN = "ysc_crash_exit_seen";
    private static volatile RingLog store;
    private static volatile File crashMarker;
    private static final ThreadPoolExecutor WRITER = new ThreadPoolExecutor(1, 1, 30, TimeUnit.SECONDS,
            new ArrayBlockingQueue<>(256), r -> new Thread(r, "diagnostics-writer"), new ThreadPoolExecutor.DiscardPolicy());
    private DiagnosticLog() {}
    public static synchronized void install(Context context) {
        if (store != null) return;
        // The upstream crash UI runs in another process. Keep a single file owner.
        // Below Android 9 too: a P2P film's process put an empty crash trail in place of the main one's.
        if (!StartupGuard.mainProcess()) return;
        try { store = new RingLog(new File(context.getFilesDir(), "diagnostics"), MAX_BYTES); }
        catch (IOException ignored) { return; }
        crashMarker = new File(context.getFilesDir(), "diagnostics-crash-pending");
        CrashTrail.install(new File(context.getFilesDir(), "diagnostics-trail"));
        NativeWatch.start();
        Thread.UncaughtExceptionHandler previous = Thread.getDefaultUncaughtExceptionHandler();
        Thread.setDefaultUncaughtExceptionHandler((thread, error) -> {
            // Bounded emergency write; preserve the platform/upstream crash handler.
            try {
                append("uncaught", crashSummary(error));
                requestUpload(AutoUploadState.CRASH);
                if (ProcessLoad.exhausted(error)) append("out_of_memory", ProcessLoad.describe());
            } catch (Throwable unable) {
                // The memory may run out here as well, and the handler below still has to end the process.
            }
            if (previous != null) previous.uncaughtException(thread, error);
            else Process.killProcess(Process.myPid());
        });
        if (android.os.Build.VERSION.SDK_INT >= 30) WRITER.execute(() -> {
            boolean told = false;
            try {
                android.app.ActivityManager manager = context.getSystemService(android.app.ActivityManager.class);
                long seen = com.github.catvod.utils.Prefers.getLong(CRASH_EXIT_SEEN), newest = seen;
                // Sixteen: enough to count a day's ends for want of memory; only those after the last launch are logged.
                java.util.List<android.app.ApplicationExitInfo> exits = manager.getHistoricalProcessExitReasons(null, 0, 16);
                int lowMemory = 0;
                boolean newLowMemory = false;
                long dayAgo = System.currentTimeMillis() - 86_400_000L;
                // The trail is the last main process's: tell it with that process's exit, if it was not a normal one.
                android.app.ApplicationExitInfo last = null;
                for (android.app.ApplicationExitInfo exit : exits)
                    if (context.getPackageName().equals(exit.getProcessName()) && (last == null || exit.getTimestamp() > last.getTimestamp())) last = exit;
                told = last != null && last.getTimestamp() > seen && CrashTrail.endedAt(last.getTimestamp());
                for (android.app.ApplicationExitInfo exit : exits) {
                    boolean mine = context.getPackageName().equals(exit.getProcessName());
                    if (mine && exit.getReason() == android.app.ApplicationExitInfo.REASON_LOW_MEMORY && exit.getTimestamp() > dayAgo) {
                        lowMemory++;
                        newLowMemory |= exit.getTimestamp() > seen;
                    }
                    // An exit already logged by an earlier launch (each launch used to repeat the last three).
                    if (exit.getTimestamp() <= seen) continue;
                    // The system ended the app as not responding: uploaded by itself like a crash (user 2026-12-17).
                    if (mine && exit.getReason() == android.app.ApplicationExitInfo.REASON_ANR) requestUpload(AutoUploadState.ANR);
                    append("process_exit", "time=" + exit.getTimestamp() + " reason=" + exit.getReason() + " status=" + exit.getStatus());
                    if (exit == last && told && abnormal(exit.getReason())) {
                        String trail = CrashTrail.left(exit.getTimestamp());
                        if (!trail.isEmpty()) append("crash_context", "reason=" + exit.getReason() + " " + trail);
                        if (PluginDeaths.crashed(exit.getReason(), exit.getStatus())) {
                            String state = CrashTrail.leftNative(exit.getTimestamp());
                            append("crash_native", state.isEmpty() ? "look=none" : state);
                        }
                    }
                    // Where the main thread was: the system keeps the ANR's thread dump (Android 11+).
                    if (mine && exit.getReason() == android.app.ApplicationExitInfo.REASON_ANR) {
                        try {
                            String summary = AnrTraceSummary.summarize(exit.getTraceInputStream());
                            append("anr_trace", summary.isEmpty() ? "none" : LogSanitizer.clean(summary));
                        } catch (Exception unreadable) {
                            append("anr_trace", "unreadable " + unreadable.getClass().getSimpleName());
                        }
                    }
                    // Native (MPV/FFmpeg) crashes bypass the Java handler; mark them from the exit record.
                    if (mine && exit.getReason() == android.app.ApplicationExitInfo.REASON_CRASH_NATIVE && exit.getTimestamp() > seen) {
                        requestUpload(AutoUploadState.CRASH);
                        // Android 12+ keeps the tombstone: record the signal and the crashing thread's top frames.
                        if (android.os.Build.VERSION.SDK_INT >= 31) {
                            try {
                                String summary = NativeCrashSummary.summarize(exit.getTraceInputStream());
                                if (!summary.isEmpty()) append("native_crash", LogSanitizer.clean(summary));
                            } catch (Exception unreadable) {
                                append("native_crash", "unreadable " + unreadable.getClass().getSimpleName());
                            }
                        }
                    }
                    // The same without a crash record: only the signal is known, no stack.
                    String signal = mine ? PluginDeaths.crashSignal(exit.getReason(), exit.getStatus()) : "";
                    if (!signal.isEmpty()) {
                        requestUpload(AutoUploadState.CRASH);
                        append("native_crash", "kind=signal sig=" + signal);
                    }
                    newest = Math.max(newest, exit.getTimestamp());
                }
                if (newest > seen) com.github.catvod.utils.Prefers.put(CRASH_EXIT_SEEN, newest);
                // Three ends for want of memory within a day, one of them new: a TV that keeps losing the app.
                if (lowMemory >= 3 && newLowMemory) {
                    append("low_memory_exits", "count=" + lowMemory + " hours=24");
                    requestUpload(AutoUploadState.LOW_MEMORY);
                }
            } catch (Exception ignored) {}
            // Not there yet, or not to be had: what the process left is read once only.
            if (!told) lastRun(true);
        });
        // Older systems keep no exit records.
        else WRITER.execute(() -> lastRun(false));
    }

    /**
     * What was still running or in front, whatever ended the process. A crash on a thread a plugin left behind has no call
     * running (calls=0). {@code unrecorded}: every ending should have a record and this one has none, so the native state
     * is told for one behind another app too.
     */
    private static void lastRun(boolean unrecorded) {
        boolean busy = CrashTrail.leftCalls() || CrashTrail.inFront(CrashTrail.leftRaw());
        if (busy) append("last_run", CrashTrail.left(-1));
        String state = busy || unrecorded ? CrashTrail.leftNative(-1) : "";
        if (!state.isEmpty()) append("last_native", state);
    }
    /** Killed, out of memory, crashed (Java or native), not responding, failed to start, or over its resource limits. */
    static boolean abnormal(int reason) {
        return (reason >= 2 && reason <= 7) || reason == 9;
    }
    /**
     * Errors whose words the runtime writes, and which name code: a class, a method, an index. Any other text, an
     * IOException's or a plugin's, can hold a title, a file or an address.
     */
    private static final java.util.List<Class<? extends Throwable>> TOLD = java.util.List.of(NullPointerException.class, ClassCastException.class, IndexOutOfBoundsException.class,
            NegativeArraySizeException.class, ArithmeticException.class, OutOfMemoryError.class, StackOverflowError.class, LinkageError.class, ClassNotFoundException.class,
            NoSuchMethodException.class, NoSuchFieldException.class,
            IllegalStateException.class, SecurityException.class, android.os.RemoteException.class, android.view.WindowManager.BadTokenException.class);

    /** The type's own words are the runtime's; one a plugin or a library made of it has words of theirs. */
    private static boolean told(Throwable error) {
        String name = error.getClass().getName();
        // android.app: a foreground service that did not start in time, a broadcast or a service refused.
        if (name.startsWith("android.app.")) return true;
        return name.matches("(java|android|dalvik|libcore)\\..*") && TOLD.stream().anyMatch(type -> type.isInstance(error));
    }

    /** What the runtime says of code that went wrong begins like this, whoever's code it is. */
    private static final java.util.regex.Pattern OF_CODE = java.util.regex.Pattern.compile("Attempt to |length=|(?i:index)[ :]|begin |start |\\S+ cannot be cast to |divide by zero|No (virtual|static|direct|interface|instance|field)|"
            + "Failed resolution|Didn't find class|dlopen |pthread_create|stack size|Rejecting class|-?\\d+$");

    /** Thrown by a plugin in words of its own, although the type is the runtime's: IllegalStateException("Some Title"). */
    private static boolean ofPlugin(Throwable error) {
        for (StackTraceElement frame : error.getStackTrace()) {
            // Objects.requireNonNull(film, "Some Title") throws in the plugin's name.
            if (frame.getClassName().equals("java.util.Objects")) continue;
            return PluginCrashGuard.isPluginClass(frame.getClassName()) && !OF_CODE.matcher(error.getMessage()).lookingAt();
        }
        return false;
    }

    /** The message, when it names code; "" otherwise. One made from its cause (new IllegalStateException(error)) repeats that one's words. */
    private static String words(Throwable error) {
        String message = error.getMessage();
        if (message == null || !told(error) || ofPlugin(error)) return "";
        Throwable cause = error.getCause();
        for (int depth = 0; cause != null && depth < 8; depth++, cause = cause.getCause()) {
            String inner = cause.getMessage();
            if (inner != null && !inner.isEmpty() && (!told(cause) || ofPlugin(cause)) && message.contains(inner)) return "";
        }
        // Gson writes the value it was given behind its own words: IllegalStateException: Not a JSON Object: "…"
        String text = message.replaceFirst("(?s)(Not a JSON \\w+):.*", "$1").replaceAll("[A-Za-z][A-Za-z0-9+.-]*://\\S+", "[url]");
        // The runtime writes no Chinese: that is a title, or a sentence of the plugin's.
        return text.codePoints().anyMatch(c -> Character.UnicodeScript.of(c) == Character.UnicodeScript.HAN) ? "" : ": " + text;
    }

    /** Exception, top frames and a short cause chain, bounded so a crash cannot flood the log; its message only when it names code. */
    static String crashSummary(Throwable error) {
        StringBuilder text = new StringBuilder();
        Throwable current = error;
        for (int depth = 0; current != null && depth < 3; depth++, current = current.getCause()) {
            if (depth > 0) text.append(" | caused by ");
            text.append(current.getClass().getName()).append(words(current));
            StackTraceElement[] frames = current.getStackTrace();
            int count = Math.min(frames.length, depth == 0 ? 12 : 4);
            for (int i = 0; i < count; i++) text.append(" at ").append(frames[i]);
            if (frames.length > count) text.append(" ...").append(frames.length - count).append(" more");
            if (current.getCause() == current) break;
        }
        return text.toString();
    }

    public static void write(Context context, String event, String detail) {
        String safeEvent = LogSanitizer.clean(event);
        String safeDetail = LogSanitizer.clean(LogCompactor.compact(event, detail));
        WRITER.execute(() -> append(safeEvent, safeDetail));
    }
    private static void append(String event, String detail) {
        RingLog log = store;
        if (log == null) return;
        try { log.append(Instant.now() + "\t" + LogSanitizer.clean(event) + "\t" + LogSanitizer.clean(detail)); }
        catch (Exception ignored) { /* An unavailable disk must not break playback. */ }
    }
    /**
     * Adds {@code reason} to what waits for an automatic upload (AutoUploadState): sent 15s after this launch or the
     * next one. Synchronous and small: the crash handler calls it with the process about to end.
     */
    public static synchronized void requestUpload(String reason) {
        File marker = crashMarker;
        if (marker == null) return;
        String text = "";
        try { if (marker.isFile()) text = new String(java.nio.file.Files.readAllBytes(marker.toPath()), java.nio.charset.StandardCharsets.US_ASCII); }
        catch (Exception ignored) {}
        try (java.io.FileOutputStream out = new java.io.FileOutputStream(marker)) {
            out.write(AutoUploadState.add(text, reason).getBytes(java.nio.charset.StandardCharsets.US_ASCII));
        } catch (Exception ignored) {}
    }
    /** Present while a log still waits for automatic upload (AutoUploadState); null before {@link #install}. */
    public static File crashMarker() {
        return crashMarker;
    }
    public static RingLog store() throws IOException {
        if (store == null) throw new IOException("诊断日志暂不可用");
        return store;
    }
    public static long size(Context context) {
        try { return store().size(); } catch (IOException ignored) { return 0; }
    }
}
