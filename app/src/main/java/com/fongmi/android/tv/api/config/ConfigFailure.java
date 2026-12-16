package com.fongmi.android.tv.api.config;

import java.io.IOException;
import java.io.InterruptedIOException;
import java.net.ConnectException;
import java.net.NoRouteToHostException;
import java.net.PortUnreachableException;
import java.net.SocketException;
import java.net.SocketTimeoutException;
import java.net.UnknownHostException;
import java.security.cert.CertificateException;

import javax.net.ssl.SSLException;

/**
 * Why a configuration did not load, for the log (user 2026-12-15, after #57: 3.7.3's logs held 51 failed loads that
 * could not be told apart). A kind is a fixed word or an HTTP code, never the source's own words or an address.
 * The exceptions keep the types and messages the app showed and acted on before (a refusal is still an
 * IllegalArgumentException, an answer to ask again or replace with the saved copy still an IOException).
 */
public final class ConfigFailure {

    public static final String NO_SITES = "配置中没有可用站点";
    public static final String NO_LINES = "配置中没有可用线路";
    public static final String NOT_CONFIG = "源地址未返回有效的 TVBox 配置";
    public static final String EMPTY = "配置响应为空";

    private ConfigFailure() {
    }

    /** The address answered, and the answer is no configuration to use. */
    public static final class Refused extends IllegalArgumentException {

        private final String kind;

        public Refused(String kind, String message) {
            super(message);
            this.kind = kind;
        }

        public String kind() {
            return kind;
        }
    }

    /** No usable answer this time: asked again, and the saved copy may stand in. */
    public static final class Unusable extends IOException {

        private final String kind;

        public Unusable(String kind, String message) {
            this(kind, message, null);
        }

        public Unusable(String kind, String message, Throwable cause) {
            super(message, cause);
            this.kind = kind;
        }

        public String kind() {
            return kind;
        }
    }

    /** The source's own refusal (its msg); the text is shown, never logged. */
    public static Refused refused(String message) {
        return new Refused("refused", message);
    }

    public static Refused noSites() {
        return new Refused("no_sites", NO_SITES);
    }

    public static Refused noLines() {
        return new Refused("no_lines", NO_LINES);
    }

    /** A catalog of whose stores none gave a line. */
    public static Refused noLine(String message) {
        return new Refused("no_line", message);
    }

    /** A catalog's line that is a catalog again. */
    public static Refused nested(String message) {
        return new Refused("nested", message);
    }

    /** An HTTP status other than success: 408, 429 and 5xx are asked again, the rest are refusals. */
    public static Refused httpRefused(int code) {
        return new Refused("http_" + code, "配置请求失败 HTTP " + code);
    }

    public static Unusable httpUnavailable(int code) {
        return new Unusable("http_" + code, "配置请求失败 HTTP " + code);
    }

    public static Unusable empty() {
        return new Unusable("empty", EMPTY);
    }

    public static Unusable notConfig(String message, Throwable cause) {
        return new Unusable("not_config", message, cause);
    }

    /** One word for the log: the first cause the chain names, else "other". */
    public static String kind(Throwable error) {
        int depth = 0;
        for (Throwable cause = error; cause != null && depth < 10; cause = cause.getCause(), depth++) {
            String kind = own(cause);
            if (kind != null) return kind;
        }
        return "other";
    }

    private static String own(Throwable cause) {
        if (cause instanceof Refused refused) return refused.kind();
        if (cause instanceof Unusable unusable) return unusable.kind();
        if (cause instanceof SSLException || cause instanceof CertificateException) return "tls";
        if (cause instanceof UnknownHostException) return "dns";
        if (cause instanceof SocketTimeoutException) return "timeout";
        // OkHttp's call deadline (the 10s a configuration request has).
        if (cause instanceof InterruptedIOException && "timeout".equals(cause.getMessage())) return "timeout";
        if (cause instanceof ConnectException || cause instanceof NoRouteToHostException || cause instanceof PortUnreachableException) return "connect";
        if (cause instanceof SocketException) return "socket";
        if (cause instanceof java.io.EOFException) return "eof";
        return null;
    }
}
