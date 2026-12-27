package com.fongmi.android.tv.diagnostics;

import java.io.File;
import java.io.RandomAccessFile;
import java.nio.MappedByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicLong;
import java.util.regex.Pattern;

/**
 * What the app was doing when its process died: the screen in front and the source-plugin calls still
 * running. A native crash runs no Java handler and, below Android 12, leaves no tombstone the app may
 * read (TCL, Android 11, 2026-11-10: two SIGSEGV exits with nothing before them in the log), and the log
 * names a plugin call only once it has returned.
 *
 * The state sits in a small memory-mapped file: a change is a memory write, and the pages outlive the
 * process. The next launch reads it before starting its own.
 */
public final class CrashTrail {

    static final int SIZE = 1024;
    private static final int MAX_CALLS = 8;
    private static final Pattern NAME = Pattern.compile("[^A-Za-z0-9_.$-]");
    private static final Pattern KEY = Pattern.compile("[^0-9a-f]");
    // Between a call into a plugin package and which file that is: "csp_X.new#1a2b3c4d5e6f@time".
    private static final char PACK = '#';
    /**
     * Characters of a package file's SHA-256 that name it, here and in plugin_package. Builds up to 3.8.1 wrote eight
     * characters made from the package's address instead: read for the next launch, never told in the log.
     */
    public static final int FINGERPRINT = 12;
    // Threads and address space are read again at most this often.
    private static final long LOAD_EVERY_MS = 1_000;
    private static final Pattern ENCODED = Pattern.compile("at=\\d+ screen=\\S* calls=\\d+( mem=\\S+)?( load=\\S+)?( [^\\s=]+)?");

    private static final State STATE = new State();
    private static final AtomicLong SAMPLED = new AtomicLong();
    private static MappedByteBuffer map;
    private static volatile String left = "";

    private CrashTrail() {
    }

    /** Reads what the previous process left, then starts this one's. */
    static synchronized void install(File file) {
        if (map != null) return;
        try (RandomAccessFile raf = new RandomAccessFile(file, "rw")) {
            if (raf.length() != SIZE) raf.setLength(SIZE);
            MappedByteBuffer mapped = raf.getChannel().map(FileChannel.MapMode.READ_WRITE, 0, SIZE);
            byte[] bytes = new byte[SIZE];
            mapped.get(bytes);
            left = decode(bytes);
            map = mapped;
            store();
        } catch (Throwable ignored) {
            // Diagnostics only: a full or read-only disk must not stop the app.
        }
    }

    /** A source-plugin call starts; pass the result to {@link #end}. */
    public static long begin(String what) {
        return begin(what, "");
    }

    /**
     * The same for a call that runs a plugin package's own start-up (JarLoader: its entry, a source class being made
     * or initialised). {@code pack} names the file really loaded ({@link #FINGERPRINT}; "" when it could not be read):
     * the same class name is in many packages, and an address gives another file from one day to the next.
     */
    public static long begin(String what, String pack) {
        long now = System.currentTimeMillis();
        sample(now);
        long token = STATE.begin(what, pack, now);
        store();
        return token;
    }

    /** How full the process is: a 32-bit one also ends when its threads or its address space run out. */
    private static void sample(long now) {
        long last = SAMPLED.get();
        if (now >= last && now - last < LOAD_EVERY_MS || !SAMPLED.compareAndSet(last, now)) return;
        try {
            STATE.load(ProcessLoad.brief(), now);
        } catch (Throwable ignored) {
            // A call into a plugin must not fail over its diagnostics.
        }
    }

    public static void end(long token) {
        if (STATE.end(token)) store();
    }

    public static void screen(String name) {
        if (STATE.screen(name)) store();
    }

    /** The system asked the app to free memory (onTrimMemory level, or "low"), with what was still free. */
    static void memory(String level, long availMb) {
        long now = System.currentTimeMillis();
        sample(now);
        STATE.memory(level, availMb, now);
        store();
    }

    /** What the previous process was doing, as ages at the time it died; empty if nothing was left. */
    static String left(long exitTime) {
        return describe(left, exitTime);
    }

    /** The suffix of a source class being created (JarLoader): "csp_X.new". */
    public static final String CREATING = ".new";
    /** A plugin package's own entry (JarLoader). */
    public static final String ENTRY = "jar.init";

    /** The previous process's trail as it was last written; empty if nothing was left. */
    static String leftRaw() {
        return left;
    }

    /** When that trail was last written, or -1. */
    static long writtenAt(String encoded) {
        if (!ENCODED.matcher(encoded).matches()) return -1;
        return Long.parseLong(encoded.split(" ")[0].substring(3));
    }

    /** A source class whose creation was under way, and its package ("" in a trail that names none). */
    public record Creating(String api, String pack) {
    }

    /** The source classes whose creation was still under way in that trail; the same class of two packages is two. */
    static List<Creating> creating(String encoded) {
        List<Creating> classes = new ArrayList<>();
        if (!ENCODED.matcher(encoded).matches()) return classes;
        String list = encoded.substring(encoded.lastIndexOf(' ') + 1);
        for (Call call : calls(list)) {
            if (call.name().length() <= CREATING.length() || !call.name().endsWith(CREATING)) continue;
            Creating found = new Creating(call.name().substring(0, call.name().length() - CREATING.length()), call.pack());
            if (!classes.contains(found)) classes.add(found);
        }
        return classes;
    }

    /** One call of the list, "name#pack@time" (the pack only where a package is known). */
    private record Call(String name, String pack, long since) {
    }

    private static List<Call> calls(String list) {
        List<Call> calls = new ArrayList<>();
        for (String call : list.split(",")) {
            int split = call.lastIndexOf('@');
            if (split <= 0) continue;
            int mark = call.indexOf(PACK);
            boolean named = mark > 0 && mark < split;
            String pack = named ? call.substring(mark + 1, split) : "";
            try {
                long since = Long.parseLong(call.substring(split + 1));
                // A write cut short leaves the new text over the end of the old one: what neither wrote is no entry, and
                // no class is left out for it.
                if (since >= 0 && (!named || pack.matches("[0-9a-f]+"))) calls.add(new Call(call.substring(0, named ? mark : split), pack, since));
            } catch (NumberFormatException ignored) {
                // No time after the name.
            }
        }
        return calls;
    }

    /** Calls still running when the previous process ended, for systems that keep no exit records. */
    static boolean leftCalls() {
        return ENCODED.matcher(left).matches() && !left.contains(" calls=0");
    }

    private static synchronized void store() {
        MappedByteBuffer target = map;
        if (target == null) return;
        try {
            byte[] bytes = STATE.encode(System.currentTimeMillis()).getBytes(StandardCharsets.UTF_8);
            int length = Math.min(bytes.length, SIZE - 2);
            target.put(0, (byte) (length >> 8));
            target.put(1, (byte) length);
            for (int i = 0; i < length; i++) target.put(2 + i, bytes[i]);
        } catch (Throwable ignored) {
        }
    }

    static String decode(byte[] bytes) {
        if (bytes.length < 2) return "";
        int length = ((bytes[0] & 0xff) << 8) | (bytes[1] & 0xff);
        if (length <= 0 || length > bytes.length - 2) return "";
        String text = new String(bytes, 2, length, StandardCharsets.UTF_8);
        // A write cut short by the crash itself is not worth reporting.
        return ENCODED.matcher(text).matches() ? text : "";
    }

    static String describe(String encoded, long exitTime) {
        if (!ENCODED.matcher(encoded).matches()) return "";
        String[] parts = encoded.split(" ");
        long at = Long.parseLong(parts[0].substring(3));
        if (exitTime < 0) exitTime = at;
        StringBuilder text = new StringBuilder("idle=").append(Math.max(0, exitTime - at)).append("ms ")
                .append(parts[1]).append(' ').append(parts[2]);
        String memory = "", load = "", list = "";
        for (int i = 3; i < parts.length; i++) {
            if (parts[i].startsWith("mem=")) memory = describeMemory(parts[i].substring(4), exitTime);
            else if (parts[i].startsWith("load=")) load = describeLoad(parts[i].substring(5), exitTime);
            else list = parts[i];
        }
        if (!list.isEmpty()) text.append(' ').append(describeCalls(list, exitTime));
        return text.append(memory).append(load).toString();
    }

    /** The threads and the address space at the last look, and how long before the end that was. */
    private static String describeLoad(String value, long exitTime) {
        int slash = value.indexOf('/'), split = value.lastIndexOf('@');
        if (slash <= 0 || split <= slash) return "";
        try {
            long age = Math.max(0, exitTime - Long.parseLong(value.substring(split + 1)));
            return " threads=" + value.substring(0, slash) + ":" + age + "ms vm=" + value.substring(slash + 1, split) + "MB";
        } catch (NumberFormatException e) {
            return "";
        }
    }

    /** "none", or the last trim level with its age and the memory still free then. */
    private static String describeMemory(String value, long exitTime) {
        if (value.equals("none")) return " trim=none";
        int slash = value.indexOf('/'), split = value.lastIndexOf('@');
        if (slash <= 0 || split <= slash) return "";
        try {
            long age = Math.max(0, exitTime - Long.parseLong(value.substring(split + 1)));
            return " trim=" + value.substring(0, slash) + ":" + age + "ms avail=" + value.substring(slash + 1, split) + "MB";
        } catch (NumberFormatException e) {
            return "";
        }
    }

    private static String describeCalls(String list, long exitTime) {
        List<String> calls = new ArrayList<>();
        for (Call call : calls(list)) {
            // An older build's key was made from the package's address and names no file: not for the log.
            String pack = call.pack().length() == FINGERPRINT ? PACK + call.pack() : "";
            calls.add(call.name() + pack + ":" + Math.max(0, exitTime - call.since()) + "ms");
        }
        return String.join(",", calls);
    }

    /** The trail itself, apart from where it is kept. */
    static final class State {
        private final Map<Long, String> calls = new LinkedHashMap<>();
        private String screen = "";
        private String memory = "none";
        private String load = "";
        private long next;

        synchronized long begin(String what, long now) {
            return begin(what, "", now);
        }

        synchronized long begin(String what, String pack, long now) {
            long token = ++next;
            String key = KEY.matcher(pack == null ? "" : pack).replaceAll("");
            if (key.length() > FINGERPRINT) key = key.substring(0, FINGERPRINT);
            calls.put(token, name(what) + (key.isEmpty() ? "" : PACK + key) + "@" + now);
            return token;
        }

        synchronized boolean end(long token) {
            return calls.remove(token) != null;
        }

        synchronized boolean screen(String name) {
            String value = name(name);
            if (value.equals(screen)) return false;
            screen = value;
            return true;
        }

        synchronized void memory(String level, long availMb, long now) {
            memory = name(level) + "/" + availMb + "@" + now;
        }

        /**
         * Threads and MB of address space, "212/3480". "" when they could not be read, which is what happens when the
         * open files or the memory have run out: the last ones stay then, and their age says how old they are.
         */
        synchronized void load(String threadsAndMb, long now) {
            if (!threadsAndMb.isEmpty()) load = threadsAndMb + "@" + now;
        }

        /**
         * The newest calls are listed; the count says how many ran in all. A package's entry and a class being made
         * stay listed whatever began after them: a search starts dozens of calls at once, and the next launch looks
         * for the class that ended the process.
         */
        synchronized String encode(long now) {
            StringBuilder text = new StringBuilder("at=").append(now).append(" screen=").append(screen).append(" calls=").append(calls.size())
                    .append(" mem=").append(memory);
            if (!load.isEmpty()) text.append(" load=").append(load);
            if (calls.isEmpty()) return text.toString();
            List<String> newest = new ArrayList<>(calls.values());
            for (int i = 0; newest.size() > MAX_CALLS && i < newest.size(); ) {
                if (starting(newest.get(i))) i++;
                else newest.remove(i);
            }
            if (newest.size() > MAX_CALLS) newest = newest.subList(newest.size() - MAX_CALLS, newest.size());
            return text.append(' ').append(String.join(",", newest)).toString();
        }

        private static boolean starting(String call) {
            int mark = call.indexOf(PACK);
            String what = call.substring(0, mark >= 0 ? mark : call.lastIndexOf('@'));
            return what.equals(ENTRY) || what.endsWith(CREATING);
        }

        private static String name(String value) {
            String name = NAME.matcher(value == null ? "" : value).replaceAll("");
            return name.length() > 40 ? name.substring(0, 40) : name;
        }
    }
}
