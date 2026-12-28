package com.fongmi.android.tv.discovery;

import com.fongmi.android.tv.App;
import com.fongmi.android.tv.api.SiteApi;
import com.fongmi.android.tv.api.config.VodConfig;
import com.fongmi.android.tv.bean.Filter;
import com.fongmi.android.tv.bean.Result;
import com.fongmi.android.tv.bean.Site;
import com.fongmi.android.tv.bean.Vod;
import com.fongmi.android.tv.utils.BackgroundThreads;
import com.github.catvod.net.NetTrace;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.Callable;
import java.util.concurrent.CancellationException;
import java.util.concurrent.CompletionService;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorCompletionService;
import java.util.concurrent.Future;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.Consumer;
import java.util.function.LongSupplier;

import okhttp3.Call;
import okhttp3.OkHttpClient;

/** Independent native AiDj browsing; source order, category parameters and origin ids are retained. */
public final class AiDramaRunner {
    /** complete: the source itself said that these are all; the app also stops by itself (Pages), and more may lie behind that. */
    public record Batch(AiDramaCatalog catalog, AiDramaCatalog.State state, List<Vod> items,
                        boolean more, boolean failed, boolean metadataFailed, boolean finished, boolean complete) {}

    public static final class MetadataCache {
        private static final int MAX_ENTRIES = 32;
        private static final long TTL_NANOS = TimeUnit.MINUTES.toNanos(30);
        private record Entry(AiDramaCatalog catalog, long cachedAt) {}
        private final LongSupplier clock;
        private long revision = -1;
        private final Map<String, Entry> entries = new LinkedHashMap<>(16, .75f, true);
        public MetadataCache() { this(System::nanoTime); }
        MetadataCache(LongSupplier clock) { this.clock = clock; }
        synchronized AiDramaCatalog get(long scope, String signature) {
            if (scope < revision) return null;
            if (scope != revision) { revision = scope; entries.clear(); }
            Entry entry = entries.get(signature);
            if (entry == null) return null;
            // Read access affects LRU order, never the successful fetch's lifetime.
            if (clock.getAsLong() - entry.cachedAt >= TTL_NANOS) {
                entries.remove(signature); return null;
            }
            return entry.catalog;
        }
        synchronized void put(long scope, String signature, AiDramaCatalog catalog) {
            // Empty/error catalogs are retryable, and old work cannot replace a newer scope.
            if (scope == revision && retainedMetadata(catalog) != null) {
                entries.put(signature, new Entry(catalog, clock.getAsLong()));
                while (entries.size() > MAX_ENTRIES) entries.remove(entries.keySet().iterator().next());
            }
        }
        synchronized Restored restore(long scope, String signature, String owner, String saved) {
            AiDramaCatalog catalog = get(scope, signature);
            if (catalog == null) return null;
            AiDramaCatalog.State state = new AiDramaCatalog.State(catalog, owner);
            state.restore(saved);
            return new Restored(catalog, state);
        }
        public synchronized void clear() { revision = -1; entries.clear(); }
    }
    record Restored(AiDramaCatalog catalog, AiDramaCatalog.State state) {}

    static AiDramaCatalog retainedMetadata(AiDramaCatalog metadata) {
        return metadata != null && metadata.complete() && !metadata.isEmpty() ? metadata : null;
    }

    static AiDramaCatalog metadataForSession(AiDramaCatalog retained, MetadataCache cache, long revision, String signature) {
        // A browsing session keeps its successful choices stable; new sessions obey cache expiry.
        AiDramaCatalog successful = retainedMetadata(retained);
        return successful == null ? cache.get(revision, signature) : successful;
    }

    /** Failure leaves the exact raw page available; accepted pages preserve source order and identity. */
    static final class Pages<T> {
        // AiDj's default API reports a placeholder pagecount; allow short gaps but stop a repeated tail.
        private static final int MAX_PAGES = 500, MAX_UNPRODUCTIVE_PAGES = 3;
        private final Set<String> identities = new HashSet<>();
        private final Map<String, T> items = new LinkedHashMap<>();
        private int next = 1, unproductive;
        private boolean exhausted, ended;
        int next() { return next; }
        boolean more() { return !exhausted; }
        /** No more by the source's own word, not because the app gave up. */
        boolean ended() { return ended; }
        List<T> items() { return List.copyOf(items.values()); }
        void accept(List<String> raw, int pageCount, Map<String, T> accepted) {
            if (exhausted) return;
            boolean added = false;
            for (String id : raw) if (id != null && !id.isEmpty() && identities.add(id)) added = true;
            accepted.forEach(items::putIfAbsent);
            unproductive = added ? 0 : unproductive + 1;
            ended = pageCount > 0 && next >= pageCount;
            exhausted = ended || next >= MAX_PAGES || unproductive >= MAX_UNPRODUCTIVE_PAGES;
            next++;
        }
        boolean accept(int page, List<String> raw, int pageCount, Map<String, T> accepted) {
            if (page != next || exhausted) return false;
            accept(raw, pageCount, accepted);
            return true;
        }
        void end() { exhausted = ended = true; }
        void reset() { next = 1; unproductive = 0; exhausted = ended = false; identities.clear(); items.clear(); }
    }

    // Shared only by this feature: cancelled, interrupt-ignoring plugins cannot create unbounded threads.
    private static final ThreadPoolExecutor WORKERS = pool(2, 4, "ai-drama-source");
    private final ThreadPoolExecutor coordinator = pool(1, 1, "ai-drama-coordinator");
    private final VodConfig config = VodConfig.get();
    private final long revision = VodConfig.getDiscoveryRevision();
    private final Site site;
    // signature: this very build of the source, whose catalogue may be reused. owner: the source as such, whose user's
    // choices outlast a new plugin package or new parameters.
    private final String signature, owner, savedState;
    private final MetadataCache cache;
    private final OkHttpClient client;
    private final AtomicLong epoch = new AtomicLong();
    private final Pages<Vod> pages = new Pages<>();
    private AiDramaCatalog catalog;
    private volatile AiDramaCatalog sessionMetadata;
    private AiDramaCatalog.State state;
    private Work active;
    private Future<?> round;
    private volatile boolean closed;
    private boolean busy, failed, metadataFailed;

    private static final class Work {
        final long token, deadline;
        final int page;
        int requestedPage;
        final AiDramaCatalog.State state;
        final List<Call> calls = new CopyOnWriteArrayList<>();
        final List<Future<?>> children = new CopyOnWriteArrayList<>();
        volatile boolean cancelled;
        volatile boolean pageAccepted;
        // The page in hand was the plugin saying "nothing for these filters".
        volatile boolean noResults;
        // The page asked for last: one called off can still answer beside it, and its answer says nothing of this one.
        volatile Object pageAsked;
        volatile boolean metadataAccepted;
        boolean metadataOnly;
        Work(long token, int page, AiDramaCatalog.State state, long timeout) {
            this.token = token; this.page = page; this.state = state;
            requestedPage = page;
            deadline = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(timeout);
        }
        void track(Call call) {
            call.timeout().deadlineNanoTime(deadline); calls.add(call);
            if (cancelled) call.cancel();
        }
        void child(Future<?> future) {
            children.add(future);
            if (cancelled) future.cancel(true);
        }
        void cancel() {
            cancelled = true; calls.forEach(Call::cancel);
            children.forEach(future -> future.cancel(true));
        }
    }
    private record Outcome(AiDramaCatalog catalog, AiDramaCatalog.State state, Result result, boolean failed, boolean metadataFailed) {}

    public AiDramaRunner(OkHttpClient client, MetadataCache cache, String savedState) {
        this.client = client; this.cache = cache; this.savedState = savedState;
        site = site(config);
        signature = site == null ? "" : signature(site);
        owner = owner(site);
        // Successful metadata is enough for UI restoration; spider initialization stays off this path.
        Restored restored = site == null ? null : cache.restore(revision, signature, owner, savedState);
        if (restored != null) { catalog = restored.catalog; sessionMetadata = restored.catalog; state = restored.state; }
    }

    private static ThreadPoolExecutor pool(int threads, int queue, String name) {
        return new ThreadPoolExecutor(threads, threads, 0, TimeUnit.SECONDS, new ArrayBlockingQueue<>(queue),
                BackgroundThreads.factory(name), new ThreadPoolExecutor.AbortPolicy());
    }
    /** The configured 短剧漫剧 (AiDj) site, or null. */
    public static Site site(VodConfig config) {
        return config.getSites().stream().filter(candidate -> candidate.getType() == 3
                && !candidate.getKey().isEmpty() && supportedApi(candidate.getApi())).findFirst().orElse(null);
    }

    /** The 短剧漫剧 plugin's class, plain or behind its guard. */
    public static boolean supportedApi(String api) {
        return "csp_AiDj".equals(api) || "csp_AiDjGuard".equals(api);
    }
    private static String signature(Site site) {
        return hash(site.getKey() + "\0" + site.getType() + "\0" + site.getApi() + "\0" + site.getExt()
                + "\0" + site.getJar() + "\0" + site.getCategories() + "\0" + site.getHeader());
    }

    /**
     * Whose choices are kept: the source by its key and plugin class, empty without one. Until 3.8.1 it was the signature,
     * so that every new plugin package of a configuration (58 changes on 15 devices in the logs) lost them.
     */
    public static String owner(Site site) {
        return site == null ? "" : owner(site.getKey(), site.getApi());
    }

    static String owner(String key, String api) {
        return hash(key + "\0" + (api.endsWith("Guard") ? api.substring(0, api.length() - "Guard".length()) : api));
    }

    /** What 3.8.1 and before kept for this source, or empty. */
    public static String legacy(Site site, String saved) {
        return site == null ? "" : AiDramaCatalog.rescoped(saved, signature(site), owner(site));
    }

    private static String hash(String value) {
        try {
            byte[] hash = MessageDigest.getInstance("SHA-256").digest(value.getBytes(StandardCharsets.UTF_8));
            StringBuilder result = new StringBuilder();
            for (byte part : hash) result.append(String.format(java.util.Locale.ROOT, "%02x", part & 255));
            return result.toString();
        } catch (Exception impossible) { throw new IllegalStateException(impossible); }
    }
    public boolean current() {
        if (closed || config != VodConfig.get() || revision != VodConfig.getDiscoveryRevision()) return false;
        if (site == null) return config.getSites().stream().noneMatch(candidate -> candidate.getType() == 3
                && !candidate.getKey().isEmpty() && supportedApi(candidate.getApi()));
        return config.getSite(site.getKey()) == site && signature.equals(signature(site));
    }
    public boolean owns(Vod item) { return current() && site != null && item != null && item.getSite() == site; }
    public synchronized AiDramaCatalog.State state() { return state == null ? null : state.snapshot(); }
    public synchronized List<AiDramaCatalog.Group> groups() { return state == null ? List.of() : catalog.groups(state); }

    /** UI-only state mutation: it never initializes a spider or makes a network request. */
    public synchronized boolean select(String key, String value) {
        if (closed || state == null || !state.select(key, value)) return false;
        invalidate(); pages.reset(); failed = false; metadataFailed = false; return true;
    }
    private boolean valid(Work work) {
        return !work.cancelled && work.token == epoch.get() && current() && !Thread.currentThread().isInterrupted();
    }

    /** false loads the first/next page, true retries the failed page without advancing it. */
    public synchronized void load(boolean retry, Consumer<Batch> callback) {
        if (closed || busy) return;
        failure = network = ""; unanswered = false;
        if (site == null) { failure = NO_SITE; failed = true; publish(null, true, callback); return; }
        if (!current()) { failure = "config_changed"; failed = true; publish(null, true, callback); return; }
        boolean metadataOnly = retry && metadataFailed && !failed && !pages.items().isEmpty();
        if (!pages.more() && !metadataOnly) { publish(null, true, callback); return; }
        long token = epoch.incrementAndGet();
        Work work = new Work(token, pages.next(), state == null ? null : state.snapshot(),
                Math.min(20000, Math.max(5000, site.getTimeout())));
        work.metadataOnly = metadataOnly;
        active = work; busy = true; failed = false; metadataFailed = false;
        try {
            round = coordinator.submit(() -> run(work, callback));
        } catch (RuntimeException unavailable) { busy = false; failed = true; publish(work, true, callback); }
    }
    private void run(Work work, Consumer<Batch> callback) {
        // What the requests came to that were made meanwhile, for the log: a round that only says TimeoutException does
        // not tell a server that gives no answer from a plugin that never asked (2026-12-22).
        NetTrace.Recording recording = NetTrace.begin();
        try {
            runRound(work, callback, recording);
        } finally {
            recording.end();
        }
    }

    private void runRound(Work work, Consumer<Batch> callback, NetTrace.Recording recording) {
        Outcome outcome;
        try {
            String selection = work.state == null ? savedState : work.state.serialize();
            if (work.metadataOnly) {
                AiDramaCatalog metadata = fromResult(await(work, submit(work, () -> SiteApi.discoveryClasses(site, client, work::track))));
                if (metadata.isEmpty()) throw new IllegalStateException("AI metadata unavailable");
                if (!valid(work)) throw new CancellationException();
                cache.put(revision, signature, metadata);
                if (!selectionRestorable(metadata, owner, selection)) {
                    App.post(() -> apply(work, new Outcome(null, null, null, false, true), callback));
                    return;
                }
                AiDramaCatalog.State requested = restored(metadata, selection);
                if (!metadata.complete() && !sameQuery(work.state, requested)) {
                    // Incomplete refreshes cannot invalidate the query whose cards are already visible.
                    App.post(() -> apply(work, new Outcome(null, null, null, false, true), callback));
                    return;
                }
                if (!sameQuery(work.state, requested)) {
                    synchronized (this) {
                        if (!valid(work)) throw new CancellationException();
                        pages.reset(); work.requestedPage = 1; work.metadataOnly = false;
                    }
                }
                metadataReady(work, metadata, requested, callback);
                Result page = work.metadataOnly ? null : await(work, submit(work, () -> requestPage(work, requested, 1)));
                App.post(() -> apply(work, new Outcome(metadata, requested, page, false, !metadata.complete()), callback));
                return;
            }
            AiDramaCatalog metadata = metadataForSession(sessionMetadata, cache, revision, signature);
            if (metadata == null) {
                // Read the actual native type declarations on a bounded worker.
                // Its static home response contains no web topic request.
                AiDramaCatalog nativeMetadata = fromResult(await(work, submit(work, () ->
                        SiteApi.discoveryNativeAiClasses(site))));
                if (nativeMetadata.isEmpty()) throw new IllegalStateException("AI native types unavailable");
                AiDramaCatalog.State nativeState = restored(nativeMetadata, selection);
                if (nativeStateEligible(selection, owner, nativeMetadata)) {
                    outcome = cold(work, callback, nativeMetadata, nativeState, selection);
                    if (outcome.failed) network = recording.end();
                    Outcome completed = outcome;
                    App.post(() -> apply(work, completed, callback));
                    return;
                }
                metadata = fromResult(await(work, submit(work, () ->
                        SiteApi.discoveryClasses(site, client, work::track))));
                if (metadata.isEmpty()) throw new IllegalStateException("AI metadata unavailable");
                if (!valid(work)) throw new CancellationException();
                cache.put(revision, signature, metadata);
            }
            if (!selectionRestorable(metadata, owner, selection)) {
                // Partial declarations cannot confirm that a saved finer topic was removed.
                // Keep state untouched so every retry starts from the original selection.
                App.post(() -> apply(work, new Outcome(null, null, null, false, true), callback));
                return;
            }
            AiDramaCatalog.State requested = restored(metadata, selection);
            metadataReady(work, metadata, requested, callback);
            Result page = await(work, submit(work, () -> requestPage(work, requested, work.requestedPage)));
            outcome = new Outcome(metadata, requested, page, false, !metadata.complete());
        } catch (Exception error) {
            if (error instanceof InterruptedException) Thread.currentThread().interrupt();
            noteFailure(error);
            network = recording.end();
            work.cancel(); outcome = new Outcome(null, null, null,
                    !work.pageAccepted && !work.metadataOnly, !work.metadataAccepted);
        }
        Outcome result = outcome;
        App.post(() -> apply(work, result, callback));
    }

    // The last failed round's cause (exception classes and fixed keywords only), for diagnostics.
    /** {@link #failure()} when the configuration has no 短剧漫剧 source at all. */
    public static final String NO_SITE = "no_site";
    private volatile String failure = "", network = "";
    private volatile boolean unanswered;

    public String failure() {
        return failure;
    }

    /** The last failed round's requests, as NetTrace sums them up (host families, times and outcomes only). */
    public String network() {
        return network;
    }

    /** The last round failed because the source gave no answer, not because of the answer it gave. */
    public boolean unanswered() {
        return unanswered;
    }

    private void noteFailure(Throwable error) {
        failure = reason(error);
        unanswered = unanswered(error);
    }

    /**
     * Out of reach (no such host, no connection), or nothing by the time the round was over. A request's failure that
     * the plugin kept to itself is among the suppressed ones (WaitLimit), and a request fails for want of an answer only.
     */
    static boolean unanswered(Throwable error) {
        for (int depth = 0; error != null && depth < 8; depth++, error = error.getCause()) {
            if (silent(error)) return true;
            for (Throwable kept : error.getSuppressed()) if (kept instanceof java.io.IOException) return true;
        }
        return false;
    }

    private static boolean silent(Throwable error) {
        return error instanceof java.util.concurrent.TimeoutException || error instanceof java.io.InterruptedIOException
                || error instanceof java.net.SocketException || error instanceof java.net.UnknownHostException
                || error instanceof javax.net.ssl.SSLException;
    }

    private static String reason(Throwable error) {
        Throwable root = error;
        for (int i = 0; i < 8 && root.getCause() != null && root.getCause() != root; i++) root = root.getCause();
        String outcome = NetTrace.reason(error);
        return root == error ? outcome : outcome + "<" + NetTrace.reason(root);
    }

    /** Each cold lane is consumed when it finishes, independent of the other lane. */
    private Outcome cold(Work work, Consumer<Batch> callback, AiDramaCatalog nativeMetadata,
                         AiDramaCatalog.State nativeState, String selection) throws Exception {
        CompletionService<Result> completed = new ExecutorCompletionService<>(WORKERS);
        Future<Result> metadataFuture = submit(work, completed, () -> SiteApi.discoveryClasses(site, client, work::track));
        Future<Result> pageFuture = submit(work, completed, () -> requestPage(work, nativeState, work.requestedPage));
        AiDramaCatalog ready = null;
        AiDramaCatalog.State requested = nativeState;
        boolean metadataDone = false, pageDone = false, metadataFailed = false, pageFailed = false;
        while (!metadataDone || !pageDone) {
            Future<Result> event = completed.poll(remaining(work), TimeUnit.NANOSECONDS);
            if (event == null) throw new java.util.concurrent.TimeoutException();
            if (!valid(work)) throw new CancellationException();
            if (event == metadataFuture) {
                metadataDone = true;
                try {
                    ready = fromResult(event.get());
                    if (ready.isEmpty()) throw new IllegalStateException("AI metadata unavailable");
                    if (!valid(work)) throw new CancellationException();
                    cache.put(revision, signature, ready);
                    if (!selectionRestorable(ready, owner, selection)) {
                        metadataFailed = true; ready = null; continue;
                    }
                    requested = restored(ready, selection);
                    work.metadataAccepted = ready.complete();
                    metadataFailed = !ready.complete();
                } catch (ExecutionException | IllegalStateException unavailable) {
                    // A failed metadata lane does not discard a valid native page.
                    metadataFailed = true; ready = null; continue;
                }
                if (!sameQuery(nativeState, requested)) {
                    synchronized (this) {
                        if (!valid(work)) throw new CancellationException();
                        pages.reset(); work.pageAccepted = false; work.requestedPage = 1;
                        catalog = ready; sessionMetadata = retainedMetadata(ready); state = requested; publish(work, false, callback);
                    }
                    pageFuture.cancel(true);
                    AiDramaCatalog.State replacement = requested;
                    pageFuture = submit(work, completed, () -> requestPage(work, replacement, 1));
                    pageDone = false; pageFailed = false;
                } else metadataReady(work, ready, requested, callback);
            } else if (event == pageFuture) {
                pageDone = true;
                try {
                    Result page = event.get();
                    progressivePage(work, ready == null ? nativeMetadata : ready, requested, page, callback);
                } catch (ExecutionException unavailable) {
                    // The topic catalog can still complete and make the filters usable after a page failure.
                    pageFailed = true;
                    noteFailure(unavailable.getCause() == null ? unavailable : unavailable.getCause());
                }
            }
        }
        return new Outcome(ready == null ? nativeMetadata : ready, requested, null, pageFailed, metadataFailed);
    }

    private AiDramaCatalog.State restored(AiDramaCatalog metadata, String selection) {
        AiDramaCatalog.State result = new AiDramaCatalog.State(metadata, owner);
        result.restore(selection); return result;
    }

    static boolean selectionRestorable(AiDramaCatalog metadata, String scope, String saved) {
        if (metadata.complete()) return true;
        var restored = new AiDramaCatalog.State(metadata, scope);
        restored.restore(saved);
        return restored.missing().isEmpty();
    }

    static boolean sameQuery(AiDramaCatalog.State first, AiDramaCatalog.State second) {
        if (!first.categoryId().equals(second.categoryId())) return false;
        Map<String, String> a = new LinkedHashMap<>(first.extend()), b = new LinkedHashMap<>(second.extend());
        a.values().removeIf(String::isEmpty); b.values().removeIf(String::isEmpty);
        return a.equals(b);
    }

    private Result requestPage(Work work, AiDramaCatalog.State requested, int page) throws Exception {
        // SiteApi.discoveryPage owns crawler creation and the runtime gate.  Do
        // not call site.spider() here as a probe: it initializes a second Spider
        // for every page request and races the metadata/page cold lanes.  That
        // duplicate initialization was a major source of cold-load latency and
        // plugin failures on TV devices.
        if (!valid(work)) throw new CancellationException();
        work.noResults = false;
        Object asked = work.pageAsked = new Object();
        try {
            return SiteApi.discoveryPage(site, requested.categoryId(), page, requested.extend(), client, work::track);
        } catch (Exception error) {
            if (!noResults(error)) throw error;
            // The plugin's way of saying this choice of filters has nothing (more): an empty last page,
            // not a failure to retry twice and report (Xiaomi TV log 2026-11-08, seven in seven seconds).
            if (work.pageAsked == asked) work.noResults = true;
            return Result.empty();
        }
    }

    /** The plain-Java AiDj plugin throws 未获取到筛选结果 for a filter combination without titles. */
    static boolean noResults(Throwable error) {
        for (int depth = 0; error != null && depth < 8; depth++, error = error.getCause()) {
            String message = error.getMessage();
            if (message != null && message.contains("未获取到筛选结果")) return true;
            if (error.getCause() == error) break;
        }
        return false;
    }

    private synchronized void progressivePage(Work work, AiDramaCatalog metadata,
                                               AiDramaCatalog.State requested, Result result,
                                               Consumer<Batch> callback) {
        if (!valid(work) || result == null) return;
        catalog = metadata; state = requested;
        if (!work.pageAccepted && pages.next() == work.requestedPage) {
            acceptPage(work, result); work.pageAccepted = true;
        }
        publish(work, false, callback);
    }

    private <T> Callable<T> checked(Work work, Callable<T> operation) {
        return () -> {
            if (!valid(work)) throw new CancellationException();
            T result = operation.call();
            if (!valid(work)) throw new CancellationException();
            return result;
        };
    }
    private <T> Future<T> submit(Work work, Callable<T> operation) {
        Future<T> future = WORKERS.submit(checked(work, operation));
        work.child(future); return future;
    }
    private <T> Future<T> submit(Work work, CompletionService<T> completion, Callable<T> operation) {
        Future<T> future = completion.submit(checked(work, operation));
        work.child(future); return future;
    }
    private <T> T await(Work work, Future<T> future) throws Exception {
        return future.get(remaining(work), TimeUnit.NANOSECONDS);
    }

    private static long remaining(Work work) throws java.io.InterruptedIOException {
        long left = work.deadline - System.nanoTime();
        if (left <= 0) throw new java.io.InterruptedIOException("AI source request timed out");
        return left;
    }

    static boolean defaultStateEligible(String saved) {
        if (saved == null || saved.isEmpty()) return true;
        try {
            var json = com.google.gson.JsonParser.parseString(saved);
            if (!json.isJsonObject()) return false;
            String category = json.getAsJsonObject().has("category")
                    ? json.getAsJsonObject().get("category").getAsString() : "";
            // Native classes are read before the parallel lanes start, so either
            // declared AI type can safely request its own default first page.
            if (!category.isEmpty() && !"comic".equals(category) && !"ai".equals(category)) return false;
            var extend = json.getAsJsonObject().get("extend");
            if (extend == null || !extend.isJsonObject()) return true;
            for (var entry : extend.getAsJsonObject().entrySet())
                if (!entry.getValue().isJsonPrimitive() || !entry.getValue().getAsString().isEmpty()) return false;
            return true;
        } catch (RuntimeException ignored) { return false; }
    }

    /** Cold native requests are safe only when every saved choice is declared by this exact source. */
    static boolean nativeStateEligible(String saved, String scope, AiDramaCatalog nativeMetadata) {
        if (saved == null || saved.isEmpty()) return true;
        try {
            var json = com.google.gson.JsonParser.parseString(saved).getAsJsonObject();
            if (!json.has("scope") || !scope.equals(json.get("scope").getAsString())) return true;
            if (!json.has("category")) return false;
            AiDramaCatalog.Category category = nativeMetadata.category(json.get("category").getAsString());
            if (category == null) return false;
            var extend = json.get("extend");
            if (extend == null) return true;
            if (!extend.isJsonObject()) return false;
            for (var entry : extend.getAsJsonObject().entrySet()) {
                if (!entry.getValue().isJsonPrimitive() || !entry.getValue().getAsJsonPrimitive().isString()) return false;
                String value = entry.getValue().getAsString();
                if (value.isEmpty()) continue;
                if (category.groups.stream().noneMatch(group -> group.key.equals(entry.getKey()) && group.option(value) != null)) return false;
            }
            return true;
        } catch (RuntimeException invalid) { return false; }
    }
    private synchronized void metadataReady(Work work, AiDramaCatalog metadata, AiDramaCatalog.State requested, Consumer<Batch> callback) {
        if (!valid(work)) return;
        work.metadataAccepted = metadata.complete();
        catalog = metadata; sessionMetadata = retainedMetadata(metadata); state = requested; publish(work, false, callback);
    }
    private synchronized void apply(Work work, Outcome outcome, Consumer<Batch> callback) {
        // A timeout cancelled the job, but its failure still completes this current UI request.
        if (closed || work.token != epoch.get() || !current()) return;
        busy = false; active = null; work.calls.clear(); failed = outcome.failed; metadataFailed = outcome.metadataFailed;
        if (outcome.catalog != null) catalog = outcome.catalog;
        if (outcome.state != null) state = outcome.state;
        if (!outcome.failed && outcome.result != null && !work.pageAccepted) acceptPage(work, outcome.result);
        publish(work, true, callback); WORKERS.purge();
    }

    private void acceptPage(Work work, Result result) {
        List<String> raw = new ArrayList<>(); Map<String, Vod> accepted = new LinkedHashMap<>();
        for (Vod item : result.getList()) {
            if (item == null) continue;
            if (!item.getId().isEmpty()) raw.add(item.getId());
            if (item.getId().isEmpty() || item.getName().isEmpty() || item.isFolder()
                    || DiscoveryContentGate.isAdult(item.getTypeName(), item.getDiscoveryTags())) continue;
            item.setSite(site); item.setAction("");
            accepted.putIfAbsent(site.getKey() + "\0" + item.getId(), item);
        }
        pages.accept(raw, result.getPageCount(), accepted);
        if (work.noResults) pages.end();
    }

    private synchronized void publish(Work work, boolean finished, Consumer<Batch> callback) {
        long token = work == null ? epoch.get() : work.token;
        Batch batch = new Batch(catalog, state == null ? null : state.snapshot(), pages.items(),
                site != null && pages.more(), failed, metadataFailed, finished, finished && !failed && !metadataFailed && pages.ended());
        App.post(() -> {
            if (!closed && token == epoch.get() && current()) callback.accept(batch);
        });
    }

    private static AiDramaCatalog fromResult(Result result) {
        List<AiDramaCatalog.Category> categories = new ArrayList<>();
        for (com.fongmi.android.tv.bean.Class type : result.getTypes()) {
            if (type == null || type.isFolder() || type.isDiscoveryAdult() || DiscoveryContentGate.isAdult(type.getTypeName())) continue;
            List<AiDramaCatalog.Group> groups = new ArrayList<>();
            for (Filter filter : type.getFilters()) {
                if (filter == null || filter.getKey() == null || filter.getKey().isEmpty()) continue;
                List<AiDramaCatalog.Option> options = new ArrayList<>();
                for (var value : filter.getValue()) {
                    if (value == null || value.isDiscoveryAdult()
                            || DiscoveryContentGate.isAdultAgeChoice(filter.getKey(), filter.getName(), value.getN(), value.getV())
                            || DiscoveryContentGate.isAdult(value.getN())) continue;
                    options.add(new AiDramaCatalog.Option(value.getN(), value.getV()));
                }
                // Audited AiDj labels this topic facet "分类"; distinguish it from the native type row.
                String label = "topic".equals(filter.getKey()) && "分类".equals(filter.getName()) ? "题材" : filter.getName();
                groups.add(new AiDramaCatalog.Group(filter.getKey(), label, filter.getInit(), options));
            }
            categories.add(new AiDramaCatalog.Category(type.getTypeId(), type.getTypeName(), groups));
        }
        return new AiDramaCatalog(categories, !result.isAiTopicsPartial());
    }
    private synchronized void invalidate() {
        epoch.incrementAndGet();
        if (active != null) active.cancel();
        if (round != null) round.cancel(true);
        active = null; busy = false; coordinator.purge(); WORKERS.purge();
    }
    public synchronized void cancel() {
        closed = true; invalidate(); coordinator.shutdownNow();
    }
}
