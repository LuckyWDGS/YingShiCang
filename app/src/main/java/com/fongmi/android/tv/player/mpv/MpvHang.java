package com.fongmi.android.tv.player.mpv;

import android.os.SystemClock;

import com.fongmi.android.tv.App;
import com.fongmi.android.tv.R;
import com.fongmi.android.tv.diagnostics.DiagnosticLog;
import com.fongmi.android.tv.diagnostics.MpvThreads;
import com.fongmi.android.tv.utils.Notify;
import com.fongmi.android.tv.utils.Task;
import com.github.catvod.utils.Path;

import java.io.File;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.StringJoiner;
import java.util.TreeMap;
import java.util.regex.Pattern;

import is.xyz.mpv.MPVLib;

/**
 * An MPV that hangs: the notice that films are played with Exo meanwhile and the line about it in the log, each once until
 * MPV has a film to play again. The app goes on without MPV, so the system keeps no record of what stood still; the line
 * says what can be seen from inside. That is the first words of what each part of MPV logged last and how many milliseconds
 * ago, and its threads: ART calls those that have come to Java "Thread-n", and shows the Java call one of them does not
 * return from, such as MediaCodec's. No thread names but MPV's own and those, no arguments, titles or addresses.
 */
public final class MpvHang implements MPVLib.LogObserver {

    private static final MpvHang INSTANCE = new MpvHang();
    private static final int MAX_PARTS = 8;
    private static final int MAX_FRAMES = 3;
    private static final Pattern PLAIN_WORD = Pattern.compile("[A-Za-z-]+");

    private static boolean logged;
    private static boolean told;

    // By the part of MPV, the one that spoke last at the end.
    private final Map<String, Words> lastWords = new LinkedHashMap<>();

    MpvHang() {
    }

    static void listen() {
        MPVLib.addLogObserver(INSTANCE);
    }

    /** @param waitingFor What MPV has been told in vain, or "start" for a film that is not given to it any more. */
    public static void log(String waitingFor) {
        if (logged) return;
        logged = true;
        String lastWords = INSTANCE.lastWords(SystemClock.elapsedRealtime());
        Task.execute(() -> DiagnosticLog.write(App.get(), "mpv_not_responding", "waiting_for=" + waitingFor + " " + lastWords + " threads=" + threads()));
    }

    public static void tell() {
        told = true;
        Notify.show(R.string.player_mpv_not_responding);
    }

    public static void tellOnce() {
        if (!told) tell();
    }

    /** A film has been started with Exo because MPV hangs. */
    public static void onFilmLeftToExo() {
        log("start");
        tellOnce();
    }

    /** MPV answers again, or anew, and has got a film. */
    public static void over() {
        logged = told = false;
    }

    /** MPV's log thread. */
    @Override
    public void logMessage(String prefix, int level, String text) {
        said(prefix, text, SystemClock.elapsedRealtime());
    }

    synchronized void said(String part, String text, long nowMs) {
        String words = firstWords(text);
        Words before = lastWords.remove(part);
        lastWords.put(part, new Words(words.isEmpty() && before != null ? before.text : words, nowMs));
        if (lastWords.size() > MAX_PARTS) lastWords.remove(lastWords.keySet().iterator().next());
    }

    synchronized String lastWords(long nowMs) {
        StringJoiner text = new StringJoiner(",", "said=", "");
        lastWords.forEach((part, words) -> text.add(part + ":" + words.text + "@" + (nowMs - words.atMs)));
        return text.toString();
    }

    /** The plain words a message begins with: what follows a colon, a quote or a digit may be an address or a title. */
    static String firstWords(String text) {
        StringBuilder words = new StringBuilder();
        for (String word : (text == null ? "" : text.trim()).split(" ", 6)) {
            if (words.length() + word.length() > 40 || !PLAIN_WORD.matcher(word).matches()) break;
            words.append(words.length() == 0 ? "" : "_").append(word);
        }
        return words.toString();
    }

    private static String threads() {
        Map<String, String> states = new TreeMap<>();
        File[] tasks = new File("/proc/self/task").listFiles();
        for (File task : tasks == null ? new File[0] : tasks) {
            states.put(Path.read(new File(task, "comm")).trim(), state(Path.read(new File(task, "stat")), Path.read(new File(task, "wchan")), Path.read(new File(task, "syscall"))));
        }
        return threads(states, Thread.getAllStackTraces());
    }

    static String threads(Map<String, String> states, Map<Thread, StackTraceElement[]> stacks) {
        Map<String, String> threads = new TreeMap<>();
        states.forEach((name, state) -> {
            if (MpvThreads.isNamed(name)) threads.put(name, state);
        });
        stacks.forEach((thread, frames) -> {
            if (isAttached(thread.getName(), frames)) threads.put(thread.getName(), states.getOrDefault(thread.getName(), "?") + frames(frames));
        });
        StringJoiner text = new StringJoiner(",");
        threads.forEach((name, thread) -> text.add(name + ":" + thread));
        return text.toString();
    }

    /** Whether a thread was not started in Java, and has no name of its own there. */
    private static boolean isAttached(String name, StackTraceElement[] frames) {
        return MpvThreads.isRenamed(name) && (frames.length == 0 || !frames[frames.length - 1].getClassName().equals("java.lang.Thread"));
    }

    private static String frames(StackTraceElement[] frames) {
        if (frames.length == 0) return "";
        StringJoiner text = new StringJoiner("<", "[", "]");
        for (int i = 0; i < Math.min(frames.length, MAX_FRAMES); i++) text.add(frames[i].getClassName() + "." + frames[i].getMethodName());
        return text.toString();
    }

    /** The letter the kernel gives a thread's state, and where in the kernel it waits, or at least the number of the system call. */
    static String state(String stat, String wchan, String syscall) {
        int name = stat.lastIndexOf(')');
        String letter = name < 0 || stat.length() < name + 3 ? "?" : stat.substring(name + 2, name + 3);
        String where = wchan.trim(), call = syscall.split(" ", 2)[0];
        if (!where.isEmpty() && !where.equals("0")) return letter + "/" + where;
        return call.matches("\\d+") ? letter + "/" + call : letter;
    }

    private record Words(String text, long atMs) {
    }
}
