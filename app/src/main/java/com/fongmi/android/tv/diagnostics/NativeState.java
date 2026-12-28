package com.fongmi.android.tv.diagnostics;

import com.fongmi.android.tv.BuildConfig;

import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.IntToLongFunction;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.LongStream;

/**
 * The process's native side: who handles which signal, the threads that hold a crash signal back, and the libraries with
 * code in memory that are not the system's. 44 endings by SIGSEGV on eight devices (2026-12-23 to 28) left no stack and
 * no crash record, and nothing said which plugin libraries had been there or why the system's crash reporter had not
 * heard of them. File names and numbers only.
 */
final class NativeState {

    /** ILL, TRAP, ABRT, BUS, FPE, SEGV: the system's crash reporter handles each of them in a sound process. */
    private static final int[] FATAL = {4, 5, 6, 7, 8, 11};
    private static final int SEGV = 11, SIGNALS = 64;
    private static final int MAX_NAME = 48, MAX_LIBS = 1_200, MAX_OWN = 400, MAX_SIGNALS = 500;
    private static final Pattern NAME = Pattern.compile("[^A-Za-z0-9_.+-]");
    private static final Pattern RUN = Pattern.compile("[A-Za-z0-9]{8,}");
    private static final Pattern SPACES = Pattern.compile(" +");
    private static final Pattern PACKAGE = Pattern.compile("[A-Za-z][A-Za-z0-9_]*(\\.[A-Za-z0-9_]+)+-.*");

    private NativeState() {
    }

    /** A stretch of memory; runs: the processor may run code from it. */
    record Code(long start, long end, boolean runs, String path) {
        boolean holds(long address) {
            return holdsAny(start, end, new long[]{address});
        }
    }

    /** One look, or "" when the memory map cannot be read. Tens of milliseconds: never on a thread somebody waits for. */
    static String read() {
        // The handlers first: the library of one set by now is in the map read after it, unless it is really gone.
        boolean told = SignalOwner.available();
        long[] kernel = new long[SIGNALS + 1], chained = new long[SIGNALS + 1];
        for (int signal = 1; told && signal <= SIGNALS; signal++) {
            kernel[signal] = SignalOwner.kernel(signal);
            chained[signal] = SignalOwner.chained(signal);
        }
        List<Code> code;
        try (InputStream maps = new FileInputStream("/proc/self/maps")) {
            code = code(maps, LongStream.concat(LongStream.of(kernel), LongStream.of(chained)).filter(address -> address != -1 && Long.compareUnsigned(address, 1) > 0).distinct().toArray());
        } catch (IOException | RuntimeException unreadable) {
            return "";
        }
        if (code.isEmpty()) return "";
        return (told ? signals(code, signal -> kernel[signal], signal -> chained[signal]) : "kernel=?") + " " + blocked(new File("/proc/self/task")) + " " + libraries(code, BuildConfig.APPLICATION_ID);
    }

    /**
     * The lines of /proc/self/maps that may be run, and those that hold one of the wanted addresses: an emulator that
     * translates ARM code maps an ARM library, and with it the handler it set, as data. A text for those alone, one of
     * several thousand lines in twenty.
     */
    static List<Code> code(InputStream maps, long... wanted) throws IOException {
        List<Code> found = new ArrayList<>();
        byte[] buffer = new byte[16_384], line = new byte[1_024];
        int length = 0;
        for (int read; (read = maps.read(buffer)) != -1; ) for (int i = 0; i < read; i++) {
            if (buffer[i] != '\n') {
                if (length < line.length) line[length++] = buffer[i];
                continue;
            }
            Code one = code(line, length, wanted);
            if (one != null) found.add(one);
            length = 0;
        }
        return found;
    }

    /** "7f1a000-7f1b000 r-xp 00001000 fe:00 1234    /data/app/x/lib/arm64/libmpv.so (deleted)" */
    private static Code code(byte[] line, int length, long[] wanted) {
        long start = 0, end = 0;
        int at = 0;
        for (; at < length && line[at] != '-'; at++) start = start << 4 | hex(line[at]);
        for (at++; at < length && line[at] != ' '; at++) end = end << 4 | hex(line[at]);
        if (at + 4 >= length || end == 0) return null;
        boolean runs = line[at + 3] == 'x';
        if (!runs && !holdsAny(start, end, wanted)) return null;
        String[] parts = SPACES.split(new String(line, 0, length, StandardCharsets.UTF_8), 6);
        return new Code(start, end, runs, parts.length < 6 ? "" : parts[5].trim());
    }

    private static int hex(byte digit) {
        return digit <= '9' ? digit & 15 : (digit & 15) + 9;
    }

    private static boolean holdsAny(long start, long end, long[] wanted) {
        for (long address : wanted) if (Long.compareUnsigned(address, start) >= 0 && Long.compareUnsigned(address, end) < 0) return true;
        return false;
    }

    /**
     * kernel=: the library of the function the kernel calls, with its signals. chain=: where sigaction() tells another
     * one, which the runtime's own calls behind it (only that one does: another kernel handler need not). A crash signal
     * without a handler stands under default or ignored, one that could not be asked about under "?"; "unmapped" is a
     * handler whose library is no longer there, "anon" one in memory that belongs to no file.
     */
    static String signals(List<Code> code, IntToLongFunction kernel, IntToLongFunction chained) {
        Map<String, List<Integer>> called = new LinkedHashMap<>(), behind = new LinkedHashMap<>();
        for (int signal = 1; signal <= SIGNALS; signal++) {
            long real = kernel.applyAsLong(signal), asked = chained.applyAsLong(signal);
            boolean fatal = fatal(signal);
            // KILL and STOP have no handler, nor do most others; only for a crash signal is that worth telling.
            if (real == -1 ? fatal : fatal || Long.compareUnsigned(real, 1) > 0) called.computeIfAbsent(owner(code, real), key -> new ArrayList<>()).add(signal);
            if (asked != real && (asked != -1 && real != -1 || fatal)) behind.computeIfAbsent(owner(code, asked), key -> new ArrayList<>()).add(signal);
        }
        return "kernel=" + owners(called) + " chain=" + owners(behind);
    }

    private static boolean fatal(int signal) {
        for (int one : FATAL) if (one == signal) return true;
        return false;
    }

    private static String owners(Map<String, List<Integer>> owners) {
        StringBuilder text = new StringBuilder();
        for (Map.Entry<String, List<Integer>> owner : owners.entrySet()) {
            if (text.length() > 0) text.append(';');
            text.append(owner.getKey()).append(':');
            for (int i = 0; i < owner.getValue().size(); i++) text.append(i > 0 ? "," : "").append(owner.getValue().get(i));
        }
        return text.length() == 0 ? "none" : cut(text.toString(), MAX_SIGNALS);
    }

    private static String owner(List<Code> code, long address) {
        if (address == -1) return "?";
        if (address == 0) return "default";
        if (address == 1) return "ignored";
        for (Code one : code) if (one.holds(address)) return one.path().startsWith("/") ? name(one.path()) : "anon";
        return "unmapped";
    }

    /** blocked=2:pool-thread: threads on which SIGSEGV is held back. A fault there ends the process without the reporter. */
    static String blocked(File tasks) {
        File[] threads = tasks.listFiles();
        if (threads == null) return "blocked=?";
        List<String> names = new ArrayList<>();
        int read = 0;
        byte[] buffer = new byte[4_096];
        for (File thread : threads) {
            String status = ProcessLoad.status(new File(thread, "status"), buffer);
            if (!status.isEmpty()) read++;
            if (blocks(status, SEGV)) names.add(ProcessLoad.family(comm(status)));
        }
        // A thread may end between the two; none at all is no answer (no open file left).
        if (read == 0) return "blocked=?";
        return "blocked=" + names.size() + (names.isEmpty() ? "" : ":" + String.join(",", names.stream().distinct().sorted().limit(6).toList()));
    }

    /** SigBlk: the signals held back on this thread, a bit each, signal 1 the lowest. */
    static boolean blocks(String status, int signal) {
        int at = status.indexOf("\nSigBlk:");
        if (at < 0) return false;
        int end = status.indexOf('\n', at + 1);
        try {
            return (Long.parseUnsignedLong(status.substring(at + 8, end < 0 ? status.length() : end).trim(), 16) >>> (signal - 1) & 1) == 1;
        } catch (NumberFormatException unreadable) {
            return false;
        }
    }

    private static String comm(String status) {
        int end = status.indexOf('\n');
        return status.startsWith("Name:") && end > 5 ? status.substring(5, end).trim() : "";
    }

    /**
     * libs=: files with code in memory that are neither the system's nor the app's, a plugin's first of all. own=: the
     * app's own. anon=: code that belongs to no file (a packer's, or a library unpacked in memory), the runtime's left out.
     */
    static String libraries(List<Code> code, String app) {
        Map<String, Integer> others = new LinkedHashMap<>(), own = new LinkedHashMap<>();
        Set<String> seen = new HashSet<>();
        int anon = 0;
        long bytes = 0;
        for (Code one : code) {
            String path = one.path();
            if (!one.runs() || runtime(path)) continue;
            if (path.isEmpty() || path.startsWith("[")) {
                anon++;
                bytes += one.end() - one.start();
                continue;
            }
            // One file may be in memory in several pieces, one after the other.
            if (!brought(path) || !seen.add(path)) continue;
            // Python unpacks its own parts beside the app's data, a dozen of them.
            if (path.contains("/chaquopy/")) own.merge("chaquopy", 1, Integer::sum);
            else (path.contains("/" + app + "-") ? own : others).merge(name(path), 1, Integer::sum);
        }
        return "libs=" + names(others, MAX_LIBS) + " own=" + names(own, MAX_OWN) + " anon=" + anon + "/" + bytes / 1024 + "KB";
    }

    private static String names(Map<String, Integer> files) {
        List<String> names = new ArrayList<>();
        for (Map.Entry<String, Integer> file : files.entrySet()) names.add(file.getValue() > 1 ? file.getKey() + "*" + file.getValue() : file.getKey());
        return String.join(",", names);
    }

    private static String names(Map<String, Integer> files, int most) {
        int count = 0;
        for (int number : files.values()) count += number;
        return count == 0 ? "0" : count + ":" + cut(names(files), most);
    }

    /** Code the runtime makes or maps itself: compiled methods, its cache, the kernel's own page. */
    private static boolean runtime(String path) {
        if (path.contains("dalvik") || path.contains("jit-cache") || path.contains("jit-zygote-cache") || path.startsWith("[v") || path.startsWith("[sigpage") || path.startsWith("[uprobes")) return true;
        String file = file(path);
        return file.endsWith(".odex") || file.endsWith(".oat") || file.endsWith(".art") || file.endsWith(".vdex") || file.endsWith(".dex") || file.endsWith(".jar");
    }

    /** Not part of the system: from an app's folder, a card, or memory only. Makers have partitions of their own names. */
    private static boolean brought(String path) {
        return path.startsWith("/data/") && !path.startsWith("/data/misc/") || path.startsWith("/mnt/") || path.startsWith("/storage/") || path.startsWith("/memfd:") || path.startsWith("/dev/");
    }

    private static String file(String path) {
        return path.endsWith(" (deleted)") ? path.substring(0, path.length() - 10) : path;
    }

    /**
     * The file's name alone, what may be a number or a key in it cut to its first letters: a live source's library is kept
     * under the last part of its address (TVBus), and a packer names each copy anew (.wexlib#). A library inside a package
     * (WebView's) goes by the package: base.apk says nothing.
     */
    static String name(String path) {
        String[] parts = file(path).split("/");
        String name = parts.length == 0 ? "" : parts[parts.length - 1];
        if (name.endsWith(".apk") && parts.length > 1 && PACKAGE.matcher(parts[parts.length - 2]).matches()) name = parts[parts.length - 2].substring(0, parts[parts.length - 2].indexOf('-')) + ".apk";
        name = NAME.matcher(name.replace(':', '.')).replaceAll("");
        if (brought(path)) name = shorten(name);
        if (name.length() > MAX_NAME) name = name.substring(0, MAX_NAME);
        return name.isEmpty() ? "unnamed" : name;
    }

    /** A run of eight letters and digits, or of twenty-four letters, may be a number, a key or a random name: its first six and "#". */
    private static String shorten(String name) {
        Matcher run = RUN.matcher(name);
        StringBuffer text = new StringBuffer();
        while (run.find()) {
            String word = run.group();
            boolean plain = word.length() < 24 && word.chars().noneMatch(Character::isDigit);
            run.appendReplacement(text, plain ? word : word.substring(0, 6) + "#");
        }
        return run.appendTail(text).toString();
    }

    /** At a comma, with a sign that something is missing: the count before the list says how many there are. */
    private static String cut(String text, int most) {
        if (text.length() <= most) return text;
        int comma = text.lastIndexOf(',', most - 2);
        return text.substring(0, comma > 0 ? comma : most - 2) + ",+";
    }
}
