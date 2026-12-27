package com.fongmi.android.tv.diagnostics;

import static org.junit.Assert.assertEquals;

import org.junit.Test;

public class LogSanitizerTest {

    /** User 2026-12-26: 不涉及到ip和网盘cookie. */
    @Test
    public void aLogHasNoAddressOfTheNetworkInIt() {
        assertEquals("ConnectException: Failed to connect to /[ip]:9978", LogSanitizer.clean("ConnectException: Failed to connect to /192.168.1.8:9978"));
        assertEquals("failed to connect to tv/[ip] (port 443) from /[ip] (port 40112)", LogSanitizer.clean("failed to connect to tv/114.114.114.114 (port 443) from /10.0.2.15 (port 40112)"));
        assertEquals("connect to /[ip] (port 80), /[ip]:80", LogSanitizer.clean("connect to /fe80::1c2d:3eff:fe4f:5a6b%wlan0 (port 80), /[2408:8256::1]:80"));
        assertEquals("/[ip]", LogSanitizer.clean("/2408:8256:1:2:3:4:5:6"));
        assertEquals("at [url] end", LogSanitizer.clean("at http://192.168.1.8:9978/file end"));
    }

    @Test
    public void whatOnlyLooksLikeOneStays() {
        for (String line : new String[]{"3.8.2.1/leanback", "versions=3.7.0.1:12", "3.8.2/137", "asked=31/31 hits=584", "ms=1/2/3", "at a/b/C.java:12", "12:30:11", "jar.init#1234567890ab/csp_X.new", "a/::", "at 26/12:30:11", "a/b:c:d"})
            assertEquals(line, LogSanitizer.clean(line));
    }

    @Test
    public void aCookieOrAKeyIsTakenOut() {
        assertEquals("a Cookie=[redacted]", LogSanitizer.clean("a Cookie: UDID=1; kps=2; sign=3"));
        assertEquals("x token=[redacted], b", LogSanitizer.clean("x token=abc, b"));
        assertEquals("{\"refresh_token=[redacted]\"}", LogSanitizer.clean("{\"refresh_token\":\"abc\"}"));
    }
}
