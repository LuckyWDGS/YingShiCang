package com.fongmi.android.tv.api;

import static org.junit.Assert.assertEquals;

import java.io.IOException;
import java.net.SocketTimeoutException;

import org.junit.Test;

public class SiteApiDiagnosticsTest {

    @Test
    public void lineNamesMapToDriveFamiliesOnly() {
        assertEquals("quark", SiteApi.drive("夸克原画"));
        assertEquals("baidu", SiteApi.drive("嘟嘟"));
        assertEquals("uc", SiteApi.drive("UC"));
        assertEquals("other", SiteApi.drive("某个线路"));
        assertEquals("other", SiteApi.drive(null));
    }

    /** What a configuration writes behind the class it names is not told: an address, a title, another class. */
    @Test
    public void aSourceIsNamedByItsClassOrItsKindAndNothingElse() {
        for (String api : new String[]{"csp_WoGG", "csp_AiDjGuard", "csp_xyz.Foo_2$Bar"}) assertEquals(api, SiteApi.apiLabel(api));
        for (String api : new String[]{"csp_Foocsp_//example.com/private", "csp_Foocsp_Bar", "csp_Foo?u=me", "csp_Foo//example.com", "csp_Foo ", "csp_影视", "csp_"})
            assertEquals(api, "csp_unknown", SiteApi.apiLabel(api));
        assertEquals("js", SiteApi.apiLabel("https://example.com/a.js"));
        assertEquals("py", SiteApi.apiLabel("https://example.com/a.py"));
        assertEquals("http", SiteApi.apiLabel("https://example.com/api.php"));
        assertEquals("none", SiteApi.apiLabel(""));
    }

    @Test
    public void failureNamesTheRootCauseWithoutItsMessage() {
        IOException wrapped = new IOException("https://secret.example/play?id=1", new SocketTimeoutException("timeout"));
        assertEquals("IOException(other) cause=SocketTimeoutException(timeout)", SiteApi.failure(wrapped));
        assertEquals("IOException", SiteApi.failure(new IOException()));
    }
}
