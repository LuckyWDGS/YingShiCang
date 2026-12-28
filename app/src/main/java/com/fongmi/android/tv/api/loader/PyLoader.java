package com.fongmi.android.tv.api.loader;

import com.fongmi.android.tv.App;
import com.fongmi.chaquo.Loader;
import com.github.catvod.crawler.Spider;

import java.util.Map;
import java.util.concurrent.CancellationException;
import java.util.concurrent.ConcurrentHashMap;

public class PyLoader {

    private final ConcurrentHashMap<String, Spider> spiders;
    // A start that just failed is not tried again for a minute, as with a plugin package (JarFailures).
    private final JarFailures failures = new JarFailures();
    private volatile Loader loader;
    private volatile String recent;

    private static final String FAILED = "Python源插件初始化失败";

    public PyLoader() {
        spiders = new ConcurrentHashMap<>();
    }

    private synchronized Loader runtime() {
        if (loader == null) loader = new Loader();
        return loader;
    }

    public void clear() {
        spiders.values().forEach(Spider::destroy);
        spiders.clear();
        failures.clear();
        recent = null;
    }

    public void setRecent(String recent) {
        this.recent = recent;
    }

    int started() {
        return spiders.size();
    }

    /** An already initialized spider, without loading or waiting; null otherwise. */
    public Spider cachedSpider(String key, String api, String ext) {
        return spiders.get(key + "\0" + api + "\0" + ext);
    }

    /**
     * Throws when the source cannot be started, as the other two loaders do. It used to answer with an empty spider that
     * was kept until the next load of the configuration: one failed download left the source without a word for the whole
     * evening (2026-12-26, found in review).
     */
    public Spider getSpider(String key, String api, String ext) {
        String identity = key + "\0" + api + "\0" + ext;
        Spider started = spiders.get(identity);
        if (started != null) return started;
        // Said before anything is tried: it is the caller's mistake and no failure of the source's.
        if (android.os.Looper.myLooper() == android.os.Looper.getMainLooper())
            throw new IllegalStateException("Python 源必须在后台加载");
        RuntimeException recentFailure = failures.recent(identity, System.currentTimeMillis());
        if (recentFailure != null) throw new IllegalStateException(FAILED, recentFailure);
        return spiders.computeIfAbsent(identity, k -> {
            try {
                Spider spider = runtime().spider(api);
                spider.siteKey = key;
                long trail = com.fongmi.android.tv.diagnostics.CrashTrail.begin("py.init");
                try {
                    spider.init(App.get(), ext);
                } finally {
                    com.fongmi.android.tv.diagnostics.CrashTrail.end(trail);
                }
                failures.loaded(identity);
                return spider;
            } catch (Throwable e) {
                Throwable cause = e;
                for (int i = 0; i < 8 && cause.getCause() != null; i++) cause = cause.getCause();
                // Only the kind: a script's own message can hold its address.
                com.fongmi.android.tv.diagnostics.DiagnosticLog.write(App.get(), "plugin_load_failed", FAILED + " " + cause.getClass().getSimpleName());
                RuntimeException failure = new IllegalStateException(FAILED, e);
                if (calledOff(e)) Thread.currentThread().interrupt();
                else failures.failed(identity, System.currentTimeMillis(), failure);
                throw failure;
            }
        });
    }

    /**
     * A search that was stopped or a load called off says nothing about the source. PythonRuntime ends such a start with
     * a CancellationException, and the title could not be opened for a minute after the first Python start was left
     * (2026-12-26, found in review).
     */
    static boolean calledOff(Throwable error) {
        if (Thread.currentThread().isInterrupted()) return true;
        for (int i = 0; error != null && i < 9; i++, error = error.getCause())
            if (error instanceof InterruptedException || error instanceof CancellationException) return true;
        return false;
    }

    public Object[] proxy(Map<String, String> params) throws Exception {
        if (recent == null) return null;
        return BaseLoader.get().getSpider(recent).proxy(params);
    }
}
