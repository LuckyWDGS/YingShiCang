package com.fongmi.android.tv.api.config;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.io.EOFException;
import java.io.IOException;
import java.io.InterruptedIOException;
import java.net.ConnectException;
import java.net.SocketException;
import java.net.SocketTimeoutException;
import java.net.UnknownHostException;
import java.security.cert.CertificateException;

import javax.net.ssl.SSLHandshakeException;

public class ConfigFailureTest {

    @Test
    public void refusalsKeepTheirTypeAndWordsAndNameTheirKind() {
        assertTrue(ConfigFailure.noSites() instanceof IllegalArgumentException);
        assertEquals("配置中没有可用站点", ConfigFailure.noSites().getMessage());
        assertEquals("no_sites", ConfigFailure.kind(ConfigFailure.noSites()));
        assertEquals("no_lines", ConfigFailure.kind(ConfigFailure.noLines()));
        assertEquals("no_line", ConfigFailure.kind(ConfigFailure.noLine("x")));
        assertEquals("nested", ConfigFailure.kind(ConfigFailure.nested("x")));
        // The source's own words are shown, never logged.
        assertEquals("refused", ConfigFailure.kind(ConfigFailure.refused("\"账号已过期 https://x.example\"")));
    }

    @Test
    public void httpStatusesAreRefusalsOrAskedAgainAsBefore() {
        assertTrue(ConfigFailure.httpRefused(404) instanceof IllegalArgumentException);
        assertEquals("配置请求失败 HTTP 404", ConfigFailure.httpRefused(404).getMessage());
        assertEquals("http_404", ConfigFailure.kind(ConfigFailure.httpRefused(404)));
        assertTrue(ConfigFailure.httpUnavailable(503) instanceof IOException);
        assertEquals("http_503", ConfigFailure.kind(ConfigFailure.httpUnavailable(503)));
        assertEquals("empty", ConfigFailure.kind(ConfigFailure.empty()));
        assertEquals("not_config", ConfigFailure.kind(ConfigFailure.notConfig(ConfigFailure.NOT_CONFIG, new IllegalStateException())));
    }

    @Test
    public void networkFailuresAreNamedThroughTheirCauses() {
        assertEquals("tls", ConfigFailure.kind(new SSLHandshakeException("handshake")));
        assertEquals("tls", ConfigFailure.kind(new IOException("wrapped", new CertificateException("expired"))));
        assertEquals("dns", ConfigFailure.kind(new IOException(new UnknownHostException("x.example"))));
        assertEquals("timeout", ConfigFailure.kind(new SocketTimeoutException("read")));
        assertEquals("timeout", ConfigFailure.kind(new InterruptedIOException("timeout")));
        assertEquals("connect", ConfigFailure.kind(new ConnectException("refused")));
        assertEquals("socket", ConfigFailure.kind(new SocketException("Connection reset")));
        assertEquals("eof", ConfigFailure.kind(new EOFException()));
    }

    @Test
    public void anythingElseIsOther() {
        assertEquals("other", ConfigFailure.kind(null));
        assertEquals("other", ConfigFailure.kind(new RuntimeException("x")));
        assertEquals("other", ConfigFailure.kind(new InterruptedIOException("closed")));
        Throwable deep = new UnknownHostException();
        for (int i = 0; i < 12; i++) deep = new RuntimeException(deep);
        assertEquals("other", ConfigFailure.kind(deep));
    }
}
