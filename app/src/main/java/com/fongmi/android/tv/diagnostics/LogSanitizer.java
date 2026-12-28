package com.fongmi.android.tv.diagnostics;

import java.util.regex.Pattern;

/** Every line of the log goes through here, so the patterns are made once and most are asked for only when a line can hold what they take out. */
public final class LogSanitizer {
    // The rest of the line with them: bearer values, cookie lists. Also as JSON has them: "Cookie":"…".
    private static final Pattern HEADERS = Pattern.compile("(?im)(authorization|cookie|set-cookie)[\"']?\\s*[:=][^\\r\\n]*");
    private static final Pattern URLS = Pattern.compile("(?i)https?://\\S+");
    private static final Pattern KEYS = Pattern.compile("(?i)(token|password|secret|pwd|access_key|refresh_token)[\"']?\\s*[:=]\\s*[\"']?[^\\s,;}\"']+");
    /**
     * Addresses of the network (user 2026-12-26: 不涉及到ip), as Java and OkHttp write the two ends of a connection:
     * host/1.2.3.4 (port 443), 10.0.0.8/10.0.0.8:80, /[fe80::1%wlan0]:80, addr=fd00::a. A version of four numbers before
     * its slash (3.8.2.1/leanback, 3.8.2.1/137) is none.
     */
    private static final String FOUR = "(?:25[0-5]|2[0-4][0-9]|1?[0-9]{1,2})(?:\\.(?:25[0-5]|2[0-4][0-9]|1?[0-9]{1,2})){3}";
    private static final Pattern IP4 = Pattern.compile("(?<![0-9A-Za-z.])(?<!(?i:version|versionname)[:=])" + FOUR + "(?![0-9A-Za-z]|\\.[0-9]|/(?:leanback|mobile|[0-9]+(?![0-9.])))");
    private static final Pattern BRACKETED = Pattern.compile("\\[(?=[0-9A-Fa-f:.]{0,45}::|(?:[0-9A-Fa-f]{1,4}:){6})[0-9A-Fa-f:.]{2,45}(?:%\\w+)?\\]");
    private static final Pattern IP6 = Pattern.compile("(?<![0-9A-Za-z:.])\\[?(?=[0-9A-Fa-f:]*(?:::|(?::[0-9A-Fa-f]{1,4}){7}))(?=:*[0-9A-Fa-f])[0-9A-Fa-f:]{3,39}(?<!:)(?:\\.[0-9]{1,3}){0,3}(?:%\\w+)?(?:\\]|(?![0-9A-Za-z:]))");

    private LogSanitizer() {}

    public static String clean(String value) {
        if (value == null) return "";
        // Bound regex work, remove entire headers (including bearer values/cookie lists),
        // and remove URLs entirely: signed URLs may hide credentials in any path segment.
        String text = value.substring(0, Math.min(value.length(), 8192));
        text = HEADERS.matcher(text).replaceAll("$1=[redacted]");
        text = URLS.matcher(text).replaceAll("[url]");
        text = KEYS.matcher(text).replaceAll("$1=[redacted]");
        if (text.contains("[")) text = BRACKETED.matcher(text).replaceAll("[ip]");
        if (text.contains(":")) text = IP6.matcher(text).replaceAll("[ip]");
        if (text.indexOf('.') >= 0) text = IP4.matcher(text).replaceAll("[ip]");
        return text.replace('\r', ' ').replace('\n', ' ').replace('\t', ' ');
    }

    /** A whole line of the log, as a version before wrote it: the tabs between time, event and detail stay. */
    public static String line(String line) {
        String[] part = line.split("\t", 3);
        if (part.length == 1) return clean(line);
        StringBuilder text = new StringBuilder(part[0]);
        for (int i = 1; i < part.length; i++) text.append('\t').append(clean(part[i]));
        return text.toString();
    }
}
