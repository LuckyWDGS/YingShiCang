package com.fongmi.android.tv.api;

import android.os.SystemClock;
import android.text.TextUtils;

import androidx.annotation.NonNull;
import androidx.collection.ArrayMap;

import com.fongmi.android.tv.App;
import com.fongmi.android.tv.Constant;
import com.fongmi.android.tv.R;
import com.fongmi.android.tv.api.compat.WoggAddressCompatibility;
import com.fongmi.android.tv.api.config.VodConfig;
import com.fongmi.android.tv.api.loader.BaseLoader;
import com.fongmi.android.tv.bean.Class;
import com.fongmi.android.tv.bean.Result;
import com.fongmi.android.tv.bean.Site;
import com.fongmi.android.tv.bean.Vod;
import com.fongmi.android.tv.cloudlogin.CloudLoginChooser;
import com.fongmi.android.tv.diagnostics.DiagnosticLog;
import com.fongmi.android.tv.player.extractor.Source;
import com.fongmi.android.tv.utils.ResUtil;
import com.fongmi.android.tv.utils.Sniffer;
import com.github.catvod.crawler.Spider;
import com.github.catvod.crawler.SpiderDebug;
import com.github.catvod.net.NetTrace;
import com.github.catvod.net.OkHttp;
import com.github.catvod.utils.Prefers;
import com.github.catvod.utils.Util;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.WeakHashMap;
import java.util.concurrent.Callable;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;

import okhttp3.Call;
import okhttp3.Response;
import okhttp3.OkHttpClient;
import java.util.function.Consumer;

public class SiteApi {

    /*
     * A few bundled crawler jars contain native Go helpers (notably their
     * danmaku search implementation).  Those helpers share one Go runtime per
     * class loader and are not safe when two Spider instances from the same jar
     * enter it concurrently.  Aggregate search deliberately runs crawlers in
     * parallel, so serialize only calls that belong to the same plugin loader;
     * unrelated jars and normal HTTP sources keep their existing parallelism.
     */
    /*
     * Keep the gate weak.  A configuration refresh replaces DexClassLoader
     * instances; a strong key here would retain every old loader (and its
     * complete plugin dex/native graph) for the lifetime of the process.
     */
    private static final Map<ClassLoader, Semaphore> CRAWLER_GATES =
            Collections.synchronizedMap(new WeakHashMap<>());

    /*
     * A search can contain dozens of type-3 sources.  Creating/initializing
     * all of their spiders at once is both wasteful and unsafe for third-party
     * native helpers on low-memory TV devices.  Keep the executor lane
     * independent so HTTP sources can still make progress, but bound the
     * crawler initialization and the single-process Python bridge separately.
     */
    private static final int CRAWLER_STARTS = 4;
    private static final Semaphore CRAWLER_INIT_GATE = new Semaphore(CRAWLER_STARTS, true);

    static {
        // A callback of the audited source that never returns no longer holds the instance (heldMs only).
        WoggAddressCompatibility.onAbandoned(detail -> com.fongmi.android.tv.diagnostics.DiagnosticLog.write(null, "source_lock_abandoned", detail));
    }

    private static Semaphore crawlerGate(Spider spider) {
        ClassLoader loader = spider.getClass().getClassLoader();
        ClassLoader key = loader == null ? SiteApi.class.getClassLoader() : loader;
        synchronized (CRAWLER_GATES) {
            return CRAWLER_GATES.computeIfAbsent(key, ignored -> new Semaphore(1, true));
        }
    }

    /** The only bundled crawler with a shared native runtime that was audited as non-reentrant. */
    private static boolean isAppSx(Spider spider) {
        if (spider == null) return false;
        String name = spider.getClass().getName();
        return "com.github.catvod.spider.AppSx".equals(name)
                || "com.github.catvod.spider.AppSxGuard".equals(name);
    }

    private static boolean usesPythonBridge(Spider spider) {
        String name = spider.getClass().getName();
        return name.startsWith("com.fongmi.chaquo.")
                || com.fongmi.android.tv.api.compat.PythonPluginCompatibility.requiresRuntime(spider);
    }

    private static <T> T withPermit(Semaphore gate, Callable<T> operation) throws Exception {
        gate.acquire();
        try { return operation.call(); }
        finally { gate.release(); }
    }

    private static <T> T withPermit(Semaphore gate, SearchRequestScope scope, Callable<T> operation) throws Exception {
        boolean acquired = false;
        try {
            while (!acquired) {
                scope.checkCancellation();
                long wait = Math.min(50, scope.remainingMillis());
                acquired = gate.tryAcquire(wait, TimeUnit.MILLISECONDS);
            }
            scope.checkCancellation();
            return operation.call();
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            java.io.InterruptedIOException cancelled = new java.io.InterruptedIOException("Search cancelled");
            cancelled.initCause(interrupted);
            throw cancelled;
        } finally {
            if (acquired) gate.release();
        }
    }

    // The init gate bounds plugin creation only. An already initialized spider is returned
    // directly, so details and categories never queue behind a search's plugin start-ups.
    private static Spider crawler(Site site) throws Exception {
        Spider cached = site.cachedSpider();
        return cached != null ? cached : withPermit(CRAWLER_INIT_GATE, site::spider);
    }

    /** For the titles of 短剧漫剧, which only the search page needs: with the page left, its plugin is not started when the turn comes. */
    private static Spider crawlerForSearchPage(Site site) throws Exception {
        Spider cached = site.cachedSpider();
        return cached != null ? cached : withPermit(CRAWLER_INIT_GATE, () -> {
            if (!isSearchPageShown()) throw new java.util.concurrent.CancellationException("Search page left");
            return site.spider();
        });
    }

    private static Spider recentCrawler(Site site) throws Exception {
        site.recent();
        Spider cached = site.cachedSpider();
        return cached != null ? cached : withPermit(CRAWLER_INIT_GATE, site::spider);
    }

    private static final java.util.concurrent.ThreadPoolExecutor SEARCH_WARMUP = new java.util.concurrent.ThreadPoolExecutor(4, 4,
            30, TimeUnit.SECONDS, new java.util.concurrent.LinkedBlockingQueue<>(), com.fongmi.android.tv.utils.BackgroundThreads.factory("search-warmup"));
    static { SEARCH_WARMUP.allowCoreThreadTimeOut(true); }
    private static volatile long warmedRevision = Long.MIN_VALUE;

    /**
     * Starts the search plugins while the keyword is still being typed (user 2026-10-24: search felt
     * slow). A plugin started inside a search shares its 15 s deadline with the four-permit init
     * gate, so on a slow TV the last ones were interrupted mid-start every time and began again on
     * the next search. Started here, they finish once and stay cached; a search that arrives first
     * waits for the same start-up instead of running a second one. Queued once per configuration, and
     * begun only while the search page or its results are on the screen (StartsAhead).
     */
    public static void prewarmSearch(List<Site> sites) {
        long revision = VodConfig.getDiscoveryRevision();
        if (sites.isEmpty() || warmedRevision == revision) return;
        warmedRevision = revision;
        List<StartsAhead.Plugin> plugins = new ArrayList<>();
        for (Site site : sites) if (site.isSearchable() && isSpider(site) && site.cachedSpider() == null) plugins.add(ahead(site));
        SEARCH_AHEAD.add(revision, plugins);
    }

    /** The search page or its results came on the screen (onStart). */
    public static void searchPageShown() {
        SEARCH_AHEAD.shown();
    }

    /** One of the two is no longer on the screen (onStop); once neither is, no further plugin is started ahead. */
    public static void searchPageHidden() {
        SEARCH_AHEAD.hidden();
    }

    public static boolean isSearchPageShown() {
        return SEARCH_AHEAD.isShown();
    }

    /** Starts one plugin on the calling thread unless it is already running; true when it was started now. */
    public static boolean warm(Site site) {
        if (site == null || !isSpider(site) || site.cachedSpider() != null || site.knownMissing()) return false;
        try { withPermit(CRAWLER_INIT_GATE, site::spider); return true; }
        catch (InterruptedException interrupted) { Thread.currentThread().interrupt(); return false; }
        catch (Throwable ignored) { return false; /* Opening or searching reports its own failure. */ }
    }

    /** Starts one plugin before those of prewarmSearch, unless it is already running. */
    public static void prewarm(Site site) {
        if (site == null || !isSpider(site) || site.cachedSpider() != null) return;
        SEARCH_AHEAD.addFirst(VodConfig.getDiscoveryRevision(), ahead(site));
    }

    private static StartsAhead.Plugin ahead(Site site) {
        return new StartsAhead.Plugin(plugin(site), () -> site.cachedSpider() != null || site.knownMissing(), site::spider);
    }

    // The gate's four permits decide how many start at once; as many again may go on after their search (PluginStarts).
    private static final PluginStarts SEARCH_STARTS = searchStarts();
    // Longer than the 15 s a search gives its source: what ends in this time is there for the next search.
    private static final long PLUGIN_START_MS = 30_000;
    private static final StartsAhead SEARCH_AHEAD = new StartsAhead(SEARCH_STARTS, SEARCH_WARMUP, CRAWLER_STARTS, VodConfig::getDiscoveryRevision,
            line -> DiagnosticLog.write(App.get(), "search_warmup", line + " started=" + BaseLoader.get().started()));

    private static PluginStarts searchStarts() {
        // One for each source searched at once, for the starts that go on without one and for those ahead (SEARCH_WARMUP).
        int threads = com.fongmi.android.tv.utils.Task.SEARCH_CRAWLER_PARALLELISM + 2 * CRAWLER_STARTS;
        java.util.concurrent.ThreadPoolExecutor workers = new java.util.concurrent.ThreadPoolExecutor(threads, threads, 30, TimeUnit.SECONDS,
                new java.util.concurrent.LinkedBlockingQueue<>(), com.fongmi.android.tv.utils.BackgroundThreads.factory("search-start"));
        workers.allowCoreThreadTimeOut(true);
        return new PluginStarts(workers, com.fongmi.android.tv.utils.Task.scheduler(), CRAWLER_INIT_GATE, CRAWLER_STARTS, PLUGIN_START_MS);
    }

    private static Spider searchSpider(Site site, SearchRequestScope scope) throws Exception {
        Spider cached = site.cachedSpider();
        if (cached != null) return cached;
        return SEARCH_AHEAD.start(plugin(site), scope::remainingMillis, site::spider);
    }

    /** The loader keeps a plugin by the same four, until the configuration is loaded anew. */
    private static List<Object> plugin(Site site) {
        return List.of(VodConfig.getDiscoveryRevision(), site.getKey(), site.getApi(), site.getExt(), site.getJar());
    }

    /**
     * How long a request of the 短剧漫剧 plugin may go without an answer. Its first call in a process registers a device at
     * a server of its own, and its other calls wait behind that. With that request unanswered the shared client's 30
     * seconds outlast the tab's 15 for a round, so each round queued behind what the one before had left (LDPlayer with
     * a silent server, 2026-12-22; a phone's log of that day has the same lines). The plugin asks again by itself, three
     * times a call: that now fits into one round. Its answered calls took 1.8 s at most (120 details and 782 play
     * addresses in the logs).
     */
    private static final int AI_DRAMA_WAIT_MS = 4000;

    private static final com.fongmi.android.tv.api.compat.AiDramaIdentity AI_DRAMA_IDENTITY = new com.fongmi.android.tv.api.compat.AiDramaIdentity(
            SystemClock::elapsedRealtime, line -> DiagnosticLog.write(App.get(), "drama_identity", line));

    /** The build AiDramaIdentity and UnbrokenSearch are made for: not those that run on Python. */
    private static boolean isJavaDrama(Site site, Spider spider) {
        return com.fongmi.android.tv.discovery.AiDramaRunner.supportedApi(site.getApi())
                && com.fongmi.android.tv.api.compat.PythonPluginCompatibility.isJavaAiDj(spider);
    }

    private static <T> T crawlerCall(Spider spider, String op, Callable<T> operation) throws Exception {
        return crawlerCall(spider, null, op, operation);
    }

    /** The call is on the crash trail while it runs: the log names it only once it has returned. */
    private static <T> T crawlerCall(Spider spider, SearchRequestScope scope, String op, Callable<T> operation) throws Exception {
        String api = trailName(spider);
        long trail = com.fongmi.android.tv.diagnostics.CrashTrail.begin(api + "." + op);
        try {
            return gatedCall(spider, scope, bounded(api, operation));
        } finally {
            com.fongmi.android.tv.diagnostics.CrashTrail.end(trail);
        }
    }

    /** The call, its requests given up sooner where one without an answer is known to hold the plugin. */
    static <T> Callable<T> bounded(String api, Callable<T> operation) {
        return com.fongmi.android.tv.discovery.AiDramaRunner.supportedApi(api)
                ? () -> com.github.catvod.net.WaitLimit.within(AI_DRAMA_WAIT_MS, operation) : operation;
    }

    private static String trailName(Spider spider) {
        try {
            return apiLabel(VodConfig.get().getSite(spider.siteKey).getApi());
        } catch (RuntimeException unknown) {
            return "none";
        }
    }

    private static <T> T gatedCall(Spider spider, SearchRequestScope scope, Callable<T> operation) throws Exception {
        // Chaquopy exposes one Python interpreter to the whole process.  A
        // class-loader gate alone cannot protect Python-backed spiders because
        // they may be loaded by different JARs, so serialize all bridge calls.
        if (usesPythonBridge(spider)) {
            try {
                // Compatibility helpers may call the same Python bridge
                // outside this method; share their process-wide gate.
                return scope == null
                        ? com.fongmi.android.tv.api.compat.PythonPluginCompatibility.withRuntimeGate(operation)
                        : com.fongmi.android.tv.api.compat.PythonPluginCompatibility.withRuntimeGate(scope, operation);
            } catch (InterruptedException interrupted) {
                Thread.currentThread().interrupt();
                java.io.InterruptedIOException cancelled = new java.io.InterruptedIOException("Search cancelled");
                cancelled.initCause(interrupted);
                throw cancelled;
            }
        }

        // A few bundled crawler jars contain native Go helpers (notably their
        // danmaku search implementation).  Those helpers share one Go runtime
        // per class loader and are not safe when two instances from the same
        // jar enter it concurrently.  Serialize only that known unsafe
        // implementation; unrelated jars keep their parallelism.
        if (!isAppSx(spider)) return operation.call();
        Semaphore gate = crawlerGate(spider);
        return scope == null ? withPermit(gate, operation) : withPermit(gate, scope, operation);
    }

    private static boolean directMedia(String url) {
        String scheme = android.net.Uri.parse(url).getScheme();
        return ("http".equalsIgnoreCase(scheme) || "https".equalsIgnoreCase(scheme) || "content".equals(scheme) || "file".equals(scheme))
                && Sniffer.isVideoFormat(url);
    }


    public static final String PUSH = "push_agent";

    public static String call(@NonNull Site site, @NonNull ArrayMap<String, String> params) throws IOException {
        // Discovery can expose non-home type-4 sources whose extension has never
        // passed through homeContent(). Resolve it without changing the origin Site.
        OkHttpClient resolvedClient = sourceClient(site.getTimeout());
        if (site.getType() == 4 && site.getExt().startsWith("http")) {
            resolvedClient = sourceClient(Math.min(20000, Math.max(5000, site.getTimeout())));
            site = App.gson().fromJson(App.gson().toJson(site), Site.class);
            discoveryExtension(site, resolvedClient, call -> {});
        }
        if (!site.getExt().isEmpty()) params.put("extend", site.getExt());
        Call prototype = site.getExt().length() <= 1000 ? OkHttp.newCall(site.getApi(), site.getHeader(), params) : OkHttp.newCall(site.getApi(), site.getHeader(), OkHttp.toBody(params));
        Call call = resolvedClient.newCall(prototype.request());
        try (Response response = call.execute()) {
            if (!response.isSuccessful()) throw new IOException("HTTP " + response.code());
            if (response.body() == null) throw new IOException("Empty source response");
            String body = response.body().string();
            if (body.trim().isEmpty()) throw new IOException("Empty source response");
            return body;
        }
    }

    static OkHttpClient sourceClient(long timeoutMillis) {
        return OkHttp.client().newBuilder().callTimeout(Math.max(1, timeoutMillis), TimeUnit.MILLISECONDS).build();
    }

    private static boolean isSpider(@NonNull Site site) {
        return site.getType() == 3;
    }

    private static <T> T spiderCall(Spider spider, String op, long budgetMillis, Callable<T> operation) throws Exception {
        return crawlerCall(spider, op, () -> WoggAddressCompatibility.call(spider, budgetMillis, () -> {}, operation));
    }

    /** Like spiderCall, but time the source spends in its own login dialog does not use up the budget. */
    private static <T> T loginAwareCall(Spider spider, String op, long budgetMillis, Callable<T> operation) throws Exception {
        java.util.function.LongSupplier paused = com.fongmi.android.tv.cloudlogin.LoginWait::pausedMillis;
        long started = System.nanoTime(), base = paused.getAsLong();
        WoggAddressCompatibility.RemainingMillis remaining = () -> budgetMillis + (paused.getAsLong() - base)
                - java.util.concurrent.TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - started);
        return crawlerCall(spider, op, () -> WoggAddressCompatibility.call(spider, remaining, paused, () -> {}, operation));
    }

    private static long discoveryBudget(Site site) {
        return Math.min(20000, Math.max(5000, site.getTimeout()));
    }

    private static String ac(int type) {
        return type == 0 ? "videolist" : "detail";
    }

    /** Classification-only probing must not consume home recommendations or change recent playback. */
    public static void discoveryExtension(Site privateCopy, OkHttpClient client, Consumer<Call> calls) throws IOException {
        if (privateCopy.getType() != 4 || !privateCopy.getExt().startsWith("http")) return;
        Call call = client.newCall(new okhttp3.Request.Builder().url(privateCopy.getExt()).build());
        calls.accept(call);
        try (Response response = call.execute()) {
            if (!response.isSuccessful() || response.body() == null) throw new IOException("Source extension unavailable");
            String body = response.body().string();
            if (body.trim().isEmpty()) throw new IOException("Source extension unavailable");
            privateCopy.setExt(body);
        }
    }

    public static Result discoveryClasses(Site site, OkHttpClient client, Consumer<Call> calls) throws Exception {
        if (isSpider(site)) {
            // Search is the only aggregate path which initializes many third
            // party spiders at once.  Keep initialization bounded so a slow
            // config cannot create dozens of Dex/Python/native runtimes in
            // parallel on a TV device.
            Spider spider = crawler(site);
            String home = com.fongmi.android.tv.api.compat.AiDramaFilterCompatibility.classes(site, spider,
                    spiderCall(spider, "home", discoveryBudget(site), () -> spider.homeContent(true)), client, calls);
            Result result = discoveryResult(home, 3, "class");
            setDiscoveryTypes(site, result);
            return result;
        }
        ArrayMap<String, String> params = new ArrayMap<>();
        if (site.getType() == 4) params.put("filter", "true");
        String body = discoveryCall(site, params, client, calls);
        Result result = discoveryResult(body, site.getType(), "class");
        setDiscoveryTypes(site, result);
        return result;
    }

    /** Audited AI static types only: this does not wait for web topic metadata or consume recommendations. */
    public static Result discoveryNativeAiClasses(Site site) throws Exception {
        return discoveryNativeAiClasses(site, false);
    }

    public static Result discoveryNativeAiClasses(Site site, boolean forSearchPage) throws Exception {
        if (!isSpider(site)) throw new IOException("AI source native runtime unavailable");
        Spider spider = forSearchPage ? crawlerForSearchPage(site) : crawler(site);
        Result result = discoveryResult(com.fongmi.android.tv.api.compat.AiDramaFilterCompatibility.nativeClasses(
                spider, spiderCall(spider, "home", discoveryBudget(site), () -> spider.homeContent(true))), 3, "class");
        setDiscoveryTypes(site, result);
        return result;
    }

    /** Uses the captured Site, rather than looking its key up in a possibly changed configuration. */
    public static Result discoveryPage(Site site, String tid, int page, Map<String, String> extend,
                                       OkHttpClient client, Consumer<Call> calls) throws Exception {
        if (isSpider(site)) {
            Spider spider = crawler(site);
            String compatible = com.fongmi.android.tv.api.compat.AiDramaFilterCompatibility.page(site, spider, tid, page, extend, client, calls);
            return discoveryResult(compatible != null ? compatible
                    : spiderCall(spider, "category", discoveryBudget(site),
                            () -> spider.categoryContent(tid, String.valueOf(page), true, new HashMap<>(extend))), 3, "list");
        }
        ArrayMap<String, String> params = new ArrayMap<>();
        if (site.getType() == 1 && !extend.isEmpty()) params.put("f", App.gson().toJson(extend));
        if (site.getType() == 4) params.put("ext", Util.base64(App.gson().toJson(extend), Util.URL_SAFE));
        params.put("ac", ac(site.getType())); params.put("t", tid); params.put("pg", String.valueOf(page));
        return discoveryResult(discoveryCall(site, params, client, calls), site.getType(), "list");
    }

    private static String discoveryCall(Site site, ArrayMap<String, String> params, OkHttpClient client, Consumer<Call> calls) throws IOException {
        if (!site.getExt().isEmpty()) params.put("extend", site.getExt());
        Call prototype = site.getExt().length() <= 1000 ? OkHttp.newCall(site.getApi(), site.getHeader(), params)
                : OkHttp.newCall(site.getApi(), site.getHeader(), OkHttp.toBody(params));
        Call call = client.newCall(prototype.request());
        calls.accept(call);
        try (Response response = call.execute()) {
            if (!response.isSuccessful() || response.body() == null) throw new IOException("Source unavailable");
            return response.body().string();
        }
    }

    private static Result discoveryResult(String body, int type, String field) throws IOException {
        if (body == null || body.trim().isEmpty()) {
            if (type == 3) return Result.empty(); // Optional crawler method unsupported.
            throw new IOException("Empty source response");
        }
        if (type != 0) {
            try {
                var value = com.google.gson.JsonParser.parseString(body);
                // The crawler base implementation can return an empty object when
                // it has no category-browsing capability. Malformed class fields or
                // error payloads still go through schema validation and fail.
                if (type == 3 && field.equals("class") && value.isJsonObject()
                        && value.getAsJsonObject().size() == 0) return Result.empty();
                if (!value.isJsonObject() || !value.getAsJsonObject().has(field)
                        || !value.getAsJsonObject().get(field).isJsonArray()) throw new IOException("Source schema unavailable");
                Result result = App.gson().fromJson(body, Result.class).trans();
                if (field.equals("list")) {
                    var raw = value.getAsJsonObject().getAsJsonArray(field);
                    for (int i = 0; i < raw.size() && i < result.getList().size(); i++)
                        if (raw.get(i).isJsonObject() && result.getList().get(i) != null)
                            result.getList().get(i).setDiscoveryAdult(com.fongmi.android.tv.discovery.DiscoveryContentGate.isAdultMetadata(raw.get(i).getAsJsonObject()));
                } else if (field.equals("class")) {
                    var raw = value.getAsJsonObject().getAsJsonArray(field);
                    for (int i = 0; i < raw.size() && i < result.getTypes().size(); i++) {
                        if (raw.get(i).isJsonObject() && result.getTypes().get(i) != null) {
                            result.getTypes().get(i).setDiscoveryAdult(com.fongmi.android.tv.discovery.DiscoveryContentGate.isAdultMetadata(raw.get(i).getAsJsonObject()));
                            setDiscoveryFilterMetadata(raw.get(i).getAsJsonObject().get("filters"), result.getTypes().get(i).getFilters());
                        }
                    }
                    var filters = value.getAsJsonObject().get("filters");
                    if (filters != null && filters.isJsonObject()) result.getFilters().forEach((id, parsed) ->
                            setDiscoveryFilterMetadata(filters.getAsJsonObject().get(id), parsed));
                }
                return result;
            } catch (RuntimeException error) { throw new IOException("Invalid source response", error); }
        } else if (!body.contains("<rss") || !body.contains("<" + field)) throw new IOException("Invalid XML source response");
        try { return new org.simpleframework.xml.core.Persister().read(Result.class, body, false).trans(); }
        catch (Exception error) { throw new IOException("Invalid XML source response", error); }
    }

    private static void setDiscoveryFilterMetadata(com.google.gson.JsonElement raw, List<com.fongmi.android.tv.bean.Filter> parsed) {
        if (raw == null || raw.isJsonNull()) return;
        List<com.google.gson.JsonElement> rawFilters = new ArrayList<>();
        if (raw.isJsonObject()) rawFilters.add(raw);
        else if (raw.isJsonArray()) raw.getAsJsonArray().forEach(rawFilters::add);
        for (var rawFilter : rawFilters) {
            if (!rawFilter.isJsonObject()) continue;
            var object = rawFilter.getAsJsonObject();
            String key = discoveryText(object.get("key"));
            var choices = object.get("value");
            if (key.isEmpty() || choices == null || !choices.isJsonArray()) continue;
            for (var filter : parsed) if (key.equals(filter.getKey())) {
                for (var choice : choices.getAsJsonArray()) {
                    if (!choice.isJsonObject()) continue;
                    String declaredValue = discoveryText(choice.getAsJsonObject().get("v")).trim();
                    if (!com.fongmi.android.tv.discovery.DiscoveryContentGate.isAdultMetadata(choice.getAsJsonObject())) continue;
                    for (var value : filter.getValue()) if (value != null && declaredValue.equals(value.getV())) value.setDiscoveryAdult(true);
                }
            }
        }
    }

    private static String discoveryText(com.google.gson.JsonElement value) {
        return value != null && value.isJsonPrimitive() ? value.getAsString() : "";
    }

    private static void setDiscoveryTypes(Site site, Result result) {
        result.getTypes().forEach(type -> {
            if (result.getFilters().containsKey(type.getTypeId())) type.setFilters(result.getFilters().get(type.getTypeId()));
        });
        if (!site.getCategories().isEmpty()) result.setTypes(result.getTypes().stream()
                .filter(type -> site.getCategories().contains(type.getTypeName())).toList());
    }

    @NonNull
    public static Result homeContent(@NonNull Site site) throws Exception {
        return homeContent(site, false, SystemClock.elapsedRealtime() + Constant.TIMEOUT_VOD);
    }

    /**
     * After a crash the first plugin asked is left out once, so that Home, which asks by itself, does not end the same way
     * again. A page the user opened ({@code opened}) is not Home: left out, it said that the source had nothing.
     * {@code deadline} (SystemClock.elapsedRealtime) is when the caller stops waiting.
     */
    @NonNull
    public static Result homeContent(@NonNull Site site, boolean opened, long deadline) throws Exception {
        if (isSpider(site)) {
            Spider spider = recentCrawler(site);
            boolean crash = !opened && Prefers.getBoolean("crash");
            String home = crash ? "" : spiderCall(spider, "home", Constant.TIMEOUT_VOD, () -> spider.homeContent(true));
            // On a thread of its own, so that one without an answer can be given up; not of the pool this call came from.
            long left = HomeCards.videoMs(deadline - SystemClock.elapsedRealtime());
            String video = crash ? "" : HomeCards.video(com.fongmi.android.tv.utils.Task.largeExecutor(), left,
                    () -> spiderCall(spider, "homeVideo", left, spider::homeVideoContent));
            Prefers.put("crash", false);
            SpiderDebug.log("home", home);
            SpiderDebug.log("homeVideo", video);
            Result result = Result.fromJson(home);
            result.setList(HomeCards.merge(result.getList(), cards(video)));
            setTypes(site, result);
            return result;
        } else if (site.getType() == 4) {
            ArrayMap<String, String> params = new ArrayMap<>();
            params.put("filter", "true");
            String homeContent = call(site, params);
            SpiderDebug.log("home", homeContent);
            Result result = Result.fromJson(homeContent);
            setTypes(site, result);
            return result;
        } else {
            Call prototype = OkHttp.newCall(site.getApi(), site.getHeader());
            try (Response response = sourceClient(site.getTimeout()).newCall(prototype.request()).execute()) {
                String homeContent = readRequiredBody(response, "Source unavailable", "Empty source response");
                SpiderDebug.log("home", homeContent);
                Result result = Result.fromType(site.getType(), homeContent);
                fetchPic(site, result);
                setTypes(site, result);
                return result;
            }
        }
    }

    /** The second list of a home page; one that cannot be read does not take the first with it. */
    private static List<Vod> cards(String video) {
        try {
            return Result.fromJson(video).getList();
        } catch (RuntimeException unreadable) {
            return new ArrayList<>();
        }
    }

    @NonNull
    public static Result categoryContent(@NonNull String key, @NonNull String tid, @NonNull String page, boolean filter, @NonNull HashMap<String, String> extend) throws Exception {
        SpiderDebug.log("category", "key=%s,tid=%s,page=%s,filter=%s,extend=%s", key, tid, page, filter, extend);
        Site site = VodConfig.get().getSite(key);
        if (isSpider(site)) {
            Spider spider = recentCrawler(site);
            String categoryContent = spiderCall(spider, "category", Constant.TIMEOUT_VOD,
                    () -> spider.categoryContent(tid, page, filter, extend));
            SpiderDebug.log("category", categoryContent);
            return Result.fromJson(categoryContent);
        } else {
            ArrayMap<String, String> params = new ArrayMap<>();
            if (site.getType() == 1 && !extend.isEmpty()) params.put("f", App.gson().toJson(extend));
            if (site.getType() == 4) params.put("ext", Util.base64(App.gson().toJson(extend), Util.URL_SAFE));
            params.put("ac", ac(site.getType()));
            params.put("t", tid);
            params.put("pg", page);
            String categoryContent = call(site, params);
            SpiderDebug.log("category", categoryContent);
            return Result.fromType(site.getType(), categoryContent);
        }
    }

    private static void ensureLocalServer(String reason) {
        if (com.fongmi.android.tv.server.Server.get().ensureRunning()) DiagnosticLog.write(App.get(), "local_server_restarted", reason);
    }

    @NonNull
    public static Result detailContent(@NonNull String key, @NonNull String id) throws Exception {
        ensureLocalServer("detail");
        long start = SystemClock.elapsedRealtime();
        NetTrace.Recording net = NetTrace.begin();
        SPIDER_MS.set(-1L);
        try {
            Result result = detail(key, id);
            timing("source_detail", key, start, (result.getList().isEmpty() ? "empty" : "ok") + spiderMs() + " " + net.end());
            return result;
        } catch (Exception error) {
            timing("source_detail", key, start, failure(error) + spiderMs() + " " + net.end());
            throw error;
        } finally {
            net.end();
            SPIDER_MS.remove();
        }
    }

    @NonNull
    public static Result playerContent(@NonNull String key, @NonNull String flag, @NonNull String id) throws Exception {
        ensureLocalServer("player");
        long start = SystemClock.elapsedRealtime();
        NetTrace.Recording net = NetTrace.begin();
        SPIDER_MS.set(-1L);
        // As they are now: another configuration can be in place when the call fails, and its sources under the same key.
        Site asked = VodConfig.get().getSite(key);
        List<Site> sites = VodConfig.get().getSites();
        // Cloud-drive plugins show their login chooser while resolving the address.
        CloudLoginChooser.watch(true);
        try {
            Result result = player(asked, key, flag, id);
            timing("source_player", key, start, played(result) + " drive=" + drive(flag) + spiderMs() + " " + net.end());
            com.fongmi.android.tv.cloudlogin.DriveLogins.played(flag, !result.getUrl().isEmpty(), asked, sites);
            return result;
        } catch (Exception error) {
            timing("source_player", key, start, failure(error) + " drive=" + drive(flag) + spiderMs() + " " + net.end());
            com.fongmi.android.tv.cloudlogin.DriveLogins.failed(flag, error, asked, sites);
            throw error;
        } finally {
            net.end();
            SPIDER_MS.remove();
            CloudLoginChooser.watch(false);
            // The plugin drops or stores a login inside this call; the log says when one came or went.
            com.fongmi.android.tv.cloudlogin.DriveLogins.note();
        }
    }

    // Per calling thread: the plugin's own detail/player time, apart from the app's work around it.
    private static final ThreadLocal<Long> SPIDER_MS = new ThreadLocal<>();

    private static String spiderMs() {
        Long ms = SPIDER_MS.get();
        return (ms == null || ms < 0 ? "" : " spiderMs=" + ms) + waitMs();
    }

    /** Time a 玩偶哥哥-family call queued behind another callback of the same plugin instance. */
    private static String waitMs() {
        long wait = WoggAddressCompatibility.lastWaitMillis();
        return wait > 0 ? " waitMs=" + wait : "";
    }

    private static String played(Result result) {
        if (result.getUrl().isEmpty()) return "nourl";
        return result.getParse() == 1 || result.getJx() == 1 ? "parse" : "ok";
    }

    /** The exception and its root cause, as classes plus fixed keywords; messages may carry URLs. */
    static String failure(Throwable error) {
        Throwable root = error;
        for (int i = 0; i < 8 && root.getCause() != null && root.getCause() != root; i++) root = root.getCause();
        String outcome = NetTrace.reason(error);
        return root == error ? outcome : outcome + " cause=" + NetTrace.reason(root);
    }

    /** The cloud-drive family a line (flag) name refers to; anything else is "other". */
    static String drive(String flag) {
        return com.fongmi.android.tv.cloudlogin.DriveLogins.family(flag);
    }

    /** How long a source took to answer, so a slow line shows in uploaded logs; never URLs, titles or IDs. */
    private static void timing(String event, String key, long start, String outcome) {
        Site site = VodConfig.get().getSite(key);
        DiagnosticLog.write(App.get(), event, "api=" + apiLabel(site.getApi()) + " type=" + site.getType()
                + " ms=" + (SystemClock.elapsedRealtime() - start) + " outcome=" + outcome);
    }

    /**
     * A source's name for the log and the crash trail: its plugin class, or only its kind; never an address. The class
     * is what stands between one csp_ and the next (JarLoader), so whatever else a configuration writes there is no name.
     */
    public static String apiLabel(String api) {
        if (api == null || api.isEmpty()) return "none";
        if (api.startsWith("csp_")) return api.indexOf("csp_", 4) < 0 && api.matches("csp_[A-Za-z0-9_$.]+") ? api : "csp_unknown";
        if (api.contains(".js")) return "js";
        if (api.contains(".py")) return "py";
        return "http";
    }

    @NonNull
    private static Result detail(@NonNull String key, @NonNull String id) throws Exception {
        SpiderDebug.log("detail", "key=%s,id=%s", key, id);
        Site site = VodConfig.get().getSite(key);
        if (PUSH.equals(key) && (site.isEmpty() || directMedia(id))) {
            Vod vod = new Vod();
            vod.setId(id);
            vod.setName(id);
            vod.setPlayUrl(id);
            vod.setPlayFrom(ResUtil.getString(R.string.push));
            vod.setPic(ResUtil.getString(R.string.push_image));
            Source.get().parse(vod.setFlags());
            return Result.vod(vod);
        } else if (isSpider(site)) {
            Spider spider = recentCrawler(site);
            long spiderStart = SystemClock.elapsedRealtime();
            String detailContent;
            try {
                Callable<String> detail = () -> spiderCall(spider, "detail", Constant.TIMEOUT_VOD, () -> spider.detailContent(Arrays.asList(id)));
                detailContent = isJavaDrama(site, spider) ? AI_DRAMA_IDENTITY.ask(com.fongmi.android.tv.follow.FollowCheckScope.isActive(), detail, () -> spiderCall(spider, "renew", Constant.TIMEOUT_VOD,
                        () -> com.github.catvod.net.WaitLimit.withheld(() -> spider.searchContent("a", false)))) : detail.call();
            } finally {
                SPIDER_MS.set(SystemClock.elapsedRealtime() - spiderStart);
            }
            SpiderDebug.log("detail", detailContent);
            Result result = detailResult(site.getType(), detailContent);
            prepareDetail(result);
            return result;
        } else {
            ArrayMap<String, String> params = new ArrayMap<>();
            params.put("ac", ac(site.getType()));
            params.put("ids", id);
            String detailContent = call(site, params);
            SpiderDebug.log("detail", detailContent);
            Result result = detailResult(site.getType(), detailContent);
            prepareDetail(result);
            return result;
        }
    }

    private static void prepareDetail(Result result) throws Exception {
        Vod vod = result.getVod().setFlags();
        boolean hadEpisodes = com.fongmi.android.tv.resource.ResourceHealth.hasPlayableEntry(vod);
        Source.get().parse(vod);
        if (hadEpisodes && !com.fongmi.android.tv.resource.ResourceHealth.hasPlayableEntry(vod))
            throw new IOException("Source detail extraction unavailable");
    }

    private static Result detailResult(int type, String body) throws IOException {
        if (type != 0) return App.gson().fromJson(ResourceResponseSchema.json(body, true), Result.class).trans();
        ResourceResponseSchema.xml(body);
        try { return new org.simpleframework.xml.core.Persister().read(Result.class, body, false).trans(); }
        catch (Exception error) { throw new IOException("Invalid XML detail response"); }
    }

    @NonNull
    private static Result player(@NonNull Site site, @NonNull String key, @NonNull String flag, @NonNull String id) throws Exception {
        SpiderDebug.log("player", "key=%s,flag=%s,id=%s", key, flag, id);
        Source.get().stop();
        if (PUSH.equals(key) && directMedia(id)) {
            Result result = new Result();
            result.setUrl(id);
            result.setKey(key);
            result.setParse(0);
            result.setFlag(flag);
            return result;
        } else if (site.getType() == 3) {
            Spider spider = recentCrawler(site);
            long spiderStart = SystemClock.elapsedRealtime();
            String playerContent;
            try {
                playerContent = loginAwareCall(spider, "player", Constant.TIMEOUT_VOD,
                        () -> spider.playerContent(flag, id, VodConfig.get().getFlags()));
            } finally {
                SPIDER_MS.set(SystemClock.elapsedRealtime() - spiderStart);
            }
            SpiderDebug.log("player", playerContent);
            Result result = App.gson().fromJson(ResourceResponseSchema.json(playerContent, false), Result.class).trans();
            if (result.getFlag().isEmpty()) result.setFlag(flag);
            result.setUrl(Source.get().fetch(result));
            result.setHeader(site.getHeader());
            result.setKey(key);
            return result;
        } else if (site.getType() == 4) {
            ArrayMap<String, String> params = new ArrayMap<>();
            params.put("play", id);
            params.put("flag", flag);
            String playerContent = call(site, params);
            SpiderDebug.log("player", playerContent);
            Result result = App.gson().fromJson(ResourceResponseSchema.json(playerContent, false), Result.class).trans();
            if (result.getFlag().isEmpty()) result.setFlag(flag);
            result.setUrl(Source.get().fetch(result));
            result.setHeader(site.getHeader());
            result.setKey(key);
            return result;
        } else if (site.isEmpty() && "push_agent".equals(key)) {
            Result result = new Result();
            result.setUrl(id);
            result.setKey(key);
            result.setParse(0);
            result.setFlag(flag);
            result.setUrl(Source.get().fetch(result));
            SpiderDebug.log("player", result.toString());
            return result;
        } else {
            Result result = new Result();
            result.setUrl(id);
            result.setKey(key);
            result.setFlag(flag);
            result.setHeader(site.getHeader());
            result.setPlayUrl(site.getPlayUrl());
            result.setParse(Sniffer.isVideoFormat(id) && result.getPlayUrl().isEmpty() ? 0 : 1);
            result.setUrl(Source.get().fetch(result));
            SpiderDebug.log("player", result.toString());
            return result;
        }
    }

    @NonNull
    public static Result searchContent(@NonNull Site site, @NonNull String keyword, boolean quick, @NonNull String page) throws Exception {
        try (SearchTask task = searchTask(site, keyword, quick, page)) { return task.call(); }
    }

    public static SearchTask searchTask(Site site, String keyword, boolean quick, String page) {
        return new SearchTask(site, keyword, quick, page);
    }

    /** Used by both aggregate searches and single-source pagination so cancellation reaches HTTP. */
    public static final class SearchTask implements Callable<Result>, AutoCloseable {
        private final Site site;
        private final String keyword, page;
        private final boolean quick;
        // The first 20 failing sources a minute are named; each search's totals are in search_round.
        private static final com.fongmi.android.tv.diagnostics.LineBudget FAILURE_LINES = new com.fongmi.android.tv.diagnostics.LineBudget(20, 60_000);
        private final SearchRequestScope scope = new SearchRequestScope(com.fongmi.android.tv.Constant.TIMEOUT_SEARCH);

        private SearchTask(Site site, String keyword, boolean quick, String page) {
            this.site = site; this.keyword = keyword; this.quick = quick; this.page = page;
        }

        @Override public Result call() throws Exception {
            try {
                scope.checkCancellation();
                if (quick && !site.isQuickSearch()) return Result.empty();
                return searchContent(site, keyword, quick, page, scope);
            } catch (Exception error) {
                if (FAILURE_LINES.take(System.currentTimeMillis())) com.fongmi.android.tv.diagnostics.DiagnosticLog.write(App.get(), "source_search_failed",
                        "source=" + com.github.catvod.utils.Crypto.md5(site.getKey())
                                + " type=" + site.getType() + " error=" + error.getClass().getSimpleName());
                throw error;
            } finally { close(); }
        }

        @Override public void close() { scope.close(); }
        public boolean isCrawler() { return site.getType() == 3; }
    }

    private static Result searchContent(Site site, String keyword, boolean quick, String page, SearchRequestScope scope) throws Exception {
        SpiderDebug.log("search", "site=%s,keyword=%s,quick=%s,page=%s", site.getName(), keyword, quick, page);
        boolean hasPage = !page.equals("1");
        if (isSpider(site)) {
            Spider spider = searchSpider(site, scope);
            scope.checkCancellation();
            // Only the verified base implementation has no optional pagination.
            if (hasPage && SpiderSearchCapability.hasDefaultPagination(spider)) return Result.empty();
            Callable<String> search = () -> crawlerCall(spider, scope, "search", () -> WoggAddressCompatibility.search(spider,
                    scope::remainingMillis, scope::checkCancellation,
                    () -> hasPage ? spider.searchContent(keyword, quick, page) : spider.searchContent(keyword, quick)));
            String searchContent = isJavaDrama(site, spider) ? UnbrokenSearch.call(com.fongmi.android.tv.utils.Task.dramaSearchExecutor(), scope,
                    com.fongmi.android.tv.follow.FollowCheckScope.carried(search)) : search.call();
            scope.checkCancellation();
            if (!quick && com.fongmi.android.tv.api.compat.SixVSearchCompatibility.emptyFirstPage(searchContent, page)
                    && com.fongmi.android.tv.api.compat.SixVSearchCompatibility.supports(spider, site.getExt())) {
                searchContent = com.fongmi.android.tv.api.compat.SixVSearchCompatibility.search(site.getExt(), keyword, scope);
            }
            SpiderDebug.log("search", searchContent);
            // An implemented method returning blank or an error payload is a failed query.
            Result result = searchResult(3, searchContent);
            for (Vod vod : result.getList()) vod.setSite(site);
            return result;
        } else {
            ArrayMap<String, String> params = new ArrayMap<>();
            params.put("wd", keyword);
            params.put("quick", String.valueOf(quick));
            params.put("extend", "");
            if (hasPage) params.put("pg", page);
            Site requestSite = site;
            if (site.getType() == 4 && site.getExt().startsWith("http")) {
                requestSite = App.gson().fromJson(App.gson().toJson(site), Site.class);
                String extension = scope.execute(new okhttp3.Request.Builder().url(site.getExt()).build());
                if (extension.isEmpty()) throw new IOException("Source extension unavailable");
                requestSite.setExt(extension);
            }
            scope.checkCancellation();
            String searchContent = scope.execute(searchRequest(requestSite, params));
            SpiderDebug.log("search", searchContent);
            Result result = fetchSearchPic(requestSite, searchResult(site.getType(), searchContent), scope);
            scope.checkCancellation();
            for (Vod vod : result.getList()) vod.setSite(site);
            return result;
        }
    }

    private static Result searchResult(int type, String body) throws IOException {
        if (type == 0) {
            if (body == null || !body.contains("<rss") || !body.contains("<list"))
                throw new IOException("Invalid XML source search response");
            try { return new org.simpleframework.xml.core.Persister().read(Result.class, body, false).trans(); }
            catch (Exception error) { throw new IOException("Invalid XML source search response"); }
        }
        var object = SearchResponseSchema.json(body);
        try { return App.gson().fromJson(object, Result.class).trans(); }
        catch (RuntimeException error) { throw new IOException("Invalid source search fields"); }
    }

    private static okhttp3.Request searchRequest(Site site, ArrayMap<String, String> params) {
        if (!site.getExt().isEmpty()) params.put("extend", site.getExt());
        return (site.getExt().length() <= 1000 ? OkHttp.newCall(site.getApi(), site.getHeader(), params)
                : OkHttp.newCall(site.getApi(), site.getHeader(), OkHttp.toBody(params))).request();
    }

    static Result fetchSearchPic(Site site, Result result, SearchRequestScope scope) throws Exception {
        Vod first = result.getList().isEmpty() ? null : result.getList().get(0);
        if (site.getType() > 2 || first == null || !first.getPic().isEmpty()) return result;
        ArrayList<String> ids = new ArrayList<>();
        boolean empty = site.getCategories().isEmpty();
        for (Vod item : result.getList()) {
            if (item == null || (!empty && !site.getCategories().contains(item.getTypeName()))) continue;
            String id = item.getId();
            if (!id.isEmpty()) ids.add(id);
        }
        // Poster lookup is optional. A stale category declaration or id-less hit
        // must never erase valid search results when there is nothing to query.
        if (ids.isEmpty()) return result;
        if (!empty) result.setList(result.getList().stream()
                .filter(item -> item != null && ids.contains(item.getId())).toList());
        // Leave time for delivering the already valid hits before the overall source deadline.
        long optionalBudget;
        try { optionalBudget = Math.min(2000, scope.remainingMillis() - 250); }
        catch (java.io.InterruptedIOException timeout) { scope.checkCancellation(); return result; }
        if (optionalBudget <= 0) return result;
        ArrayMap<String, String> params = new ArrayMap<>();
        params.put("ac", ac(site.getType()));
        params.put("ids", TextUtils.join(",", ids));
        return SearchPosterEnrichment.apply(result, () -> Result.fromType(site.getType(),
                scope.execute(OkHttp.newCall(site.getApi(), site.getHeader(), params).request(), optionalBudget)));
    }

    @NonNull
    public static Result action(@NonNull String key, @NonNull String action) throws Exception {
        Site site = VodConfig.get().getSite(key);
        SpiderDebug.log("action", "key=%s,action=%s", key, action);
        if (site.getType() == 3) {
            Spider spider = recentCrawler(site);
            // The plugin's login window, when this is the action that opens it, is shown in the app's look.
            com.fongmi.android.tv.cloudlogin.DriveLoginWindow.expect();
            return Result.fromJson(spiderCall(spider, "action", Constant.TIMEOUT_VOD, () -> spider.action(action)));
        }
        if (site.getType() == 4) {
            if (!action.startsWith("http")) return Result.empty();
            okhttp3.Request request = new okhttp3.Request.Builder().url(action).build();
            try (Response response = sourceClient(site.getTimeout()).newCall(request).execute()) {
                return Result.fromJson(readRequiredBody(response, "Source unavailable", "Empty source response"));
            }
        }
        return Result.empty();
    }

    @NonNull
    public static Result fetchPic(@NonNull Site site, @NonNull Result result) throws Exception {
        Vod first = result.getList().isEmpty() ? null : result.getList().get(0);
        if (site.getType() > 2 || first == null || !first.getPic().isEmpty()) return result;
        ArrayList<String> ids = new ArrayList<>();
        boolean empty = site.getCategories().isEmpty();
        for (Vod item : result.getList()) {
            if (item == null || (!empty && !site.getCategories().contains(item.getTypeName()))) continue;
            String id = item.getId();
            if (!id.isEmpty()) ids.add(id);
        }
        // A missing/stale category declaration or an id-less home row must not
        // erase a perfectly usable home feed just because poster enrichment has
        // nothing it can query.
        if (ids.isEmpty()) return result;
        ArrayMap<String, String> params = new ArrayMap<>();
        params.put("ac", ac(site.getType()));
        params.put("ids", String.join(",", ids));
        // Poster lookup is an optional enrichment of an otherwise usable home
        // response.  A source frequently serves its home feed and detail
        // endpoint through different backends, so a 404, timeout or empty
        // response here must not make the whole home page fail.  Merge only
        // valid poster rows and retain the original identities/order when the
        // enrichment is unavailable or malformed.
        return SearchPosterEnrichment.apply(result, () -> {
            Call prototype = OkHttp.newCall(site.getApi(), site.getHeader(), params);
            // Detail lookup only fills missing posters; cap it so a slow or
            // unreachable endpoint cannot hold the entire home page hostage.
            long enrichmentTimeout = Math.max(1, Math.min(2000, site.getTimeout()));
            try (Response response = sourceClient(enrichmentTimeout).newCall(prototype.request()).execute()) {
                return Result.fromType(site.getType(),
                        readRequiredBody(response, "Source unavailable", "Empty source response"));
            }
        });
    }

    /**
     * Reads an HTTP source response only after checking its transport and body.
     * Empty responses are unavailable data, rather than an empty successful feed.
     */
    static String readRequiredBody(Response response, String unavailableMessage, String emptyMessage) throws IOException {
        if (!response.isSuccessful()) throw new IOException(unavailableMessage);
        if (response.body() == null) throw new IOException(emptyMessage);
        String body = response.body().string();
        if (body.trim().isEmpty()) throw new IOException(emptyMessage);
        return body;
    }

    private static void setTypes(@NonNull Site site, @NonNull Result result) {
        // A list of categories that ends in a comma has an empty place in it.
        if (result.getTypes().contains(null)) result.setTypes(result.getTypes().stream().filter(Objects::nonNull).toList());
        result.getTypes().stream().filter(type -> result.getFilters().containsKey(type.getTypeId())).forEach(type -> type.setFilters(result.getFilters().get(type.getTypeId())));
        if (site.getCategories().isEmpty()) return;
        Map<String, Class> typeByName = new HashMap<>();
        result.getTypes().forEach(type -> typeByName.put(type.getTypeName(), type));
        List<Class> types = site.getCategories().stream().map(typeByName::get).filter(Objects::nonNull).toList();
        if (!types.isEmpty()) result.setTypes(types);
    }
}
