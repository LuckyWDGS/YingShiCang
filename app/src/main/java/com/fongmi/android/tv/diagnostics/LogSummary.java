package com.fongmi.android.tv.diagnostics;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * The lines an upload starts with (user 2026-12-17: 上传时附摘要): what the log holds, counted, so a reader sees the
 * span, the crashes and exits, the configuration failures and how playback went before reading thousands of lines.
 * Read from the log's own lines only (no names, addresses or titles are in them); every line is upload_summary.
 */
public class LogSummary {

    private static final int TOP_EVENTS = 15;
    private static final int TOP_VALUES = 6;
    private static final Pattern KIND = Pattern.compile("(?:^| )kind=([a-z0-9_]+)");
    private static final Pattern STAGE = Pattern.compile("(?:^| )stage=([a-z0-9_]+)");
    private static final Pattern OUTCOME = Pattern.compile("(?:^| )outcome=([^ ]+)");
    private static final Pattern REASON = Pattern.compile("(?:^| )reason=(-?[0-9]+)");
    private static final Pattern TYPE = Pattern.compile("(?:^| )type=([a-z]+)");
    private static final Pattern RECEIVER = Pattern.compile("(?:^| )receiver=([a-z0-9]+)");
    private static final Pattern REASONS = Pattern.compile("(?:^| )reasons=([a-z_,]+)");

    private final Map<String, Integer> events = new LinkedHashMap<>();
    private final Map<String, Integer> versions = new LinkedHashMap<>();
    private final Map<String, Integer> exits = new LinkedHashMap<>();
    private final Map<String, Integer> configKinds = new LinkedHashMap<>();
    private final Map<String, Integer> configStages = new LinkedHashMap<>();
    private final Map<String, Integer> autoReasons = new LinkedHashMap<>();
    private final Map<String, Integer> uploads = new LinkedHashMap<>();
    private String first = "", last = "", lastCrash = "";
    private int lines, signals, configOk, configFailed, configPaused;

    /** Takes one line of the log as written: time, event and detail separated by tabs. */
    public void add(String line) {
        if (line == null || line.isEmpty()) return;
        String[] part = line.split("\t", 3);
        if (part.length < 2) return;
        lines++;
        if (first.isEmpty()) first = part[0];
        last = part[0];
        String event = part[1];
        String detail = part.length > 2 ? part[2] : "";
        bump(events, event);
        switch (event) {
            case "app_start" -> bump(versions, detail.contains("/") ? detail.substring(0, detail.indexOf('/')) : detail);
            case "process_exit" -> bump(exits, "reason" + group(REASON, detail, "?"));
            case "uncaught" -> lastCrash = crashName(detail);
            case "native_crash" -> {
                lastCrash = "native";
                // The system knew the signal only (PluginDeaths.crashSignal): counted apart from crashes with a record.
                if (detail.startsWith("kind=signal")) signals++;
            }
            case "config_load" -> config(detail);
            // Which receiver took or failed each upload: r2_fail next to aliyun_ok is an upload that fell back.
            case "log_upload" -> bump(uploads, group(RECEIVER, detail, "main") + (detail.startsWith("outcome=ok") ? "_ok" : "_fail"));
            case "auto_upload" -> {
                if (detail.startsWith("ok ")) for (String reason : group(REASONS, detail, "").split(",")) bump(autoReasons, reason);
            }
            default -> {
            }
        }
    }

    private void config(String detail) {
        if (!"vod".equals(group(TYPE, detail, "vod"))) return;
        String outcome = group(OUTCOME, detail, "");
        if (outcome.equals("ok")) configOk++;
        else if (outcome.equals("paused_after_crashes")) configPaused++;
        else if (!outcome.equals("unconfigured")) {
            configFailed++;
            bump(configKinds, group(KIND, detail, outcome));
            String stage = group(STAGE, detail, "");
            if (!stage.isEmpty()) bump(configStages, stage);
        }
    }

    /** The exception's class only: its message may hold anything. */
    private static String crashName(String detail) {
        String name = detail.split("[: ]", 2)[0];
        int dot = name.lastIndexOf('.');
        return dot < 0 ? name : name.substring(dot + 1);
    }

    public List<String> lines(String now) {
        List<String> out = new ArrayList<>();
        out.add(now + "\tupload_summary\tspan from=" + (first.isEmpty() ? "none" : first) + " to=" + (last.isEmpty() ? "none" : last)
                + " lines=" + lines + " starts=" + events.getOrDefault("app_start", 0) + " versions=" + top(versions, TOP_VALUES));
        out.add(now + "\tupload_summary\tevents " + top(events, TOP_EVENTS));
        out.add(now + "\tupload_summary\tcrashes uncaught=" + events.getOrDefault("uncaught", 0) + " native=" + (events.getOrDefault("native_crash", 0) - signals) + " signal=" + signals
                + " anr=" + exits.getOrDefault("reason6", 0) + " exits=" + top(exits, TOP_VALUES) + (lastCrash.isEmpty() ? "" : " last=" + lastCrash));
        out.add(now + "\tupload_summary\tconfig ok=" + configOk + " failed=" + configFailed + " paused=" + configPaused
                + " kinds=" + top(configKinds, TOP_VALUES) + " stages=" + top(configStages, TOP_VALUES));
        out.add(now + "\tupload_summary\tplayback starts=" + events.getOrDefault("playback_start", 0)
                + " first_frames=" + events.getOrDefault("playback_video_first_frame", 0)
                + " errors=" + events.getOrDefault("playback_error", 0) + " gave_up=" + events.getOrDefault("playback_gave_up", 0) + " retries=" + events.getOrDefault("playback_retry", 0)
                + " recovered=" + events.getOrDefault("playback_recovered", 0));
        out.add(now + "\tupload_summary\tsearch rounds=" + events.getOrDefault("search_round", 0)
                + " source_failures=" + events.getOrDefault("source_search_failed", 0)
                + " uploads=" + top(uploads, TOP_VALUES) + " auto=" + top(autoReasons, TOP_VALUES));
        return out;
    }

    private static void bump(Map<String, Integer> counts, String key) {
        if (key == null || key.isEmpty()) return;
        counts.merge(key, 1, Integer::sum);
    }

    private static String group(Pattern pattern, String text, String fallback) {
        Matcher matcher = pattern.matcher(text);
        return matcher.find() ? matcher.group(1) : fallback;
    }

    /** "a:3,b:1", most first (ties in the order met), at most {@code limit}; "none" when empty. */
    static String top(Map<String, Integer> counts, int limit) {
        if (counts.isEmpty()) return "none";
        List<Map.Entry<String, Integer>> entries = new ArrayList<>(counts.entrySet());
        entries.sort(Comparator.comparing((Map.Entry<String, Integer> entry) -> entry.getValue()).reversed());
        StringBuilder text = new StringBuilder();
        for (int i = 0; i < Math.min(limit, entries.size()); i++)
            text.append(i == 0 ? "" : ",").append(entries.get(i).getKey()).append(':').append(entries.get(i).getValue());
        if (entries.size() > limit) text.append(",+").append(entries.size() - limit);
        return text.toString();
    }
}
