package com.fongmi.android.tv.maintenance;

import com.fongmi.android.tv.BuildConfig;

import okhttp3.HttpUrl;

/**
 * Optional copy of the latest GitHub Release on the publisher's own storage, asked before GitHub (user 2026-11-30:
 * many mainland networks reach api.github.com but not github.com, where the package list and the packages are).
 * service/update_mirror/r2_sync.py puts GitHub's own release answer and files there, so everything is checked
 * against GitHub's declared sizes and SHA-256 digests as before, and the package's signature before it is
 * installed. GitHub stays the fallback for every step. The address is the build's UPDATE_MIRROR_URL; a build
 * without one asks GitHub only. Connections use the platform's ordinary certificate validation.
 */
public final class UpdateMirror {
    private static final String RELEASE_DOWNLOAD = "https://github.com/LuckyWDGS/YingShiCang/releases/download/";
    private static final HttpUrl BASE = base(BuildConfig.UPDATE_MIRROR_URL);

    private UpdateMirror() {}

    public static boolean enabled() {
        return BASE != null;
    }

    public static String latestUrl() {
        return BASE == null ? null : BASE + "latest.json";
    }

    /** The mirror copy of a published GitHub asset, or null when there is no mirror or the URL is not one. */
    public static String assetUrl(String githubUrl) {
        return assetUrl(BASE, githubUrl);
    }

    static String assetUrl(HttpUrl base, String githubUrl) {
        if (base == null || githubUrl == null || !githubUrl.startsWith(RELEASE_DOWNLOAD)) return null;
        String path = githubUrl.substring(RELEASE_DOWNLOAD.length());
        // tag/file, both already validated by GitHubRelease; refuse anything else.
        if (!path.matches("v?[0-9]+\\.[0-9]+\\.[0-9]+/[A-Za-z0-9][A-Za-z0-9._-]{0,199}") || path.contains("..")) return null;
        return base + "download/" + path;
    }

    static boolean owns(String url) {
        return owns(BASE, url == null ? null : HttpUrl.parse(url));
    }

    static boolean owns(HttpUrl base, HttpUrl url) {
        return base != null && url != null && url.isHttps() && url.host().equals(base.host()) && url.port() == base.port()
                && url.encodedPath().startsWith(base.encodedPath()) && url.username().isEmpty() && url.password().isEmpty();
    }

    /** An HTTPS directory; the address may be written with or without its closing slash. */
    static HttpUrl base(String value) {
        String text = value == null ? "" : value.trim();
        if (text.isEmpty()) return null;
        HttpUrl url = HttpUrl.parse(text.endsWith("/") ? text : text + "/");
        if (url == null || !url.isHttps() || !url.username().isEmpty() || !url.password().isEmpty()
                || url.query() != null || url.fragment() != null) return null;
        return url;
    }
}
