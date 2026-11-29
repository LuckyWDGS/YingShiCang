package com.fongmi.android.tv.diagnostics;

import android.os.SystemClock;
import com.fongmi.android.tv.App;
import com.fongmi.android.tv.player.media.PlaySpec;
import java.util.*;
import java.util.concurrent.atomic.AtomicInteger;

/** Passive state timing. Never downloads additional content during playback. */
public final class PlaybackHealth {
    public record Stream(String url, Map<String, String> headers) {}
    public record Summary(long startupMs, long playedMs, long bufferedMs, int buffers, String error) {}
    private static volatile Stream lastStream;
    private static volatile Summary lastSummary;
    private static final AtomicInteger ACTIVE = new AtomicInteger();
    private String id;
    private long started, mark, played, buffered, ready = -1;
    private int state, buffers;
    private boolean active, playRequested = true, seeking;
    private String error = "";
    private final java.util.function.LongSupplier clock;
    public PlaybackHealth() { this(SystemClock::elapsedRealtime); }
    PlaybackHealth(java.util.function.LongSupplier clock) { this.clock = clock; }
    public static Stream lastStream() { return lastStream; }
    public static Summary lastSummary() { return lastSummary; }
    public static boolean active() { return ACTIVE.get() > 0; }
    public void start(PlaySpec spec) {
        finish();
        if (spec == null || spec.getUrl() == null || spec.getUrl().trim().isEmpty()) return;
        lastStream = new Stream(spec.getUrl(), Collections.unmodifiableMap(spec.getHeaders() == null ? Map.of() : new HashMap<>(spec.getHeaders())));
        id = UUID.randomUUID().toString(); started = mark = clock.getAsLong();
        played = buffered = 0; ready = -1; buffers = 0; error = ""; seeking = false; state = 0;
        playRequested = true; active = true; ACTIVE.incrementAndGet();
        log("start", via(spec.getUrl()));
    }
    /**
     * Where the media comes from, as labels only (never a host or an address): straight from the network,
     * through the app's own local server (a plugin's proxy call) or through a plugin's own local server,
     * told apart by the loopback port. A playback that is slow one day and fast the next (user 2026-11-29)
     * could not be put down to the source's server or to a proxy in between without it.
     */
    static String via(String url) {
        String value = url == null ? "" : url.trim();
        int at = value.indexOf("://");
        if (at <= 0 || at > 12) return "via=other";
        String scheme = value.substring(0, at).toLowerCase(Locale.ROOT);
        if (!scheme.matches("[a-z0-9+.-]+")) return "via=other";
        String rest = value.substring(at + 3);
        int end = rest.length();
        for (char c : new char[]{'/', '?', '#'}) { int i = rest.indexOf(c); if (i >= 0) end = Math.min(end, i); }
        String authority = rest.substring(0, end);
        String path = rest.substring(end).toLowerCase(Locale.ROOT);
        int query = path.indexOf('?');
        if (query >= 0) path = path.substring(0, query);
        if (authority.contains("@")) authority = authority.substring(authority.lastIndexOf('@') + 1);
        String host = authority, port = "";
        if (authority.startsWith("[")) {
            int close = authority.indexOf(']');
            host = close > 0 ? authority.substring(1, close) : authority;
            if (close > 0 && authority.length() > close + 2) port = authority.substring(close + 2);
        } else if (authority.lastIndexOf(':') > 0) {
            host = authority.substring(0, authority.lastIndexOf(':'));
            port = authority.substring(authority.lastIndexOf(':') + 1);
        }
        host = host.toLowerCase(Locale.ROOT);
        String via;
        if (host.startsWith("127.") || host.equals("localhost") || host.equals("::1")) via = "local" + (port.matches("[0-9]{1,5}") ? port : "");
        else if (host.startsWith("10.") || host.startsWith("192.168.") || host.matches("172\\.(1[6-9]|2[0-9]|3[01])\\..*")) via = "lan";
        else via = host.isEmpty() ? "other" : "remote";
        String kind = path.endsWith(".m3u8") ? "m3u8" : path.endsWith(".mpd") ? "mpd"
                : path.matches(".*\\.(mp4|mkv|ts|flv|mov|avi|webm|m4v|rmvb)") ? "file" : "other";
        return "via=" + via + " scheme=" + scheme + " kind=" + kind;
    }
    private void account() {
        long now = clock.getAsLong(), delta = Math.max(0, now - mark); mark = now;
        if (playRequested && ready >= 0 && !seeking) {
            if (state == 3) played += delta;
            if (state == 2) buffered += delta;
        }
    }
    public void state(int next) {
        if (!active) return;
        account();
        if (next == 3 && ready < 0) ready = mark - started;
        if (next == 2 && state != 2 && ready >= 0 && playRequested && !seeking) buffers++;
        state = next;
        if (next == 3) seeking = false;
        lastSummary = new Summary(ready, played, buffered, buffers, error);
        log("state", "state=" + next + " readyMs=" + ready + " playedMs=" + played + " rebufferMs=" + buffered);
        if (next == 4) finish();
    }
    public void playWhenReady(boolean value) { if (active) account(); playRequested = value; }
    public void seek() {
        if (active) {
            account();
            // A buffered seek can stay READY and never emit another state transition.
            seeking = state != 3;
        }
    }
    public void error(String value) { error = value; log("error", value); finish(); }
    /** The player carried on by itself (a live stream that fell behind its window): the session goes on. */
    public void recovered(String value) { if (active) { account(); log("recovered", value + " playedMs=" + played); } }
    public void finish() {
        if (!active) return;
        account(); lastSummary = new Summary(ready, played, buffered, buffers, error);
        log("end", "playedMs=" + played + " rebufferMs=" + buffered + " buffers=" + buffers);
        active = false; ACTIVE.decrementAndGet();
    }
    private void log(String event, String detail) {
        // JVM diagnostics and a few early lifecycle callbacks can run before
        // Application.onCreate().  Timing state remains useful without a log
        // sink; avoid turning that benign race into a playback failure.
        if (App.get() != null) {
            DiagnosticLog.write(App.get(), "playback_" + event, "session=" + id + " " + detail);
        }
    }
}
