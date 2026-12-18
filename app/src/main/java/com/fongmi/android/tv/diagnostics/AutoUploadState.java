package com.fongmi.android.tv.diagnostics;

import java.util.LinkedHashSet;
import java.util.Set;

/**
 * What waits for an automatic upload, and what was uploaded today (user 2026-12-17: 严重错误自动上传). Pure text in and
 * out so it is tested on the JVM.
 * <p>
 * The pending marker (files/diagnostics-crash-pending, the file crashes used before) reads "attempts reasons", e.g.
 * "1 crash,anr"; a marker of the older form ("0".."3") is a crash. Every failure added starts the attempts again (a
 * new crash did so before).
 * <p>
 * The day's ledger (Prefers auto_upload_ledger) reads "UTC-date count reasons", e.g. "2026-12-17 2 crash,anr": a
 * reason goes up once a day, and a device sends at most {@link #DAILY_LIMIT} automatic uploads a day.
 */
public final class AutoUploadState {

    public static final String CRASH = "crash";
    public static final String ANR = "anr";
    public static final String STARTUP_PAUSED = "startup_paused";
    public static final String CONFIG_FAILING = "config_failing";
    public static final String LOW_MEMORY = "low_memory";
    public static final Set<String> REASONS = Set.of(CRASH, ANR, STARTUP_PAUSED, CONFIG_FAILING, LOW_MEMORY);
    public static final int MAX_ATTEMPTS = 3;
    public static final int DAILY_LIMIT = 3;

    private AutoUploadState() {
    }

    public record Pending(int attempts, Set<String> reasons) {
        public String format() {
            return attempts + " " + String.join(",", reasons);
        }
    }

    public static Pending parse(String marker) {
        if (marker == null || marker.isBlank()) return new Pending(0, new LinkedHashSet<>());
        String[] part = marker.trim().split("\\s+", 2);
        int attempts;
        try {
            attempts = Math.max(0, Integer.parseInt(part[0]));
        } catch (NumberFormatException e) {
            attempts = 0;
        }
        Set<String> reasons = new LinkedHashSet<>();
        if (part.length > 1) for (String reason : part[1].split(",")) if (REASONS.contains(reason)) reasons.add(reason);
        // The marker crashes wrote before: a count alone (or anything unreadable) is a crash waiting.
        if (reasons.isEmpty()) reasons.add(CRASH);
        return new Pending(attempts, reasons);
    }

    /** The marker with {@code reason} added and the attempts started again. */
    public static String add(String marker, String reason) {
        Set<String> reasons = new LinkedHashSet<>(marker == null || marker.isBlank() ? Set.of() : parse(marker).reasons());
        if (REASONS.contains(reason)) reasons.add(reason);
        return new Pending(0, reasons).format();
    }

    public record Ledger(String day, int count, Set<String> reasons) {
        public String format() {
            return day + " " + count + " " + String.join(",", reasons);
        }
    }

    /** Today's ledger: an older day's counts nothing. */
    public static Ledger ledger(String text, String today) {
        if (text != null) {
            String[] part = text.trim().split("\\s+", 3);
            if (part.length >= 2 && part[0].equals(today)) {
                try {
                    Set<String> reasons = new LinkedHashSet<>();
                    if (part.length > 2) for (String reason : part[2].split(",")) if (REASONS.contains(reason)) reasons.add(reason);
                    return new Ledger(today, Math.max(0, Integer.parseInt(part[1])), reasons);
                } catch (NumberFormatException ignored) {
                    // An unreadable ledger counts as an empty day.
                }
            }
        }
        return new Ledger(today, 0, new LinkedHashSet<>());
    }

    /** The reasons still to send today (each goes up once a day). */
    public static Set<String> due(Pending pending, Ledger ledger) {
        Set<String> due = new LinkedHashSet<>(pending.reasons());
        due.removeAll(ledger.reasons());
        return due;
    }

    public static Ledger sent(Ledger ledger, Set<String> reasons) {
        Set<String> all = new LinkedHashSet<>(ledger.reasons());
        all.addAll(reasons);
        return new Ledger(ledger.day(), ledger.count() + 1, all);
    }
}
