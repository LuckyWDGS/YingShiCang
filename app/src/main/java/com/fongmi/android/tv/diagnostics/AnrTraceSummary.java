package com.fongmi.android.tv.diagnostics;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Reads where the main thread was from the trace the system kept when it ended the app as not responding
 * ({@code ApplicationExitInfo.getTraceInputStream()} for REASON_ANR, Android 11+: ART's thread dump as text).
 * Until 3.7.5 an ANR said only the screen and the source calls running (crash_context), never what the
 * main thread was doing (four devices on 2026-12-18..20). Kept: what kind of ANR it was, the main thread's
 * state and top frames (class, method, file and line), its native frames as library!function, and, when it
 * waited for a lock, the top frames of the thread holding it. No thread names (OkHttp names its threads
 * after the address it is fetching), paths, addresses or lock ids.
 * <p>
 * Of MPV, which two devices waited for in vain (2026-12), its own threads too, by the names it gives them: where the
 * packages hold no function names, as in libmpv.so, the place inside the library, to be looked up in the unstripped one
 * kept of each native build.
 */
public final class AnrTraceSummary {

    private static final int MAX_BYTES = 4 << 20;
    private static final int MAX_FRAMES = 16;
    private static final int MAX_NATIVE = 4;
    private static final int MAX_HOLDER = 8;
    private static final int MAX_KIND = 60;
    private static final int MAX_MPV = 8;
    private static final int MAX_MPV_FRAMES = 6;
    private static final String MPV_LIBRARY = "libmpv.so";
    private static final Pattern HEADER = Pattern.compile("^\".*\" .*\\btid=(\\d+) (\\w+)");
    private static final Pattern HELD = Pattern.compile("- waiting to lock <[^>]*> \\(a ([^)]+)\\) held by thread (\\d+)");
    private static final Pattern NATIVE = Pattern.compile("native: #\\d+ pc (\\S+)\\s+(\\S+)(?: \\((.*?)\\))?(?: \\(BuildId: [^)]*\\))?\\s*$");
    private static final Pattern NAMED = Pattern.compile("^\"([^\"]*)\" ");
    private static final Pattern KERNEL_STATE = Pattern.compile("\\| state=(\\w)");

    private AnrTraceSummary() {
    }

    /**
     * e.g. {@code kind=Input_dispatching_timed_out state=Blocked at a.B.c(B.java:3) | waits=java.lang.Object
     * holder=Native at d.E.f(E.java:9)}; empty when no main thread is in it.
     */
    public static String summarize(InputStream stream) throws IOException {
        if (stream == null) return "";
        return summarize(read(stream));
    }

    static String summarize(List<String> lines) {
        String kind = "";
        int main = -1;
        for (int i = 0; i < lines.size(); i++) {
            String line = lines.get(i);
            if (kind.isEmpty() && line.startsWith("Subject: ")) kind = kind(line.substring(9));
            if (line.startsWith("\"main\" ") && HEADER.matcher(line).find()) { main = i; break; }
        }
        if (main < 0) return "";
        Stack thread = thread(lines, main, MAX_FRAMES);
        StringBuilder text = new StringBuilder();
        if (!kind.isEmpty()) text.append("kind=").append(kind).append(' ');
        text.append("state=").append(thread.state);
        if (!thread.natives.isEmpty()) text.append(" native=").append(String.join(";", thread.natives));
        for (String frame : thread.frames) text.append(" at ").append(frame);
        if (thread.holder != null) {
            text.append(" | waits=").append(thread.lock);
            for (int i = main + 1; i < lines.size(); i++) {
                Matcher header = HEADER.matcher(lines.get(i));
                if (!header.find() || !header.group(1).equals(thread.holder)) continue;
                Stack holder = thread(lines, i, MAX_HOLDER);
                text.append(" holder=").append(holder.state);
                for (String frame : holder.frames) text.append(" at ").append(frame);
                break;
            }
        }
        appendMpv(lines, text);
        return text.toString();
    }

    private static void appendMpv(List<String> lines, StringBuilder text) {
        int threads = 0;
        for (int i = 0; i < lines.size() && threads < MAX_MPV; i++) {
            Matcher named = NAMED.matcher(lines.get(i));
            if (!named.find() || !MpvThreads.isMpvs(named.group(1))) continue;
            String state = "?";
            Matcher header = HEADER.matcher(lines.get(i));
            if (header.find()) state = header.group(2);
            List<String> natives = new ArrayList<>(), frames = new ArrayList<>();
            boolean mpvs = false;
            for (int j = i + 1; j < lines.size() && !lines.get(j).trim().isEmpty() && !NAMED.matcher(lines.get(j)).find(); j++) {
                String line = lines.get(j).trim();
                Matcher kernel = KERNEL_STATE.matcher(line), frame = NATIVE.matcher(line);
                if (state.equals("?") && kernel.find()) state = kernel.group(1);
                else if (line.startsWith("at ") && frames.size() < MAX_MPV_FRAMES) frames.add(line.substring(3).trim());
                else if (frame.find()) {
                    String said = nativeFrame(frame.group(2), frame.group(3));
                    mpvs |= said.startsWith(MPV_LIBRARY);
                    if (natives.size() < MAX_MPV_FRAMES) natives.add(said.contains("!") ? said : said + "+" + frame.group(1).replaceFirst("^0+(?=.)", ""));
                }
            }
            if (!mpvs) continue;
            threads++;
            text.append(" | mpv ").append(named.group(1)).append('=').append(state).append(" native=").append(String.join(";", natives));
            for (String frame : frames) text.append(" at ").append(frame);
        }
    }

    /** The thread whose header is at {@code start}, up to the blank line that ends it. */
    private static Stack thread(List<String> lines, int start, int maxFrames) {
        Matcher header = HEADER.matcher(lines.get(start));
        Stack thread = new Stack(header.find() ? header.group(2) : "?");
        for (int i = start + 1; i < lines.size(); i++) {
            String line = lines.get(i).trim();
            if (line.isEmpty() || HEADER.matcher(lines.get(i)).find()) break;
            if (line.startsWith("at ") && thread.frames.size() < maxFrames) thread.frames.add(line.substring(3).trim());
            else if (line.startsWith("native: ") && thread.natives.size() < MAX_NATIVE && thread.frames.isEmpty()) {
                Matcher frame = NATIVE.matcher(line);
                if (frame.find()) thread.natives.add(nativeFrame(frame.group(2), frame.group(3)));
            } else if (thread.holder == null && line.startsWith("- waiting to lock ")) {
                Matcher held = HELD.matcher(line);
                if (held.find()) { thread.lock = held.group(1); thread.holder = held.group(2); }
            }
        }
        return thread;
    }

    private static String nativeFrame(String path, String function) {
        String name = path.substring(path.lastIndexOf('/') + 1);
        String said = function == null || function.startsWith("BuildId:") ? "" : function.replaceAll("\\+\\d+$", "");
        if (said.length() > 60) said = said.substring(0, 60);
        return said.isEmpty() ? name : name + "!" + said;
    }

    /** "Input dispatching timed out (… is not responding …)" → Input_dispatching_timed_out. */
    private static String kind(String subject) {
        String said = subject;
        for (char stop : new char[]{'(', '{', ','}) {
            int at = said.indexOf(stop);
            if (at >= 0) said = said.substring(0, at);
        }
        said = LogSanitizer.clean(said).trim().replaceAll("\\s+", "_");
        return said.length() > MAX_KIND ? said.substring(0, MAX_KIND) : said;
    }

    private static List<String> read(InputStream stream) throws IOException {
        List<String> lines = new ArrayList<>();
        try (BufferedReader reader = new BufferedReader(new InputStreamReader(stream, StandardCharsets.UTF_8))) {
            long size = 0;
            String line;
            while ((line = reader.readLine()) != null && size < MAX_BYTES) {
                lines.add(line);
                size += line.length() + 1;
            }
        }
        return lines;
    }

    private static final class Stack {
        final String state;
        final List<String> frames = new ArrayList<>();
        final List<String> natives = new ArrayList<>();
        String lock;
        String holder;

        Stack(String state) {
            this.state = state;
        }
    }
}
