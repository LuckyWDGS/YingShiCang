package com.fongmi.android.tv.diagnostics;

import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * What the process holds when an OutOfMemoryError ends it. The error itself does not say whether the heap, the threads,
 * the memory maps or the open files ran out, nor whose they are: a phone with 7 GB of memory died three times on
 * "pthread_create failed" and bitmaps that could not be mapped (2026-12-19 to 21). Numbers and thread-name families
 * only; what cannot be read, which happens when open files are what ran out, is "?".
 */
final class ProcessLoad {

    private static final int FAMILIES = 8;

    private ProcessLoad() {
    }

    static boolean exhausted(Throwable error) {
        for (int depth = 0; error != null && depth < 8; depth++, error = error.getCause()) if (error instanceof OutOfMemoryError) return true;
        return false;
    }

    static String describe() {
        StringBuilder text = new StringBuilder();
        // One part at a time: the memory may run out here too, and what was read before that still counts.
        try {
            Runtime runtime = Runtime.getRuntime();
            text.append("heap=").append(mb(runtime.totalMemory() - runtime.freeMemory())).append('/').append(mb(runtime.maxMemory())).append("MB");
            String status = status();
            text.append(" threads=").append(field(status, "Threads"));
            text.append(" fds=").append(files()).append('/').append(fileLimit());
            text.append(" vm=").append(kbToMb(field(status, "VmSize"))).append("MB rss=").append(kbToMb(field(status, "VmRSS"))).append("MB");
            text.append(" native=").append(mb(android.os.Debug.getNativeHeapAllocatedSize())).append("MB");
            text.append(" maps=").append(maps());
            List<String> names = threadNames();
            text.append(" java=").append(names.size()).append(" names=").append(families(names));
        } catch (Throwable unable) {
            text.append(" stopped=").append(unable.getClass().getSimpleName());
        }
        return text.toString();
    }

    /** Threads and address space alone, "212/3480" (MB), or "" where they cannot be read: one small file, for the crash trail. */
    static String brief() {
        return brief(status());
    }

    static String brief(String status) {
        String threads = field(status, "Threads"), size = field(status, "VmSize");
        return threads.equals("?") || size.equals("?") ? "" : threads + "/" + kbToMb(size);
    }

    private static String status() {
        return status(new File("/proc/self/status"), new byte[4_096]);
    }

    /** A small file of /proc, or "" when it cannot be read. */
    static String status(File file, byte[] buffer) {
        int length = 0;
        try (InputStream in = new FileInputStream(file)) {
            for (int read; length < buffer.length && (read = in.read(buffer, length, buffer.length - length)) > 0; ) length += read;
            return new String(buffer, 0, length, StandardCharsets.US_ASCII);
        } catch (IOException | RuntimeException unreadable) {
            return "";
        }
    }

    /** The number behind a name in /proc/self/status ("VmRSS:	  123456 kB"). */
    static String field(String status, String name) {
        Matcher matcher = Pattern.compile("(?m)^" + name + ":\\s*(\\d+)").matcher(status);
        return matcher.find() ? matcher.group(1) : "?";
    }

    private static String files() {
        String[] open = new File("/proc/self/fd").list();
        return open == null ? "?" : String.valueOf(open.length);
    }

    private static String fileLimit() {
        try {
            return String.valueOf(android.system.Os.sysconf(android.system.OsConstants._SC_OPEN_MAX));
        } catch (RuntimeException | LinkageError unknown) {
            return "?";
        }
    }

    /** One line each; a process may have 65,530 by default. */
    private static String maps() {
        try (InputStream in = new FileInputStream("/proc/self/maps")) {
            return String.valueOf(lines(in));
        } catch (IOException | RuntimeException unreadable) {
            return "?";
        }
    }

    static int lines(InputStream in) throws IOException {
        byte[] buffer = new byte[16384];
        int count = 0;
        for (int read; (read = in.read(buffer)) != -1; ) for (int i = 0; i < read; i++) if (buffer[i] == '\n') count++;
        return count;
    }

    private static List<String> threadNames() {
        ThreadGroup group = Thread.currentThread().getThreadGroup();
        while (group.getParent() != null) group = group.getParent();
        Thread[] threads = new Thread[group.activeCount() + 64];
        int count = group.enumerate(threads, true);
        List<String> names = new ArrayList<>(count);
        for (int i = 0; i < count; i++) names.add(threads[i].getName());
        return names;
    }

    /** "OkHttp:210,pool-thread:180,…", the most numerous first. */
    static String families(List<String> names) {
        Map<String, Integer> counts = new LinkedHashMap<>();
        for (String name : names) counts.merge(family(name), 1, Integer::sum);
        return LogSummary.top(counts, FAMILIES);
    }

    /**
     * The first word of a thread's name without its numbers: pool-12-thread-3 is pool-thread. OkHttp puts the address
     * behind its own name and a name may be a host alone, so nothing behind the first word is told, nor a word with a dot.
     */
    static String family(String name) {
        int end = 0;
        while (end < name.length() && (name.charAt(end) < 128 && Character.isLetterOrDigit(name.charAt(end)) || name.charAt(end) == '-' || name.charAt(end) == '_')) end++;
        if (end < name.length() && name.charAt(end) == '.') return "other";
        String word = name.substring(0, end).replaceAll("[0-9]+", "").replaceAll("[-_]{2,}", "-").replaceAll("^[-_]+|[-_]+$", "");
        return word.isEmpty() ? "other" : word.substring(0, Math.min(24, word.length()));
    }

    private static long mb(long bytes) {
        return bytes / 1_048_576;
    }

    private static String kbToMb(String kb) {
        return kb.equals("?") ? kb : String.valueOf(Long.parseLong(kb) / 1024);
    }
}
