package com.fongmi.android.tv.diagnostics;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;

import org.junit.Test;

public class LogSanitizerTest {

    /** User 2026-12-26: 不涉及到ip和网盘cookie. */
    @Test
    public void aLogHasNoAddressOfTheNetworkInIt() {
        assertEquals("Failed to connect to [ip]/[ip]:443", LogSanitizer.clean("Failed to connect to 10.0.0.8/10.0.0.8:443"));
        assertEquals("[ip]/<unresolved>:443", LogSanitizer.clean("10.0.0.8/<unresolved>:443"));
        assertEquals("Socket[addr=[ip],port=443,localport=1]", LogSanitizer.clean("Socket[addr=fd00::a,port=443,localport=1]"));
        assertEquals("to [ip]:443, /[ip]:80 and /[ip].", LogSanitizer.clean("to [2001:db8::1]:443, /[::ffff:192.0.2.1]:80 and /192.168.0.1."));
        assertEquals("/[ip]:80 /[ip]:443 ip:[ip] host=[ip]", LogSanitizer.clean("/[::]:80 /[2001:db8::]:443 ip:10.0.0.8 host=10.0.0.8"));
        assertFalse(LogSanitizer.clean("0:0:0:0:0:ffff:192.0.2.1").contains("192.0"));
        assertEquals("ConnectException: Failed to connect to /[ip]:9978", LogSanitizer.clean("ConnectException: Failed to connect to /192.168.1.8:9978"));
        assertEquals("failed to connect to tv/[ip] (port 443) from /[ip] (port 40112)", LogSanitizer.clean("failed to connect to tv/114.114.114.114 (port 443) from /10.0.2.15 (port 40112)"));
        assertEquals("connect to /[ip] (port 80), /[ip]:80", LogSanitizer.clean("connect to /fe80::1c2d:3eff:fe4f:5a6b%wlan0 (port 80), /[2408:8256::1]:80"));
        assertEquals("/[ip]", LogSanitizer.clean("/2408:8256:1:2:3:4:5:6"));
        assertEquals("at [url] end", LogSanitizer.clean("at http://192.168.1.8:9978/file end"));
    }

    @Test
    public void whatOnlyLooksLikeOneStays() {
        for (String line : new String[]{"3.8.2.1/leanback", "3.8.2/137", "asked=31/31 hits=584", "ms=1/2/3", "at a/b/C.java:12", "12:30:11", "jar.init#1234567890ab/csp_X.new", "a/::", "at 26/12:30:11", "a/b:c:d", "a/abc::method", "3.8.2.1/137 x", "Chrome/119.0.6045.193", "300.1.2.3", "[12:34:56.789]", "[1:2:3]", "[a:b:c]", "version:3.8.2.1", "versionName=3.8.2.1", "v1.2.3.4"})
            assertEquals(line, LogSanitizer.clean(line));
    }

    @Test
    public void aLineOfTheLogKeepsItsPartsAndIsTheSameCleanedTwice() {
        String old = "2026-12-24T10:00:00Z\tuncaught\tjava.net.ConnectException: Failed to connect to /192.168.1.8:9978 at a.b";
        assertEquals("2026-12-24T10:00:00Z\tuncaught\tjava.net.ConnectException: Failed to connect to /[ip]:9978 at a.b", LogSanitizer.line(old));
        assertEquals("2026-12-24T10:00:00Z\tuncaught\tx {\"Cookie=[redacted]", LogSanitizer.line("2026-12-24T10:00:00Z\tuncaught\tx {\"Cookie\":\"BDUSS=abc\"}"));
        for (String line : new String[]{old, "2026-12-24T10:00:00Z\tapp_start\t3.8.1/leanback", "2026-12-24T10:00:00Z\tstop", "half a li", "", "t\te\ttoken=abc, Cookie: a=1; b=2"}) {
            String once = LogSanitizer.line(line);
            assertEquals(once, LogSanitizer.line(once));
        }
        assertEquals("2026-12-24T10:00:00Z\tapp_start\t3.8.1/leanback", LogSanitizer.line("2026-12-24T10:00:00Z\tapp_start\t3.8.1/leanback"));
    }

    @Test
    public void aCookieOrAKeyIsTakenOut() {
        assertEquals("a Cookie=[redacted]", LogSanitizer.clean("a Cookie: UDID=1; kps=2; sign=3"));
        assertEquals("start {\"Cookie=[redacted]", LogSanitizer.clean("start {\"Cookie\":\"BDUSS=abc\"}"));
        assertEquals("x token=[redacted], b", LogSanitizer.clean("x token=abc, b"));
        assertEquals("{\"refresh_token=[redacted]\"}", LogSanitizer.clean("{\"refresh_token\":\"abc\"}"));
    }
}
