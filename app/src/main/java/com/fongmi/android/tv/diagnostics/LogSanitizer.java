package com.fongmi.android.tv.diagnostics;

public final class LogSanitizer {
    private LogSanitizer() {}
    public static String clean(String value) {
        if (value == null) return "";
        // Bound regex work, remove entire headers (including bearer values/cookie lists),
        // and remove URLs entirely: signed URLs may hide credentials in any path segment.
        String text = value.substring(0, Math.min(value.length(), 8192));
        text = text.replaceAll("(?im)(authorization|cookie|set-cookie)\\s*[:=][^\\r\\n]*", "$1=[redacted]");
        text = text.replaceAll("(?i)https?://\\S+", "[url]");
        // As Java and OkHttp write a connection's two ends: host/1.2.3.4 (port 443), /192.168.1.8:9978, /[fe80::1%wlan0]:80. A
        // version (3.8.2.1/leanback) stands before its slash.
        text = text.replaceAll("/(?:\\d{1,3}(?:\\.\\d{1,3}){3}(?![\\d.])|\\[?(?=[0-9A-Fa-f:]*(?:::|(?::[0-9A-Fa-f]{1,4}){7}))(?=:*[0-9A-Fa-f])[0-9A-Fa-f:]{3,39}(?:%\\w+)?\\]?)", "/[ip]");
        text = text.replaceAll("(?i)(token|password|secret|pwd|access_key|refresh_token)[\\\"']?\\s*[:=]\\s*[\\\"']?[^\\s,;}\\\"']+", "$1=[redacted]");
        return text.replace('\r', ' ').replace('\n', ' ').replace('\t', ' ');
    }
}
