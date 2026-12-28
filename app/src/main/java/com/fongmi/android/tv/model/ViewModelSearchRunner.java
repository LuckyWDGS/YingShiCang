package com.fongmi.android.tv.model;

import com.fongmi.android.tv.Constant;
import com.fongmi.android.tv.api.config.VodConfig;
import com.fongmi.android.tv.bean.Result;
import com.fongmi.android.tv.bean.Site;
import com.fongmi.android.tv.bean.Vod;
import com.fongmi.android.tv.resource.ResourceHealth;
import com.fongmi.android.tv.resource.SourceBench;
import com.fongmi.android.tv.resource.SourceIdentity;
import com.fongmi.android.tv.search.LastSources;
import com.fongmi.android.tv.utils.Task;
import com.google.common.util.concurrent.FluentFuture;
import com.google.common.util.concurrent.MoreExecutors;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.*;
import java.util.stream.Collectors;

/** Bounded parallel dispatch: a few slow sources must not occupy the entire first wave. */
final class ViewModelSearchRunner {
    // One bounded retry is enough for an intermittent transport failure. Parser,
    // schema and authentication failures are deterministic and only add latency
    // when retried, which was the main cause of the long tail on real sources.
    private static final int MAX_RETRIES = 1;
    private static final long RETRY_DELAY_MS = 700;
    // A letters search asks every source up to eight times; a source failing twice running is not asked again.
    private static final int RUN_FAILURES = 2;
    // With this share of the sources (and at least three) newly cut off or refused, it is the network and not the sources.
    private static final int LOST_SHARE = 5, LOST_LEAST = 3;
    private final com.google.common.util.concurrent.ListeningExecutorService workers;
    private final com.google.common.util.concurrent.ListeningExecutorService crawlerWorkers;
    private final ScheduledExecutorService scheduler;
    private final long timeout;
    private final int parallelism;
    private final int crawlerParallelism;
    private final SourceBench bench;
    private Supplier<String> configScope = () -> "";
    private final Map<Site, String> sourceIds = new IdentityHashMap<>();
    private final Map<Site, Integer> runFailures = new IdentityHashMap<>();
    private boolean answered;
    // Sources whose last failure was a lost or refused connection, those with cards, those that answered "nothing".
    private final Set<Site> lost = Collections.newSetFromMap(new IdentityHashMap<>());
    private final Set<Site> withCards = Collections.newSetFromMap(new IdentityHashMap<>());
    private final Set<Site> empty = Collections.newSetFromMap(new IdentityHashMap<>());
    // The longest an answer waited for a free thread, and how many ran out of time before they had one.
    private long waitedMs;
    private int neverRan;
    private String origin = "";
    private int activeHttp, activeCrawlers;
    private boolean dispatching;
    // While the results screen is behind a detail or the player, no further source is started (sources
    // already running finish); a 2 GB TV lost its process searching hundreds of plugins under playback.
    private boolean paused;
    private BiFunction<Site, Integer, Callable<Result>> factory;
    private Consumer<Result> results;
    // Told when a configuration loaded meanwhile ends the search before all its sources have answered.
    private Runnable cutShort = () -> {};
    // Sources that cannot answer (their class is not in the plugin package, or their script is gone) are left
    // out; an aggregate configuration had 846 of about 1200 sources fail at once in every search (Xiaomi TV, 2026-11-23).
    private Predicate<Site> unusable = site -> false;
    // One line per search with its totals, instead of one per failing source.
    private Consumer<String> roundLog = line -> {};
    private final Map<String, Integer> errors = new HashMap<>();
    private int leftOut;
    private long roundStart;
    private boolean roundOpen;
    ViewModelSearchRunner() {
        this(Task.searchExecutor(), Task.searchExecutor(true), Task.scheduler(), Constant.TIMEOUT_SEARCH,
                Task.SEARCH_PARALLELISM, Task.SEARCH_CRAWLER_PARALLELISM, SourceBench.search());
        configScope = VodConfig::getUrl;
        unusable = Site::knownMissing;
        // With the plugins running by then: how many a device can take is not known yet (2026-12-28).
        roundLog = line -> com.fongmi.android.tv.diagnostics.DiagnosticLog.write(com.fongmi.android.tv.App.get(), "search_round",
                line + " started=" + com.fongmi.android.tv.api.loader.BaseLoader.get().started());
    }
    /** For tests: which sources to leave out, and where the round line goes. */
    ViewModelSearchRunner observe(Predicate<Site> unusable, Consumer<String> roundLog) {
        this.unusable = unusable; this.roundLog = roundLog;
        return this;
    }
    ViewModelSearchRunner(com.google.common.util.concurrent.ListeningExecutorService workers, ScheduledExecutorService scheduler, long timeout) {
        this(workers, scheduler, timeout, 4);
    }
    ViewModelSearchRunner(com.google.common.util.concurrent.ListeningExecutorService workers, ScheduledExecutorService scheduler, long timeout, int parallelism) {
        this(workers, workers, scheduler, timeout, parallelism, parallelism);
    }
    ViewModelSearchRunner(com.google.common.util.concurrent.ListeningExecutorService workers,
                         com.google.common.util.concurrent.ListeningExecutorService crawlerWorkers,
                         ScheduledExecutorService scheduler, long timeout, int parallelism, int crawlerParallelism) {
        this(workers, crawlerWorkers, scheduler, timeout, parallelism, crawlerParallelism, new SourceBench());
    }
    ViewModelSearchRunner(com.google.common.util.concurrent.ListeningExecutorService workers,
                         com.google.common.util.concurrent.ListeningExecutorService crawlerWorkers,
                         ScheduledExecutorService scheduler, long timeout, int parallelism, int crawlerParallelism, SourceBench bench) {
        this.bench = bench;
        this.workers = workers; this.crawlerWorkers = crawlerWorkers;
        this.scheduler = scheduler; this.timeout = timeout;
        this.parallelism = Math.max(1, parallelism); this.crawlerParallelism = Math.max(1, crawlerParallelism);
    }
    private static final class Job {
        final TaskResource resource;
        final boolean crawler;
        final Attempt attempt;
        final long made = System.nanoTime();
        volatile long ran;
        Future<?> submitted;
        Future<?> future;
        Job(Callable<Result> task, Attempt attempt) {
            resource = new TaskResource(task); this.attempt = attempt; crawler = attempt.site.getType() == 3;
        }
        /** The task as it is given to a thread: when it ran is told apart from how long it waited for one. */
        Callable<Result> timed(Callable<Result> task) {
            return () -> { ran = System.nanoTime(); return task.call(); };
        }
        long waitedMs() { return ((ran == 0 ? System.nanoTime() : ran) - made) / 1_000_000; }
        void cancel() {
            resource.close();
            if (submitted != null) submitted.cancel(true);
            if (future != null) future.cancel(true);
        }
    }
    private final List<Job> jobs = new CopyOnWriteArrayList<>();
    private record Attempt(Site site, int retries, int query) {}
    private final List<Future<?>> retries = new ArrayList<>();
    private final AtomicInteger epoch = new AtomicInteger();
    private ArrayDeque<Attempt> pending;
    private final java.util.Set<Site> lastOnes = new java.util.HashSet<>();
    private int total, completed, failed, hits;
    private String lastError = "";
    private Consumer<String> status;
    private long revision;
    synchronized void start(List<Site> sites, Function<Site, Callable<Result>> factory, Consumer<Result> results, Consumer<String> progress) {
        start(sites, 1, (site, query) -> factory.apply(site), results, progress);
    }
    /** Every source once per query, query by query; a source runs one query at a time. */
    synchronized void start(List<Site> sites, int queries, BiFunction<Site, Integer, Callable<Result>> factory, Consumer<Result> results, Consumer<String> progress) {
        start(sites, queries, factory, results, progress, () -> {});
    }
    synchronized void start(List<Site> sites, int queries, BiFunction<Site, Integer, Callable<Result>> factory, Consumer<Result> results, Consumer<String> progress, Runnable cutShort) {
        stop(); int current = epoch.get();
        this.factory = factory; this.results = results; this.cutShort = cutShort;
        pending = new ArrayDeque<>();
        revision = VodConfig.getDiscoveryRevision();
        sourceIds.clear();
        String scope = configScope.get();
        List<Site> usable = new ArrayList<>();
        for (Site site : sites) if (!leftOut(site)) usable.add(site);
        leftOut = sites.size() - usable.size();
        for (Site site : usable) sourceIds.put(site, SourceIdentity.of(scope, site));
        List<Site> active = bench.active(usable, sourceIds::get);
        lastOnes.clear();
        for (Site site : active) if (LastSources.isLast(site)) lastOnes.add(site);
        for (boolean last : new boolean[]{false, true})
            for (int query = 0; query < queries; query++) for (Site site : active) if (lastOnes.contains(site) == last) pending.add(new Attempt(site, 0, query));
        total = active.size() * queries; completed = failed = hits = 0; lastError = ""; status = progress;
        runFailures.clear(); answered = false;
        lost.clear(); withCards.clear(); empty.clear(); waitedMs = 0; neverRan = 0;
        errors.clear(); roundStart = System.nanoTime(); roundOpen = total > 0;
        report();
        dispatch(current,factory,results);
    }
    /** Every source has answered (or there was none to ask). */
    synchronized boolean finished() {
        return completed == total;
    }
    /** Starts no further source until {@link #resume}; returns how many were still waiting, or -1 if none. */
    synchronized int pause() {
        paused = true;
        return pending == null || pending.isEmpty() ? -1 : pending.size();
    }

    /** Starts the sources still waiting; returns how many, or -1 if it was not paused or none wait. */
    synchronized int resume() {
        if (!paused) return -1;
        paused = false;
        if (pending == null || pending.isEmpty() || factory == null) return -1;
        int waiting = pending.size();
        dispatch(epoch.get(), factory, results);
        return waiting;
    }

    synchronized int running() {
        return jobs.size();
    }

    /** Where the next searches come from, for their line: the results page as typed, for a card, or a detail. */
    synchronized void from(String origin) {
        this.origin = origin;
    }

    /** A platform class name: library and app classes are renamed in release builds (Guava's TimeoutFutureException). */
    static String kind(Throwable error) {
        Class<?> type = error.getClass();
        while (type.getSuperclass() != null && !platform(type.getName())) type = type.getSuperclass();
        return type.getSimpleName();
    }

    private static boolean platform(String name) {
        return name.startsWith("java.") || name.startsWith("javax.") || name.startsWith("android.") || name.startsWith("org.json.");
    }

    private boolean leftOut(Site site) {
        try {
            return unusable.test(site);
        } catch (RuntimeException unknown) {
            return false;
        }
    }

    /** asked=answered/all hits failed, missing (left out), how long, and the failures by kind. */
    private void closeRound(String outcome) {
        if (!roundOpen) return;
        roundOpen = false;
        boolean trouble = networkTrouble();
        countFailures(trouble);
        StringBuilder line = new StringBuilder("outcome=").append(outcome).append(" asked=").append(completed).append('/').append(total)
                .append(" hits=").append(hits).append(" failed=").append(failed).append(" missing=").append(leftOut)
                .append(" ms=").append((System.nanoTime() - roundStart) / 1_000_000)
                .append(" with=").append(withCards.size()).append(" empty=").append(empty.size())
                .append(" waited=").append(waitedMs);
        if (neverRan > 0) line.append(" unasked=").append(neverRan);
        if (trouble) line.append(" lost=").append(lost.size());
        if (!origin.isEmpty()) line.append(" by=").append(origin);
        if (!errors.isEmpty()) line.append(" errors=").append(errors.entrySet().stream()
                .sorted((a, b) -> b.getValue().equals(a.getValue()) ? a.getKey().compareTo(b.getKey()) : b.getValue() - a.getValue())
                .limit(6).map(entry -> entry.getKey() + ":" + entry.getValue()).collect(Collectors.joining(",")));
        roundLog.accept(line.toString());
    }

    synchronized void stop() {
        closeRound("stopped");
        epoch.incrementAndGet(); jobs.forEach(Job::cancel); jobs.clear();
        retries.forEach(retry -> retry.cancel(false)); retries.clear();
        activeHttp = activeCrawlers = 0;
        if(pending!=null)pending.clear();
        Task.purgeSearchTasks();
    }
    private synchronized void dispatch(int current, BiFunction<Site,Integer,Callable<Result>> factory,Consumer<Result> results) {
        if(epoch.get()!=current || dispatching || paused || stopIfOutdated())return;
        dispatching = true;
        try {
            Attempt attempt;
            while (epoch.get() == current && (attempt = nextAvailable()) != null) {
                boolean crawler = attempt.site.getType() == 3;
                Callable<Result> task = factory.apply(attempt.site, attempt.query);
                Job job = new Job(task, attempt);
                if (crawler) activeCrawlers++; else activeHttp++;
                jobs.add(job);
                try {
                    Task.purgeSearchTasks();
                    var submitted = (crawler ? crawlerWorkers : workers).submit(job.timed(task));
                    job.submitted = submitted;
                    FluentFuture<Result> future = FluentFuture.from(submitted)
                            .withTimeout(timeout,TimeUnit.MILLISECONDS,scheduler);
                    job.future = future;
                    future.addCallback(Task.callback(
                        value -> finish(current,factory,results,job,value,null),
                        error -> finish(current,factory,results,job,null,error)
                    ), MoreExecutors.directExecutor());
                } catch (RejectedExecutionException rejected) {
                    job.cancel();
                    finish(current,factory,results,job,null,rejected);
                }
            }
        } finally { dispatching = false; }
    }
    /** The sources are those there when the search was started: once a configuration is loaded none is started, and the page is told. */
    private boolean stopIfOutdated() {
        if (revision == VodConfig.getDiscoveryRevision()) return false;
        stop();
        cutShort.run();
        return true;
    }
    private Attempt nextAvailable() {
        // Another source's second query, waiting for its first, leaves no gap for one of them.
        boolean others = !lastOnes.isEmpty() && pending.stream().anyMatch(attempt -> !lastOnes.contains(attempt.site));
        for (Iterator<Attempt> iterator = pending.iterator(); iterator.hasNext();) {
            Attempt attempt = iterator.next();
            if (busy(attempt.site) || others && lastOnes.contains(attempt.site)) continue;
            if (attempt.site.getType() == 3 ? activeCrawlers < crawlerParallelism : activeHttp < parallelism) {
                iterator.remove(); return attempt;
            }
        }
        return null;
    }
    private boolean busy(Site site) {
        for (Job job : jobs) if (job.attempt.site == site) return true;
        return false;
    }
    private synchronized void finish(int current,BiFunction<Site,Integer,Callable<Result>> factory,Consumer<Result> results,Job job,Result value,Throwable error) {
        job.resource.close();
        if (error != null && job.submitted != null) job.submitted.cancel(true);
        if(epoch.get()!=current)return;
        if (stopIfOutdated()) return;
        // A timeout callback and the underlying task completion can race.  The
        // timeout closes/cancels the task, but an uninterruptible crawler may
        // still return and invoke the original future callback afterwards.
        // Process each job exactly once or the aggregate counters and lane
        // permits drift (for example, reporting 2/1 or dispatching too many
        // sources), which makes a search appear stuck or finish prematurely.
        if (!jobs.remove(job)) return;
        if (job.crawler) activeCrawlers--; else activeHttp--;
        waitedMs = Math.max(waitedMs, job.waitedMs());
        Task.purgeSearchTasks();
        if (isTransientFailure(error) && job.attempt.retries < MAX_RETRIES) {
            try {
                // Release the lane during backoff. Fresh sources retain priority and
                // each retry gets a new cancellable task with its own source deadline.
                retries.add(scheduler.schedule(() -> retry(current, factory, results, job.attempt),
                        RETRY_DELAY_MS * (job.attempt.retries + 1), TimeUnit.MILLISECONDS));
                report(); dispatch(current, factory, results);
                return;
            } catch (RejectedExecutionException unavailable) { /* Report the final failure below. */ }
        }
        completed++;
        if(error!=null){
            failed++;
            if (job.ran == 0) neverRan++;
            errors.merge(kind(error), 1, Integer::sum);
            String message=String.valueOf(error);
            lastError=message.contains("架构") ? "插件架构不兼容" : message.contains("Timeout") ? "部分站点超时" : "部分站点加载失败";
            sourceFailed(job.attempt.site, error);
        } else if(value!=null){
            // Keep only entries that can lead to a real detail page. Empty shells and
            // parser status rows otherwise make the aggregate search look successful.
            List<Vod> raw = value.getList().stream().filter(java.util.Objects::nonNull)
                    .peek(item -> { if (item.getSite() == null) item.setSite(job.attempt.site); }).collect(Collectors.toList());
            List<Vod> valid = raw.stream()
                    .filter(ResourceHealth::isSearchCard)
                    .filter(item -> !ResourceHealth.isFiltered(revision, item.getSiteKey(), item.getId()))
                    .collect(Collectors.toList());
            if (!raw.isEmpty()) {
                value.setSearchRawList(raw);
                value.setList(valid);
                hits += valid.size();
                if (!valid.isEmpty()) withCards.add(job.attempt.site);
                results.accept(value);
                sourceAnswered(job.attempt.site);
            } else sourceEmpty(job.attempt.site);
        }
        if (completed == total) closeRound("done");
        report();
        dispatch(current,factory,results);
    }

    /** One failed round per source and search, counted when the search is over (countFailures). */
    private void sourceFailed(Site site, Throwable error) {
        // A start that was called off says nothing about the source.
        if (isCalledOff(error)) return;
        int failures = runFailures.merge(site, 1, Integer::sum);
        if (isConnectionFailure(error)) lost.add(site); else lost.remove(site);
        if (failures < RUN_FAILURES) return;
        for (Iterator<Attempt> iterator = pending.iterator(); iterator.hasNext();) {
            if (iterator.next().site != site) continue;
            iterator.remove(); total--;
        }
    }

    private void sourceAnswered(Site site) {
        forgive(site);
        answered = true;
    }

    /**
     * "Nothing for this word" is an answer: the source works, and its earlier failures no longer count towards a rest.
     * It does not show that the network does, as a plugin that swallows its errors says the same without one.
     */
    private void sourceEmpty(Site site) {
        empty.add(site);
        forgive(site);
    }

    private void forgive(Site site) {
        runFailures.remove(site);
        lost.remove(site);
        bench.answered(sourceIds.get(site));
    }

    /**
     * Failures count only when another source has shown that the network works, and not when many were cut off or refused
     * at once: a line that broke for a moment rested 20 sources and more in one search, and the next ones were asked of
     * what was left (53 searches in the logs up to 3.8.1).
     */
    private void countFailures(boolean trouble) {
        if (!answered) return;
        if (!trouble) bench.failed(ids(runFailures.keySet()));
        bench.lost(ids(lost), ids(runFailures.keySet()));
    }

    /**
     * Those already lost when they were last asked do not speak for the line: with a fifth of the sources gone for good
     * every search was taken for a broken line, and nothing was rested any more (2026-12-26, found in review).
     */
    private boolean networkTrouble() {
        long now = lost.stream().filter(site -> !bench.wasLost(sourceIds.get(site))).count();
        return now >= LOST_LEAST && now * LOST_SHARE >= sourceIds.size();
    }

    private List<String> ids(Set<Site> sites) {
        return sites.stream().map(sourceIds::get).collect(Collectors.toList());
    }

    private static boolean isCalledOff(Throwable error) {
        for (int depth = 0; error != null && depth < 8; depth++, error = error.getCause())
            if (error instanceof java.util.concurrent.CancellationException) return true;
        return false;
    }

    private static boolean isConnectionFailure(Throwable error) {
        for (int depth = 0; error != null && depth < 8; depth++, error = error.getCause()) {
            if (error instanceof java.net.SocketException || error instanceof java.net.UnknownHostException
                    || error instanceof java.net.SocketTimeoutException || error instanceof java.io.EOFException) return true;
        }
        return false;
    }

    private static boolean isTransientFailure(Throwable error) {
        // A transport wrapper can retain a lower-level cancellation/deadline
        // cause (for example an SSLException around SearchRequestScope's
        // InterruptedIOException). Check the complete chain first so that a
        // transient-looking outer exception never revives an explicitly
        // stopped search.
        Throwable cause = error;
        for (int depth = 0; cause != null && depth < 8; depth++, cause = cause.getCause()) {
            if (cause instanceof java.util.concurrent.CancellationException
                    || cause instanceof InterruptedException
                    || isExplicitSearchStop(cause)) return false;
        }
        Throwable current = error;
        for (int depth = 0; current != null && depth < 8; depth++, current = current.getCause()) {
            // Guava's withTimeout and crawler tasks both surface a plain
            // TimeoutException. It is a source deadline (or an explicit
            // cancellation from the task) rather than a transport timeout;
            // retrying it creates duplicate crawler work after the lane has
            // already been released. SocketTimeoutException is the one
            // transport-specific subtype that remains retryable below.
            if (current instanceof java.util.concurrent.TimeoutException
                    && !(current instanceof java.net.SocketTimeoutException)) return false;
            if (current instanceof java.io.InterruptedIOException
                    || current instanceof java.util.concurrent.TimeoutException) {
                String message = current.getMessage();
                // FluentFuture.withTimeout uses a TimeoutException whose
                // message starts with "Timed out".  That is this runner's
                // own source deadline, including the diagnostic suffix
                // "timeout delayed by ..." when the scheduler was busy; it
                // must complete the source instead of consuming a retry slot.
                // A real transport timeout (for example SocketTimeoutException
                // with "timeout") remains retryable below.
                if (current instanceof java.util.concurrent.TimeoutException
                        && message != null
                        && message.toLowerCase(java.util.Locale.ROOT).startsWith("timed out")) return false;
                // Keep genuine timeout-shaped transport failures retryable,
                // while unknown/empty timeout messages remain terminal.
                if (message != null && message.toLowerCase(java.util.Locale.ROOT).contains("timeout")) return true;
                if (current instanceof java.net.SocketTimeoutException) return true;
                continue;
            }
            if (current instanceof java.net.SocketException
                    || current instanceof java.net.SocketTimeoutException
                    || current instanceof java.io.EOFException
                    // DNS lookups and TLS handshakes happen before an HTTP
                    // response exists. OkHttp surfaces those as IOException
                    // subclasses that are otherwise indistinguishable from a
                    // deterministic source/parser failure, so allow the
                    // single bounded retry for these transient transports too.
                    || current instanceof java.net.UnknownHostException
                    ) return true;
            if (current instanceof javax.net.ssl.SSLException && isRetryableTlsFailure(current)) return true;
        }
        return false;
    }

    private static boolean isRetryableTlsFailure(Throwable error) {
        // A peer closing a handshake or resetting the TLS protocol is commonly
        // transient on public source hosts. Certificate, hostname and trust
        // failures are deterministic and should finish immediately instead of
        // adding another full source deadline.
        for (Throwable current = error; current != null; current = current.getCause()) {
            if (current instanceof java.util.concurrent.CancellationException
                    || current instanceof InterruptedException) return false;
            if (current instanceof java.security.cert.CertificateException
                    || current instanceof javax.net.ssl.SSLPeerUnverifiedException
                    || current instanceof java.security.cert.CertPathValidatorException) return false;
            String message = current.getMessage();
            if (message == null) continue;
            String lower = message.toLowerCase(java.util.Locale.ROOT);
            if (lower.contains("certificate") || lower.contains("hostname")
                    || lower.contains("peer not authenticated") || lower.contains("trust anchor")
                    || lower.contains("pkix") || lower.contains("unable to find valid certification path")
                    || lower.contains("certificate_unknown") || lower.contains("bad_certificate")
                    || lower.contains("pin")) return false;
        }
        return true;
    }

    private static boolean isExplicitSearchStop(Throwable error) {
        String message = error.getMessage();
        if (message == null) return false;
        String lower = message.toLowerCase(java.util.Locale.ROOT);
        return lower.contains("deadline") || lower.contains("cancel") || message.contains("取消");
    }
    private synchronized void retry(int current, BiFunction<Site, Integer, Callable<Result>> factory,
                                    Consumer<Result> results, Attempt previous) {
        if (epoch.get() != current) return;
        pending.addLast(new Attempt(previous.site, previous.retries + 1, previous.query));
        retries.removeIf(Future::isDone);
        dispatch(current, factory, results);
    }
    private void report() {
        if(total==0){status.accept("没有启用的搜索源");return;}
        status.accept((completed==total ? "搜索完成" : "搜索中")+" "+completed+"/"+total+" · "+hits+" 个有效结果 · "+failed+" 个失败"
                +(lastError.isEmpty()?"":" · "+lastError));
    }
}
