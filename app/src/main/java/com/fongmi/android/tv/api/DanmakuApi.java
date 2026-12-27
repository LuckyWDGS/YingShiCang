package com.fongmi.android.tv.api;

import android.net.Uri;
import android.os.SystemClock;
import android.text.TextUtils;

import androidx.collection.ArrayMap;

import com.fongmi.android.tv.App;
import com.fongmi.android.tv.R;
import com.fongmi.android.tv.bean.Danmaku;
import com.fongmi.android.tv.diagnostics.DiagnosticLog;
import com.fongmi.android.tv.impl.ApiCallback;
import com.fongmi.android.tv.setting.DanmakuSetting;
import com.fongmi.android.tv.utils.ResUtil;
import com.github.catvod.net.NetTrace;
import com.github.catvod.net.OkHttp;
import com.github.catvod.utils.Trans;

import java.io.IOException;
import java.io.ByteArrayOutputStream;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;
import java.util.function.Function;

import okhttp3.Call;
import okhttp3.Request;
import okhttp3.Response;

public class DanmakuApi {

    private static final int MAX_RESPONSE_BYTES = 2 * 1024 * 1024;
    private static final int MAX_RESULTS = 128;
    // An API matching a title for the first time can take well over 10s, then answers at once.
    private static final long REQUEST_TIMEOUT_MS = 30_000;
    private static final long SEARCH_RETRY_MS = 2_000;
    // One bounded client for the lifetime of the process: it keeps its connections from query to query.
    private static volatile okhttp3.OkHttpClient bounded;

    public static boolean canSearch() {
        return DanmakuSetting.isLoad() && DanmakuSetting.isAuto() && hasApi();
    }

    /** A search the user asked for (turning danmaku on) needs only loading enabled and an API. */
    public static boolean canSearchOnRequest() {
        return DanmakuSetting.isLoad() && hasApi();
    }

    public static boolean hasApi() {
        return !TextUtils.isEmpty(DanmakuSetting.getEffectiveApiUrl());
    }

    /**
     * All there is for this episode; a failed search gets one more try. found answers with the one taken, null for
     * none, for the log. Running what is returned stops the search: neither answer comes then.
     */
    public static Runnable find(String name, String episode, Function<List<Danmaku>, Danmaku> found, Runnable failed) {
        Finding finding = new Finding(name, episode, found, failed);
        finding.ask(1);
        return () -> finding.stop.run();
    }

    private static final class Finding {

        private final String name;
        private final String episode;
        private final Function<List<Danmaku>, Danmaku> found;
        private final Runnable failed;
        private Runnable stop;

        private Finding(String name, String episode, Function<List<Danmaku>, Danmaku> found, Runnable failed) {
            this.name = name;
            this.episode = episode;
            this.found = found;
            this.failed = failed;
        }

        private void ask(int retries) {
            long start = SystemClock.elapsedRealtime();
            stop = search(name, episode, items -> log(start, outcome(items, found.apply(items), episode)), error -> {
                log(start, NetTrace.reason(error));
                if (retries == 0) {
                    failed.run();
                    return;
                }
                Runnable again = () -> ask(retries - 1);
                stop = () -> App.removeCallbacks(again);
                App.post(again, SEARCH_RETRY_MS);
            });
        }
    }

    private static void log(long start, String outcome) {
        DiagnosticLog.write(App.get(), "danmaku_search", "ms=" + (SystemClock.elapsedRealtime() - start) + " outcome=" + outcome);
    }

    /** Numbers only, never a name: how many results, the episode wanted and the one taken. */
    static String outcome(List<Danmaku> items, Danmaku picked, String episode) {
        if (items.isEmpty()) return "empty";
        String wanted = " want=" + number(DanmakuMatch.wantedNumber(episode));
        if (picked == null) return "unmatched count=" + items.size() + wanted;
        return "found count=" + items.size() + wanted + " got=" + number(picked.isNamed() ? DanmakuMatch.episodeNumber(picked.getName()) : -1);
    }

    private static String number(int value) {
        return value < 0 ? "-" : String.valueOf(value);
    }

    /**
     * One question. Running what is returned stops it, and it alone: one count for all searches let a page that was
     * closing, or another list, end the search of the page that played (2026-12-26).
     */
    public static Runnable search(String name, String episode, Consumer<List<Danmaku>> success, Consumer<Exception> error) {
        AtomicInteger asked = new AtomicInteger();
        try {
            // Every road here ends at this gate: a link or a path may carry a token, and the service is somebody else's.
            if (DanmakuMatch.isAddress(name)) throw new IllegalArgumentException("No title");
            Call call = newCall(name, DanmakuMatch.isAddress(episode) ? "" : episode);
            call.enqueue(new ApiCallback<>(asked.get(), asked, response -> DanmakuMatch.read(parseItems(read(response))), success, error));
            return () -> {
                asked.incrementAndGet();
                call.cancel();
            };
        } catch (RuntimeException e) {
            ApiCallback.post(asked.get(), asked, () -> error.accept(e));
            return asked::incrementAndGet;
        }
    }

    private static Call newCall(String name, String episode) {
        name = Trans.t2s(name);
        episode = Trans.t2s(episode);
        String url = DanmakuSetting.getEffectiveApiUrl();
        return url.contains("{name}") || url.contains("{episode}") ? getCall(url, name, episode) : postCall(url, name, episode);
    }

    private static Call getCall(String url, String name, String episode) {
        String target = url.replace("{name}", Uri.encode(name)).replace("{episode}", Uri.encode(episode));
        return boundedClient().newCall(new Request.Builder().url(target).get().build());
    }

    private static Call postCall(String url, String name, String episode) {
        ArrayMap<String, String> params = new ArrayMap<>();
        params.put("name", name);
        params.put("episode", episode);
        return boundedClient().newCall(new Request.Builder().url(url).post(OkHttp.toBody(params)).build());
    }

    private static okhttp3.OkHttpClient boundedClient() {
        okhttp3.OkHttpClient client = bounded;
        if (client != null) return client;
        synchronized (DanmakuApi.class) {
            client = bounded;
            if (client == null) {
                client = OkHttp.client().newBuilder()
                        .connectTimeout(REQUEST_TIMEOUT_MS, TimeUnit.MILLISECONDS)
                        .readTimeout(REQUEST_TIMEOUT_MS, TimeUnit.MILLISECONDS)
                        .writeTimeout(REQUEST_TIMEOUT_MS, TimeUnit.MILLISECONDS)
                        .callTimeout(REQUEST_TIMEOUT_MS, TimeUnit.MILLISECONDS)
                        .build();
                bounded = client;
            }
            return client;
        }
    }

    private static String read(Response response) throws IOException {
        if (!response.isSuccessful()) throw new IOException("HTTP " + response.code() + " " + response.message());
        okhttp3.ResponseBody body = response.body();
        if (body == null) throw new IOException(ResUtil.getString(R.string.error_empty));
        long length = body.contentLength();
        if (length > MAX_RESPONSE_BYTES) throw new IOException("Danmaku response too large");
        Charset charset = StandardCharsets.UTF_8;
        if (body.contentType() != null && body.contentType().charset(StandardCharsets.UTF_8) != null) {
            charset = body.contentType().charset(StandardCharsets.UTF_8);
        }
        ByteArrayOutputStream out = new ByteArrayOutputStream((int) Math.max(0, Math.min(length, MAX_RESPONSE_BYTES)));
        byte[] buffer = new byte[8192];
        int count;
        int total = 0;
        try (var input = body.byteStream()) {
            while ((count = input.read(buffer)) != -1) {
                if (count > MAX_RESPONSE_BYTES - total) throw new IOException("Danmaku response too large");
                out.write(buffer, 0, count);
                total += count;
            }
        }
        String text = new String(out.toByteArray(), charset);
        if (TextUtils.isEmpty(text.trim())) throw new IOException(ResUtil.getString(R.string.error_empty));
        return text;
    }

    static List<Danmaku> parseItems(String text) {
        List<Danmaku> parsed = Danmaku.arrayFrom(text);
        if (parsed == null || parsed.isEmpty()) return List.of();
        List<Danmaku> result = new ArrayList<>(Math.min(parsed.size(), MAX_RESULTS));
        Set<String> urls = new LinkedHashSet<>();
        for (Danmaku item : parsed) {
            if (item == null || item.isEmpty() || !urls.add(item.getUrl())) continue;
            result.add(item);
            if (result.size() >= MAX_RESULTS) break;
        }
        return result;
    }
}
