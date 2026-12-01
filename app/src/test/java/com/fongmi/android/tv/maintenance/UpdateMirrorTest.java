package com.fongmi.android.tv.maintenance;

import okhttp3.HttpUrl;
import org.junit.Test;
import static org.junit.Assert.*;

public class UpdateMirrorTest {
    private static final String RELEASE = "https://github.com/LuckyWDGS/YingShiCang/releases/download/";

    @Test public void acceptsHttpsDirectoriesWithOrWithoutTheClosingSlash() {
        assertEquals("https://updates.example/", UpdateMirror.base("https://updates.example").toString());
        assertEquals("https://updates.example/", UpdateMirror.base(" https://updates.example/ ").toString());
        assertEquals("https://updates.example/ysc/", UpdateMirror.base("https://updates.example/ysc").toString());
        assertEquals("https://203.0.113.5:18443/ysc/", UpdateMirror.base("https://203.0.113.5:18443/ysc/").toString());
    }

    @Test public void aBuildWithoutAnAddressHasNoMirror() {
        for (String url : new String[]{null, "", "  ", "http://updates.example/", "https://user:pass@updates.example/",
                "https://updates.example/?a=1", "https://updates.example/#top", "not a url", "updates.example"})
            assertNull(url, UpdateMirror.base(url));
        assertNull(UpdateMirror.assetUrl(null, RELEASE + "v1.9.0/release-manifest.json"));
        assertFalse(UpdateMirror.owns(null, HttpUrl.parse("https://updates.example/latest.json")));
    }

    @Test public void mapsOnlyPublishedReleaseAssets() {
        HttpUrl base = UpdateMirror.base("https://updates.example");
        assertEquals("https://updates.example/download/v3.6.11/YingShiCang-3.6.11-tv-arm64-v8a.apk",
                UpdateMirror.assetUrl(base, RELEASE + "v3.6.11/YingShiCang-3.6.11-tv-arm64-v8a.apk"));
        assertEquals("https://updates.example/download/v3.6.11/release-manifest.json",
                UpdateMirror.assetUrl(base, RELEASE + "v3.6.11/release-manifest.json"));
        for (String url : new String[]{null, "https://evil.example/v1.9.0/a.apk", RELEASE + "v1.9.0/../x.apk",
                RELEASE + "latest/a.apk", RELEASE + "v1.9.0/sub/a.apk", RELEASE + "v1.9.0/a.apk?x=1",
                "https://github.com/Other/Repo/releases/download/v1.9.0/a.apk"})
            assertNull(url, UpdateMirror.assetUrl(base, url));
    }

    @Test public void ownsOnlyItsOwnHostPortAndPath() {
        HttpUrl base = UpdateMirror.base("https://updates.example/ysc");
        assertTrue(UpdateMirror.owns(base, HttpUrl.parse("https://updates.example/ysc/latest.json")));
        assertTrue(UpdateMirror.owns(base, HttpUrl.parse("https://updates.example/ysc/download/v1.9.0/a.apk")));
        for (String url : new String[]{"https://updates.example:8443/ysc/latest.json", "https://other.example/ysc/latest.json",
                "https://updates.example.evil.example/ysc/latest.json", "https://updates.example/other/latest.json",
                "http://updates.example/ysc/latest.json", "https://user:pass@updates.example/ysc/latest.json",
                "https://api.github.com/repos/x/y/releases/latest"})
            assertFalse(url, UpdateMirror.owns(base, HttpUrl.parse(url)));
    }
}
