package com.fongmi.android.tv.api;

import com.github.catvod.net.OkHttp;

import org.junit.Test;

import java.io.IOException;
import java.util.concurrent.TimeUnit;

import okhttp3.OkHttpClient;
import okhttp3.Request;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertThrows;

public class SiteApiTimeoutTest {
    @Test public void sourceRequestsUseTheConfiguredCallDeadline() {
        assertEquals(1234, SiteApi.sourceClient(1234).callTimeoutMillis());
        assertEquals(1, SiteApi.sourceClient(0).callTimeoutMillis());
        assertEquals(TimeUnit.SECONDS.toMillis(30), SiteApi.sourceClient(TimeUnit.SECONDS.toMillis(30)).callTimeoutMillis());
    }

    /** What a request of this source's plugin waits for an answer, made through the shared client on the call's thread. */
    private static int waits(String api) throws Exception {
        int[] seen = new int[1];
        OkHttpClient client = OkHttp.client().newBuilder().addInterceptor(chain -> {
            seen[0] = chain.readTimeoutMillis();
            throw new IOException("far enough");
        }).build();
        SiteApi.bounded(api, () -> assertThrows(IOException.class, () -> client.newCall(new Request.Builder().url("http://source.example/").build()).execute())).call();
        return seen[0];
    }

    @Test public void onlyTheShortDramaPluginGivesUpSoonerOnASilentServer() throws Exception {
        assertEquals(4000, waits("csp_AiDjGuard"));
        assertEquals(4000, waits("csp_AiDj"));
        for (String other : new String[]{"csp_WoGGGuard", "csp_AiDjOther", "none"}) assertEquals(other, 30000, waits(other));
    }
}
