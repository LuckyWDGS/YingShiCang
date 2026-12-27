package com.fongmi.android.tv.model;

import com.fongmi.android.tv.bean.Site;
import com.google.common.util.concurrent.MoreExecutors;
import org.junit.Test;
import java.util.ArrayList;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicInteger;
import static org.junit.Assert.*;

public class ViewModelSearchRunnerTest {
    private static Site crawlerSite() { return new Site() { @Override public Integer getType() { return 3; } }; }

    @Test public void uninterruptibleOldCrawlersCannotBlockFreshHttpSearch() throws Exception {
        var http = MoreExecutors.listeningDecorator(Executors.newFixedThreadPool(2));
        var crawlerPool = new ThreadPoolExecutor(2, 2, 0, TimeUnit.MILLISECONDS, new ArrayBlockingQueue<>(2));
        var crawlers = MoreExecutors.listeningDecorator(crawlerPool);
        var timer = Executors.newSingleThreadScheduledExecutor();
        var runner = new ViewModelSearchRunner(http, crawlers, timer, 5000, 2, 2);
        CountDownLatch oldStarted = new CountDownLatch(2), release = new CountDownLatch(1), freshHttp = new CountDownLatch(1);
        try {
            runner.start(java.util.List.of(crawlerSite(), crawlerSite(), crawlerSite()), site -> () -> {
                oldStarted.countDown();
                while (release.getCount() > 0) try { release.await(); } catch (InterruptedException ignored) { }
                return null;
            }, result -> {}, status -> {});
            assertTrue(oldStarted.await(1, TimeUnit.SECONDS));
            runner.stop();
            runner.start(java.util.List.of(crawlerSite(), crawlerSite(), crawlerSite(), crawlerSite(), new Site()), site -> () -> {
                if (site.getType() != 3) freshHttp.countDown();
                return null;
            }, result -> {}, status -> {});
            assertTrue("Fresh HTTP site waited behind stale crawler workers and pending crawler sites", freshHttp.await(1, TimeUnit.SECONDS));
            assertEquals("Old crawler work was interrupted rather than remaining occupied", 1, release.getCount());
            assertTrue(crawlerPool.getQueue().size() <= 2);
        } finally { release.countDown(); runner.stop(); http.shutdownNow(); crawlers.shutdownNow(); timer.shutdownNow(); }
    }

    @Test public void saturatedCrawlerQueueClosesRejectedTasksAndStillSearchesHttp() throws Exception {
        var http = MoreExecutors.listeningDecorator(Executors.newSingleThreadExecutor());
        var crawlerPool = new ThreadPoolExecutor(1, 1, 0, TimeUnit.MILLISECONDS, new ArrayBlockingQueue<>(1));
        var crawlers = MoreExecutors.listeningDecorator(crawlerPool);
        var timer = Executors.newSingleThreadScheduledExecutor();
        var runner = new ViewModelSearchRunner(http, crawlers, timer, 100, 1, 2);
        var occupied = new CountDownLatch(1);
        var release = new CountDownLatch(1);
        var httpStarted = new CountDownLatch(1);
        var done = new CountDownLatch(1);
        var tasks = new java.util.concurrent.CopyOnWriteArrayList<BlockingSearch>();
        try {
            crawlers.submit(() -> { occupied.countDown(); release.await(); return null; });
            assertTrue(occupied.await(1, TimeUnit.SECONDS));
            runner.start(java.util.List.of(crawlerSite(), crawlerSite(), crawlerSite(), new Site()), site -> {
                if (site.getType() != 3) return () -> { httpStarted.countDown(); return null; };
                BlockingSearch task = new BlockingSearch(); tasks.add(task); return task;
            }, result -> {}, status -> { if (status.startsWith("搜索完成 4/4")) done.countDown(); });
            assertTrue(httpStarted.await(1, TimeUnit.SECONDS));
            assertTrue("Rejected tasks left aggregate progress stuck", done.await(5, TimeUnit.SECONDS));
            // Queue rejection is deterministic and is counted once per source;
            // only transport failures receive the bounded retry.
            // Three crawler jobs are created once each. Rejected submissions are
            // terminal and must not consume a retry slot or create a duplicate
            // task while the bounded crawler queue is saturated.
            assertEquals(3, tasks.size());
            for (BlockingSearch task : tasks) assertEquals("Rejected/timed-out resource was not closed once", 1, task.closed.get());
            assertTrue(crawlerPool.getQueue().size() <= 1);
        } finally { release.countDown(); runner.stop(); http.shutdownNow(); crawlers.shutdownNow(); timer.shutdownNow(); }
    }

    @Test public void severalQueriesRunEverySourceOnceEachAndNeverTwiceAtOnce() throws Exception {
        var http = MoreExecutors.listeningDecorator(Executors.newFixedThreadPool(4));
        var timer = Executors.newSingleThreadScheduledExecutor();
        var runner = new ViewModelSearchRunner(http, timer, 5000, 4);
        Site first = new Site(), second = new Site();
        var calls = new java.util.concurrent.ConcurrentHashMap<String, Integer>();
        var running = java.util.Collections.synchronizedSet(java.util.Collections.newSetFromMap(new java.util.IdentityHashMap<Site, Boolean>()));
        var last = new java.util.concurrent.atomic.AtomicReference<String>();
        var overlap = new AtomicInteger();
        var done = new CountDownLatch(1);
        try {
            runner.start(java.util.List.of(first, second), 3, (site, query) -> () -> {
                if (!running.add(site)) overlap.incrementAndGet();
                Thread.sleep(20);
                calls.merge((site == first ? "a" : "b") + query, 1, Integer::sum);
                running.remove(site);
                return null;
            }, result -> {}, status -> { last.set(status); if (status.startsWith("搜索完成 6/6")) done.countDown(); });
            assertTrue(done.await(5, TimeUnit.SECONDS));
            assertEquals(last.get(), java.util.Map.of("a0", 1, "a1", 1, "a2", 1, "b0", 1, "b1", 1, "b2", 1), calls);
            assertEquals("A source ran two queries at once", 0, overlap.get());
        } finally { runner.stop(); http.shutdownNow(); timer.shutdownNow(); }
    }

    private static final class BlockingSearch implements Callable<com.fongmi.android.tv.bean.Result>, AutoCloseable {
        final CountDownLatch started = new CountDownLatch(1), release = new CountDownLatch(1);
        final AtomicInteger closed = new AtomicInteger();
        @Override public com.fongmi.android.tv.bean.Result call() {
            started.countDown();
            boolean waiting = true;
            while (waiting) try { release.await(); waiting = false; } catch (InterruptedException ignored) { }
            return null;
        }
        @Override public void close() { closed.incrementAndGet(); release.countDown(); }
    }

    /** One lane, so the order of the calls is the order they were asked in. */
    @Test public void bilibiliIsAskedAfterAllTheOthers() throws Exception {
        var workers = MoreExecutors.listeningDecorator(Executors.newFixedThreadPool(1));
        var timer = Executors.newSingleThreadScheduledExecutor();
        var runner = new ViewModelSearchRunner(workers, timer, 5000, 1);
        var asked = new java.util.concurrent.CopyOnWriteArrayList<String>();
        var done = new CountDownLatch(8);
        try {
            var sites = java.util.stream.Stream.of("哔哩┃合集", "甲", "B站", "乙").map(name -> Site.get(name, name)).toList();
            runner.start(sites, 2, (site, query) -> () -> { asked.add(site.getName() + query); done.countDown(); return null; }, result -> {}, status -> {});
            assertTrue(done.await(5, TimeUnit.SECONDS));
            assertEquals(java.util.List.of("甲0", "乙0", "甲1", "乙1", "哔哩┃合集0", "B站0", "哔哩┃合集1", "B站1"), asked);
        } finally {
            runner.stop(); workers.shutdownNow(); timer.shutdownNow();
        }
    }
    /** A source answers one query at a time: its second one waiting for the first is no gap for Bilibili. */
    @Test public void bilibiliDoesNotTakeAPlaceAnotherSourceIsWaitingFor() throws Exception {
        var workers = MoreExecutors.listeningDecorator(Executors.newFixedThreadPool(2));
        var timer = Executors.newSingleThreadScheduledExecutor();
        var runner = new ViewModelSearchRunner(workers, timer, 5000, 2);
        var asked = new java.util.concurrent.CopyOnWriteArrayList<String>();
        var done = new CountDownLatch(4);
        try {
            var sites = java.util.stream.Stream.of("甲", "B站").map(name -> Site.get(name, name)).toList();
            runner.start(sites, 2, (site, query) -> () -> { asked.add(site.getName() + query); if (query == 0) Thread.sleep(150); asked.add(site.getName() + query + "完"); done.countDown(); return null; }, result -> {}, status -> {});
            assertTrue(done.await(5, TimeUnit.SECONDS));
            assertEquals(java.util.List.of("甲0", "甲0完"), asked.subList(0, 2));
        } finally {
            runner.stop(); workers.shutdownNow(); timer.shutdownNow();
        }
    }
    @Test public void timeoutClosesResourceAndReleasesLaneForNextSource() throws Exception {
        var workers = MoreExecutors.listeningDecorator(Executors.newFixedThreadPool(1));
        var timer = Executors.newSingleThreadScheduledExecutor();
        var runner = new ViewModelSearchRunner(workers, timer, 100, 1);
        BlockingSearch slow = new BlockingSearch();
        CountDownLatch next = new CountDownLatch(1);
        AtomicInteger assigned = new AtomicInteger();
        try {
            runner.start(java.util.List.of(new Site(), new Site()), site -> assigned.getAndIncrement() == 0 ? slow : () -> { next.countDown(); return null; }, result -> {}, status -> {});
            assertTrue(slow.started.await(1, TimeUnit.SECONDS));
            assertTrue("Timed-out resource kept the only worker occupied", next.await(1, TimeUnit.SECONDS));
            runner.stop();
            assertEquals("Cancellation and timeout must close once", 1, slow.closed.get());
        } finally { slow.release.countDown(); runner.stop(); workers.shutdownNow(); timer.shutdownNow(); }
    }

    @Test public void runnerDeadlineIsTerminalInsteadOfAddingAnotherFullRetry() throws Exception {
        var workers = MoreExecutors.listeningDecorator(Executors.newFixedThreadPool(1));
        var timer = Executors.newSingleThreadScheduledExecutor();
        var runner = new ViewModelSearchRunner(workers, timer, 60, 1);
        AtomicInteger attempts = new AtomicInteger();
        CountDownLatch done = new CountDownLatch(1);
        try {
            runner.start(java.util.List.of(new Site()), site -> {
                attempts.incrementAndGet();
                return new BlockingSearch();
            }, result -> {}, status -> {
                if (status.startsWith("搜索完成 1/1")) done.countDown();
            });
            assertTrue("An exhausted source deadline was retried instead of completing", done.await(500, TimeUnit.MILLISECONDS));
            assertEquals("The runner deadline must not add a second full source attempt", 1, attempts.get());
        } finally { runner.stop(); workers.shutdownNow(); timer.shutdownNow(); }
    }

    @Test public void explicitCancellationMessagesAreTerminalWithoutRetry() throws Exception {
        var workers = MoreExecutors.listeningDecorator(Executors.newFixedThreadPool(2));
        var timer = Executors.newSingleThreadScheduledExecutor();
        var runner = new ViewModelSearchRunner(workers, timer, 2000, 2);
        AtomicInteger attempts = new AtomicInteger();
        CountDownLatch done = new CountDownLatch(1);
        try {
            runner.start(java.util.List.of(new Site(), new Site()), site -> {
                int attempt = attempts.incrementAndGet();
                return () -> {
                    if (attempt == 1) throw new java.io.InterruptedIOException("Search cancelled");
                    throw new java.util.concurrent.TimeoutException("用户取消");
                };
            }, value -> fail("An explicitly cancelled source must not publish a result"), status -> {
                if (status.startsWith("搜索完成 2/2") && status.contains("2 个失败")) done.countDown();
            });
            assertTrue("Explicit cancellation failures were retried", done.await(2, TimeUnit.SECONDS));
            assertEquals("Cancellation and user-stop messages must not consume retry budget", 2, attempts.get());
        } finally { runner.stop(); workers.shutdownNow(); timer.shutdownNow(); }
    }

    @Test public void stopClosesActiveResourceBeforeReplacementSearchStarts() throws Exception {
        var workers = MoreExecutors.listeningDecorator(Executors.newFixedThreadPool(1));
        var timer = Executors.newSingleThreadScheduledExecutor();
        var runner = new ViewModelSearchRunner(workers, timer, 5000, 1);
        BlockingSearch old = new BlockingSearch();
        CountDownLatch replacement = new CountDownLatch(1);
        try {
            runner.start(java.util.List.of(new Site()), site -> old, result -> {}, status -> {});
            assertTrue(old.started.await(1, TimeUnit.SECONDS));
            runner.stop();
            runner.start(java.util.List.of(new Site()), site -> () -> { replacement.countDown(); return null; }, result -> {}, status -> {});
            assertTrue("Old request kept replacement search queued", replacement.await(1, TimeUnit.SECONDS));
            assertEquals(1, old.closed.get());
        } finally { old.release.countDown(); runner.stop(); workers.shutdownNow(); timer.shutdownNow(); }
    }

    @Test public void fastSourcesStartWhileFirstEightSourcesAreStillWaiting() throws Exception {
        var workers = MoreExecutors.listeningDecorator(Executors.newFixedThreadPool(16));
        var timer = Executors.newSingleThreadScheduledExecutor();
        var runner = new ViewModelSearchRunner(workers, timer, 5000, 16);
        CountDownLatch release = new CountDownLatch(1), fast = new CountDownLatch(8);
        try {
            var sites = new ArrayList<Site>();
            for (int i = 0; i < 16; i++) sites.add(new Site());
            AtomicInteger assigned = new AtomicInteger();
            runner.start(sites, site -> {
                int index = assigned.getAndIncrement();
                return () -> { if (index < 8) release.await(); else fast.countDown(); return null; };
            }, value -> {}, status -> {});
            assertTrue("Fast sources were blocked behind the first slow wave", fast.await(2, TimeUnit.SECONDS));
            assertEquals(1, release.getCount());
        } finally { release.countDown(); runner.stop(); workers.shutdownNow(); timer.shutdownNow(); }
    }
    @Test public void searchesEverySourceBeyondThirtyWithoutBlockingOnOneFailure() throws Exception {
        var workers = MoreExecutors.listeningDecorator(Executors.newFixedThreadPool(16));
        var timer = Executors.newSingleThreadScheduledExecutor();
        var runner = new ViewModelSearchRunner(workers, timer, 2000, 16);
        try {
            var sites = new ArrayList<Site>();
            for (int i = 0; i < 67; i++) sites.add(new Site());
            AtomicInteger calls = new AtomicInteger(), active = new AtomicInteger(), peak = new AtomicInteger();
            CountDownLatch done = new CountDownLatch(1);
            runner.start(sites, site -> () -> {
                int number = calls.incrementAndGet();
                peak.accumulateAndGet(active.incrementAndGet(), Math::max);
                try { Thread.sleep(2); if (number == 2) throw new IllegalStateException("failed source"); return null; }
                finally { active.decrementAndGet(); }
            }, result -> {}, status -> { if (status.startsWith("搜索完成 67/67")) done.countDown(); });
            assertTrue(done.await(5, TimeUnit.SECONDS));
            // The injected IllegalStateException is deterministic, so it must
            // not trigger the transport retry budget.
            assertEquals(67, calls.get());
            assertTrue(peak.get() <= 16);
        } finally { runner.stop(); workers.shutdownNow(); timer.shutdownNow(); }
    }

    @Test public void cancellationDiscardsOldSourceResults() throws Exception {
        var workers = MoreExecutors.listeningDecorator(Executors.newFixedThreadPool(4));
        var timer = Executors.newSingleThreadScheduledExecutor();
        var runner = new ViewModelSearchRunner(workers, timer, 2000);
        try {
            CountDownLatch started = new CountDownLatch(1), release = new CountDownLatch(1);
            AtomicInteger reports = new AtomicInteger();
            runner.start(java.util.List.of(new Site()), site -> () -> { started.countDown(); release.await(); return null; }, result -> fail(), status -> reports.incrementAndGet());
            assertTrue(started.await(2, TimeUnit.SECONDS));
            runner.stop(); int count = reports.get(); release.countDown();
            workers.shutdown(); assertTrue(workers.awaitTermination(2, TimeUnit.SECONDS));
            assertEquals(count, reports.get());
        } finally { runner.stop(); workers.shutdownNow(); timer.shutdownNow(); }
    }

    @Test public void transientFailureUsesFreshResourcesAndKeepsHealthyResults() throws Exception {
        var workers = MoreExecutors.listeningDecorator(Executors.newSingleThreadExecutor());
        var timer = Executors.newSingleThreadScheduledExecutor();
        var runner = new ViewModelSearchRunner(workers, timer, 2000, 1);
        Site flaky = new Site(), healthy = new Site();
        AtomicInteger attempts = new AtomicInteger(), closed = new AtomicInteger(), healthyCalls = new AtomicInteger();
        var received = new java.util.concurrent.CopyOnWriteArrayList<String>();
        var statuses = new java.util.concurrent.CopyOnWriteArrayList<String>();
        CountDownLatch done = new CountDownLatch(1);
        class RetryTask implements Callable<com.fongmi.android.tv.bean.Result>, AutoCloseable {
            final int attempt = attempts.incrementAndGet();
            boolean ended;
            @Override public com.fongmi.android.tv.bean.Result call() throws Exception {
                if (attempt == 1) throw new java.net.SocketTimeoutException("temporary");
                return result("recovered");
            }
            @Override public void close() { assertFalse(ended); ended = true; closed.incrementAndGet(); }
        }
        try {
            runner.start(java.util.List.of(flaky, healthy), site -> site == flaky ? new RetryTask() : () -> {
                healthyCalls.incrementAndGet(); return result("healthy");
            }, value -> received.add(value.getList().get(0).getId()), status -> {
                statuses.add(status); if (status.startsWith("搜索完成 2/2")) done.countDown();
            });
            assertTrue(done.await(4, TimeUnit.SECONDS));
            assertEquals(java.util.List.of("healthy", "recovered"), received);
            assertEquals(2, attempts.get()); assertEquals(2, closed.get()); assertEquals(1, healthyCalls.get());
            assertTrue(statuses.get(statuses.size() - 1).contains("0 个失败"));
        } finally { runner.stop(); workers.shutdownNow(); timer.shutdownNow(); }
    }

    @Test public void dnsAndTlsTransportFailuresUseBoundedRetry() throws Exception {
        var workers = MoreExecutors.listeningDecorator(Executors.newSingleThreadExecutor());
        var timer = Executors.newSingleThreadScheduledExecutor();
        var runner = new ViewModelSearchRunner(workers, timer, 2000, 1);
        Site dns = new Site(), tls = new Site();
        AtomicInteger dnsAttempts = new AtomicInteger(), tlsAttempts = new AtomicInteger();
        CountDownLatch done = new CountDownLatch(1);
        try {
            runner.start(java.util.List.of(dns, tls), site -> {
                if (site == dns) return () -> {
                    if (dnsAttempts.incrementAndGet() == 1)
                        throw new java.net.UnknownHostException("temporary DNS failure");
                    return result("dns-recovered");
                };
                return () -> {
                    if (tlsAttempts.incrementAndGet() == 1)
                        throw new javax.net.ssl.SSLHandshakeException("temporary TLS handshake failure");
                    return result("tls-recovered");
                };
            }, value -> {}, status -> {
                if (status.startsWith("搜索完成 2/2") && status.contains("0 个失败")) done.countDown();
            });
            assertTrue("Transient DNS/TLS failures were not retried", done.await(4, TimeUnit.SECONDS));
            assertEquals(2, dnsAttempts.get());
            assertEquals(2, tlsAttempts.get());
        } finally { runner.stop(); workers.shutdownNow(); timer.shutdownNow(); }
    }

    @Test public void deterministicTlsCertificateFailureDoesNotRetry() throws Exception {
        var workers = MoreExecutors.listeningDecorator(Executors.newSingleThreadExecutor());
        var timer = Executors.newSingleThreadScheduledExecutor();
        var runner = new ViewModelSearchRunner(workers, timer, 2000, 1);
        AtomicInteger attempts = new AtomicInteger();
        CountDownLatch done = new CountDownLatch(1);
        try {
            runner.start(java.util.List.of(new Site()), site -> () -> {
                attempts.incrementAndGet();
                throw new javax.net.ssl.SSLHandshakeException("certificate verify failed");
            }, value -> fail("Certificate failure must not publish a result"), status -> {
                if (status.startsWith("搜索完成 1/1") && status.contains("1 个失败")) done.countDown();
            });
            assertTrue("Deterministic certificate TLS failure was retried", done.await(2, TimeUnit.SECONDS));
            assertEquals(1, attempts.get());
        } finally { runner.stop(); workers.shutdownNow(); timer.shutdownNow(); }
    }

    @Test public void wrappedTlsCertificateFailureDoesNotRetry() throws Exception {
        var workers = MoreExecutors.listeningDecorator(Executors.newSingleThreadExecutor());
        var timer = Executors.newSingleThreadScheduledExecutor();
        var runner = new ViewModelSearchRunner(workers, timer, 2000, 1);
        AtomicInteger attempts = new AtomicInteger();
        CountDownLatch done = new CountDownLatch(1);
        try {
            runner.start(java.util.List.of(new Site()), site -> () -> {
                attempts.incrementAndGet();
                var failure = new javax.net.ssl.SSLHandshakeException("handshake failed");
                failure.initCause(new java.security.cert.CertificateException("PKIX path building failed"));
                throw failure;
            }, value -> fail("Wrapped certificate failure must not publish a result"), status -> {
                if (status.startsWith("搜索完成 1/1") && status.contains("1 个失败")) done.countDown();
            });
            assertTrue(done.await(2, TimeUnit.SECONDS));
            assertEquals(1, attempts.get());
        } finally { runner.stop(); workers.shutdownNow(); timer.shutdownNow(); }
    }

    @Test public void wrappedSearchCancellationDoesNotRetryAsTlsFailure() throws Exception {
        var workers = MoreExecutors.listeningDecorator(Executors.newSingleThreadExecutor());
        var timer = Executors.newSingleThreadScheduledExecutor();
        var runner = new ViewModelSearchRunner(workers, timer, 2000, 1);
        AtomicInteger attempts = new AtomicInteger();
        CountDownLatch done = new CountDownLatch(1);
        try {
            runner.start(java.util.List.of(new Site()), site -> () -> {
                attempts.incrementAndGet();
                var tls = new javax.net.ssl.SSLException("TLS wrapper");
                tls.initCause(new java.io.InterruptedIOException("Search deadline exceeded"));
                throw tls;
            }, value -> fail("An explicitly stopped source must not publish a result"), status -> {
                if (status.startsWith("搜索完成 1/1") && status.contains("1 个失败")) done.countDown();
            });
            assertTrue("Wrapped search cancellation was retried", done.await(2, TimeUnit.SECONDS));
            assertEquals(1, attempts.get());
        } finally { runner.stop(); workers.shutdownNow(); timer.shutdownNow(); }
    }

    @Test public void deterministicFailureDoesNotRetryAndCountsSourceOnce() throws Exception {
        var workers = MoreExecutors.listeningDecorator(Executors.newSingleThreadExecutor());
        var timer = Executors.newSingleThreadScheduledExecutor();
        var runner = new ViewModelSearchRunner(workers, timer, 2000, 1);
        AtomicInteger attempts = new AtomicInteger();
        CountDownLatch done = new CountDownLatch(1);
        try {
            runner.start(java.util.List.of(new Site()), site -> () -> {
                attempts.incrementAndGet(); throw new IllegalArgumentException("unavailable");
            }, value -> fail("Failed source published a result"), status -> {
                if (status.startsWith("搜索完成 1/1") && status.contains("1 个失败")) done.countDown();
            });
            assertTrue(done.await(4, TimeUnit.SECONDS));
            assertEquals(1, attempts.get());
        } finally { runner.stop(); workers.shutdownNow(); timer.shutdownNow(); }
    }

    @Test public void replacementDuringBackoffCancelsOldRetryAndStatus() throws Exception {
        var workers = MoreExecutors.listeningDecorator(Executors.newSingleThreadExecutor());
        var timer = Executors.newSingleThreadScheduledExecutor();
        var runner = new ViewModelSearchRunner(workers, timer, 2000, 1);
        AtomicInteger attempts = new AtomicInteger(), oldReports = new AtomicInteger();
        var backoffStatus = new java.util.concurrent.atomic.AtomicReference<String>();
        CountDownLatch waiting = new CountDownLatch(1), fresh = new CountDownLatch(1), barrier = new CountDownLatch(1);
        try {
            runner.start(java.util.List.of(new Site()), site -> () -> {
                attempts.incrementAndGet(); throw new java.net.SocketTimeoutException("temporary");
            }, value -> fail(), status -> {
                if (oldReports.incrementAndGet() == 2) {
                    backoffStatus.set(status);
                    waiting.countDown();
                }
            });
            assertTrue(waiting.await(1, TimeUnit.SECONDS));
            assertTrue("Old search completed instead of waiting for its scheduled retry",
                    backoffStatus.get().startsWith("搜索中 0/1"));
            runner.start(java.util.List.of(new Site()), site -> () -> result("fresh"), value -> fresh.countDown(), status -> {});
            int previousReports = oldReports.get();
            assertTrue(fresh.await(1, TimeUnit.SECONDS));
            // Cross the 700ms retry deadline on the same scheduler before checking
            // that replacement cancelled both the retry and its progress updates.
            timer.schedule(barrier::countDown, 900, TimeUnit.MILLISECONDS);
            assertTrue(barrier.await(2, TimeUnit.SECONDS));
            assertEquals(1, attempts.get()); assertEquals(previousReports, oldReports.get());
        } finally { runner.stop(); workers.shutdownNow(); timer.shutdownNow(); }
    }

    @Test public void filteredSearchPreservesRawRowsForPaginationAndRecovery() throws Exception {
        var workers = MoreExecutors.listeningDecorator(Executors.newSingleThreadExecutor());
        var timer = Executors.newSingleThreadScheduledExecutor();
        var runner = new ViewModelSearchRunner(workers, timer, 2000, 1);
        long revision = com.fongmi.android.tv.api.config.VodConfig.getDiscoveryRevision();
        com.fongmi.android.tv.resource.ResourceHealth.recordDetailFailure("test-source", "invalid",
                new java.io.IOException("资源已下架"), revision);
        CountDownLatch done = new CountDownLatch(1);
        java.util.concurrent.atomic.AtomicReference<com.fongmi.android.tv.bean.Result> received = new java.util.concurrent.atomic.AtomicReference<>();
        try {
            runner.start(java.util.List.of(new Site()), site -> () -> result("invalid"), value -> { received.set(value); done.countDown(); }, status -> {});
            assertTrue(done.await(2, TimeUnit.SECONDS));
            assertTrue(received.get().getList().isEmpty());
            assertEquals("invalid", received.get().getSearchRawList().get(0).getId());
        } finally {
            runner.stop(); workers.shutdownNow(); timer.shutdownNow();
            com.fongmi.android.tv.resource.ResourceHealth.clear();
        }
    }

    private static Site named(String key) {
        return new Site() { @Override public String getKey() { return key; } };
    }

    /** Runs one search to its end on one thread: sources answer in turn. */
    private static void search(ViewModelSearchRunner runner, java.util.List<Site> sites, int queries,
                               java.util.function.BiFunction<Site, Integer, java.util.concurrent.Callable<com.fongmi.android.tv.bean.Result>> tasks) throws Exception {
        CountDownLatch done = new CountDownLatch(1);
        runner.start(sites, queries, tasks, value -> {}, status -> { if (status.startsWith("搜索完成")) done.countDown(); });
        assertTrue(done.await(5, TimeUnit.SECONDS));
    }

    @Test public void aSourceFailingTwiceRunningIsNotAskedForTheOtherQueries() throws Exception {
        var workers = MoreExecutors.listeningDecorator(Executors.newSingleThreadExecutor());
        var timer = Executors.newSingleThreadScheduledExecutor();
        var runner = new ViewModelSearchRunner(workers, timer, 2000, 1);
        Site good = named("good"), bad = named("bad");
        AtomicInteger badAsked = new AtomicInteger(), goodAsked = new AtomicInteger();
        try {
            search(runner, java.util.List.of(good, bad), 6, (site, query) -> () -> {
                if (site == good) { goodAsked.incrementAndGet(); return result("hit"); }
                badAsked.incrementAndGet();
                throw new java.io.IOException("source refused");
            });
            assertEquals(2, badAsked.get());
            assertEquals(6, goodAsked.get());
        } finally { runner.stop(); workers.shutdownNow(); timer.shutdownNow(); }
    }

    @Test public void aSourceFailingThreeSearchesSitsOutTheNext() throws Exception {
        var workers = MoreExecutors.listeningDecorator(Executors.newSingleThreadExecutor());
        var timer = Executors.newSingleThreadScheduledExecutor();
        var bench = new com.fongmi.android.tv.resource.SourceBench();
        var runner = new ViewModelSearchRunner(workers, workers, timer, 2000, 1, 1, bench);
        Site good = named("good"), bad = named("bad");
        AtomicInteger badAsked = new AtomicInteger();
        java.util.function.BiFunction<Site, Integer, java.util.concurrent.Callable<com.fongmi.android.tv.bean.Result>> tasks = (site, query) -> () -> {
            if (site == good) return result("hit");
            badAsked.incrementAndGet();
            throw new java.io.IOException("source refused");
        };
        try {
            for (int i = 0; i < 3; i++) search(runner, java.util.List.of(bad, good), 1, tasks);
            assertEquals(3, badAsked.get());
            assertTrue(bench.resting(com.fongmi.android.tv.resource.SourceIdentity.of("", bad)));
            search(runner, java.util.List.of(bad, good), 1, tasks);
            assertEquals(3, badAsked.get());
        } finally { runner.stop(); workers.shutdownNow(); timer.shutdownNow(); }
    }

    /** "Nothing for this word" shows the source works: two failures before it no longer lead to a rest. */
    @Test public void anEmptyAnswerForgetsTheFailuresBefore() throws Exception {
        var workers = MoreExecutors.listeningDecorator(Executors.newSingleThreadExecutor());
        var timer = Executors.newSingleThreadScheduledExecutor();
        var bench = new com.fongmi.android.tv.resource.SourceBench();
        var runner = new ViewModelSearchRunner(workers, workers, timer, 2000, 1, 1, bench);
        Site good = named("good"), flapping = named("flapping");
        AtomicInteger round = new AtomicInteger();
        try {
            for (int i = 0; i < 6; i++) {
                int now = i;
                search(runner, java.util.List.of(flapping, good), 1, (site, query) -> () -> {
                    if (site == good) return result("hit");
                    round.incrementAndGet();
                    if (now % 3 == 2) return new com.fongmi.android.tv.bean.Result();
                    throw new java.io.IOException("source refused");
                });
            }
            assertEquals("asked every time", 6, round.get());
            assertFalse(bench.resting(com.fongmi.android.tv.resource.SourceIdentity.of("", flapping)));
        } finally { runner.stop(); workers.shutdownNow(); timer.shutdownNow(); }
    }

    /** A plugin that swallows its errors answers "nothing" without a network: the others do not start to count by it. */
    @Test public void anEmptyAnswerDoesNotShowThatTheNetworkWorks() throws Exception {
        var workers = MoreExecutors.listeningDecorator(Executors.newSingleThreadExecutor());
        var timer = Executors.newSingleThreadScheduledExecutor();
        var bench = new com.fongmi.android.tv.resource.SourceBench();
        var runner = new ViewModelSearchRunner(workers, workers, timer, 2000, 1, 1, bench);
        Site silent = named("silent"), bad = named("bad");
        try {
            for (int i = 0; i < 4; i++) search(runner, java.util.List.of(silent, bad), 1, (site, query) -> () -> {
                if (site == silent) return new com.fongmi.android.tv.bean.Result();
                throw new java.io.IOException("network down");
            });
            assertFalse(bench.resting(com.fongmi.android.tv.resource.SourceIdentity.of("", bad)));
        } finally { runner.stop(); workers.shutdownNow(); timer.shutdownNow(); }
    }

    /** Many cut off at once is the line, not the sources: none of them is rested for it, nor what else failed then. */
    @Test public void aBrokenLineRestsNoSource() throws Exception {
        var workers = MoreExecutors.listeningDecorator(Executors.newSingleThreadExecutor());
        var timer = Executors.newScheduledThreadPool(1);
        var bench = new com.fongmi.android.tv.resource.SourceBench();
        var lines = new java.util.concurrent.CopyOnWriteArrayList<String>();
        var runner = new ViewModelSearchRunner(workers, workers, timer, 2000, 1, 1, bench).observe(site -> false, lines::add);
        Site good = named("good"), refuses = named("refuses");
        var cut = java.util.List.of(named("a"), named("b"), named("c"));
        var all = new ArrayList<Site>(cut); all.add(good); all.add(refuses);
        try {
            for (int i = 0; i < 3; i++) search(runner, all, 1, (site, query) -> () -> {
                if (site == good) return result("hit");
                if (site == refuses) throw new java.io.IOException("source refused");
                throw new java.net.UnknownHostException("no line");
            });
            for (Site site : all) assertFalse(bench.resting(com.fongmi.android.tv.resource.SourceIdentity.of("", site)));
            assertTrue(lines.get(0), lines.get(0).contains(" lost=3"));
        } finally { runner.stop(); workers.shutdownNow(); timer.shutdownNow(); }
    }

    /** Hosts that are gone for good are a fifth of many configurations: they are no broken line, and are rested. */
    @Test public void hostsLostInEverySearchAreRestedAgain() throws Exception {
        var workers = MoreExecutors.listeningDecorator(Executors.newSingleThreadExecutor());
        var timer = Executors.newScheduledThreadPool(1);
        var bench = new com.fongmi.android.tv.resource.SourceBench();
        var lines = new java.util.concurrent.CopyOnWriteArrayList<String>();
        var runner = new ViewModelSearchRunner(workers, workers, timer, 2000, 1, 1, bench).observe(site -> false, lines::add);
        Site good = named("good"), refuses = named("refuses");
        var dead = java.util.List.of(named("a"), named("b"), named("c"));
        var all = new ArrayList<Site>(dead); all.add(good); all.add(refuses);
        var asked = java.util.Collections.synchronizedSet(new java.util.HashSet<String>());
        java.util.function.BiFunction<Site, Integer, java.util.concurrent.Callable<com.fongmi.android.tv.bean.Result>> tasks = (site, query) -> () -> {
            asked.add(site.getKey());
            if (site == good) return result("hit");
            if (site == refuses) throw new java.io.IOException("source refused");
            throw new java.net.UnknownHostException("gone");
        };
        try {
            for (int i = 0; i < 4; i++) search(runner, all, 1, tasks);
            assertTrue("taken for the line at first", lines.get(0).contains(" lost=3"));
            for (String line : lines.subList(1, 4)) assertFalse(line, line.contains(" lost="));
            asked.clear();
            search(runner, all, 1, tasks);
            assertEquals("the others rest", java.util.Set.of("good"), asked);
        } finally { runner.stop(); workers.shutdownNow(); timer.shutdownNow(); }
    }

    /** The line breaks while some hosts are gone for good: those newly cut off still speak for it. */
    @Test public void aLineThatBreaksIsStillToldFromHostsLongGone() throws Exception {
        var workers = MoreExecutors.listeningDecorator(Executors.newSingleThreadExecutor());
        var timer = Executors.newScheduledThreadPool(1);
        var bench = new com.fongmi.android.tv.resource.SourceBench();
        var lines = new java.util.concurrent.CopyOnWriteArrayList<String>();
        var runner = new ViewModelSearchRunner(workers, workers, timer, 2000, 1, 1, bench).observe(site -> false, lines::add);
        Site good = named("good");
        var dead = java.util.List.of(named("a"), named("b"), named("c"));
        var cut = java.util.List.of(named("d"), named("e"), named("f"));
        var all = new ArrayList<Site>(dead); all.addAll(cut); all.add(good);
        var broken = new java.util.concurrent.atomic.AtomicBoolean();
        java.util.function.BiFunction<Site, Integer, java.util.concurrent.Callable<com.fongmi.android.tv.bean.Result>> tasks = (site, query) -> () -> {
            if (dead.contains(site) || broken.get() && cut.contains(site)) throw new java.net.UnknownHostException("gone");
            return result("hit");
        };
        try {
            search(runner, all, 1, tasks);
            broken.set(true);
            search(runner, all, 1, tasks);
            assertTrue(lines.get(1), lines.get(1).contains(" lost=6"));
            broken.set(false);
            search(runner, all, 1, tasks);
            assertFalse("only the hosts long gone", lines.get(2).contains(" lost="));
            // It breaks once more: the sources answered in between, so this is the line again.
            broken.set(true);
            search(runner, all, 1, tasks);
            assertTrue(lines.get(3), lines.get(3).contains(" lost=6"));
        } finally { runner.stop(); workers.shutdownNow(); timer.shutdownNow(); }
    }

    /** A start that was called off, a Python source's for one, says nothing about the source. */
    @Test public void whatWasCalledOffIsNoFailureOfTheSource() throws Exception {
        var workers = MoreExecutors.listeningDecorator(Executors.newSingleThreadExecutor());
        var timer = Executors.newScheduledThreadPool(1);
        var bench = new com.fongmi.android.tv.resource.SourceBench();
        var runner = new ViewModelSearchRunner(workers, workers, timer, 2000, 1, 1, bench);
        Site good = named("good"), off = named("off");
        try {
            for (int i = 0; i < 4; i++) search(runner, java.util.List.of(good, off), 1, (site, query) -> () -> {
                if (site == good) return result("hit");
                throw new IllegalStateException("not started", new java.util.concurrent.CancellationException());
            });
            assertFalse(bench.resting(com.fongmi.android.tv.resource.SourceIdentity.of("", off)));
        } finally { runner.stop(); workers.shutdownNow(); timer.shutdownNow(); }
    }

    /** Lost once, reached again since, and cut off with the others now: that is the line. */
    @Test public void aSourceReachedSinceSpeaksForTheLineAgain() throws Exception {
        var workers = MoreExecutors.listeningDecorator(Executors.newSingleThreadExecutor());
        var timer = Executors.newScheduledThreadPool(1);
        var bench = new com.fongmi.android.tv.resource.SourceBench();
        var runner = new ViewModelSearchRunner(workers, workers, timer, 2000, 1, 1, bench);
        Site good = named("good");
        var weak = java.util.List.of(named("a"), named("b"), named("c"));
        var all = new ArrayList<Site>(weak); all.add(good);
        try {
            for (boolean broken : new boolean[]{true, false, false, true}) search(runner, all, 1, (site, query) -> () -> {
                if (site == good) return result("hit");
                if (broken) throw new java.net.UnknownHostException("no line");
                throw new java.io.IOException("source refused");
            });
            for (Site site : weak) assertFalse(bench.resting(com.fongmi.android.tv.resource.SourceIdentity.of("", site)));
        } finally { runner.stop(); workers.shutdownNow(); timer.shutdownNow(); }
    }

    /** A search left early counts its failures too, as it did when they were counted one by one. */
    @Test public void aSearchLeftEarlyStillCountsWhatFailed() throws Exception {
        var workers = MoreExecutors.listeningDecorator(Executors.newSingleThreadExecutor());
        var timer = Executors.newSingleThreadScheduledExecutor();
        var bench = new com.fongmi.android.tv.resource.SourceBench();
        var runner = new ViewModelSearchRunner(workers, workers, timer, 5000, 1, 1, bench);
        Site good = named("good"), bad = named("bad"), slow = named("slow");
        try {
            for (int i = 0; i < 3; i++) {
                var reached = new CountDownLatch(1);
                runner.start(java.util.List.of(bad, good, slow), 1, (site, query) -> () -> {
                    if (site == good) return result("hit");
                    if (site == bad) throw new java.io.IOException("source refused");
                    reached.countDown();
                    new CountDownLatch(1).await();
                    return null;
                }, value -> {}, status -> {});
                assertTrue(reached.await(2, TimeUnit.SECONDS));
                runner.stop();
            }
            assertTrue(bench.resting(com.fongmi.android.tv.resource.SourceIdentity.of("", bad)));
            assertFalse(bench.resting(com.fongmi.android.tv.resource.SourceIdentity.of("", slow)));
        } finally { runner.stop(); workers.shutdownNow(); timer.shutdownNow(); }
    }

    @Test public void nothingCountsWhenNoSourceAnswers() throws Exception {
        var workers = MoreExecutors.listeningDecorator(Executors.newSingleThreadExecutor());
        var timer = Executors.newSingleThreadScheduledExecutor();
        var bench = new com.fongmi.android.tv.resource.SourceBench();
        var runner = new ViewModelSearchRunner(workers, workers, timer, 2000, 1, 1, bench);
        try {
            for (int i = 0; i < 4; i++) search(runner, java.util.List.of(named("a"), named("b")), 1, (site, query) -> () -> {
                throw new java.io.IOException("network down");
            });
            assertFalse(bench.resting(com.fongmi.android.tv.resource.SourceIdentity.of("", named("a"))));
            assertFalse(bench.resting(com.fongmi.android.tv.resource.SourceIdentity.of("", named("b"))));
        } finally { runner.stop(); workers.shutdownNow(); timer.shutdownNow(); }
    }

    @Test public void sourcesKnownToBeMissingAreLeftOutAndTheRoundIsSummedUpInOneLine() throws Exception {
        var workers = MoreExecutors.listeningDecorator(Executors.newFixedThreadPool(2));
        var timer = Executors.newSingleThreadScheduledExecutor();
        Site good = named("good"), refuses = named("refuses"), parses = named("parses"), gone = named("gone"), goneToo = named("gone-too");
        var asked = java.util.Collections.synchronizedList(new ArrayList<String>());
        var lines = new java.util.concurrent.CopyOnWriteArrayList<String>();
        var last = new java.util.concurrent.atomic.AtomicReference<String>();
        var runner = new ViewModelSearchRunner(workers, timer, 5000, 2).observe(site -> site == gone || site == goneToo, lines::add);
        var done = new CountDownLatch(1);
        try {
            runner.start(java.util.List.of(gone, good, refuses, goneToo, parses), site -> () -> {
                asked.add(site.getKey());
                if (site == refuses) throw new IllegalStateException("源插件初始化失败");
                if (site == parses) throw new org.json.JSONException("bad");
                return result("hit");
            }, result -> {}, status -> { last.set(status); if (status.startsWith("搜索完成")) done.countDown(); });
            assertTrue(done.await(2, TimeUnit.SECONDS));
            assertEquals(java.util.Set.of("good", "refuses", "parses"), new java.util.HashSet<>(asked));
            assertTrue(last.get(), last.get().startsWith("搜索完成 3/3 · 1 个有效结果 · 2 个失败"));
            for (int i = 0; i < 50 && lines.isEmpty(); i++) Thread.sleep(20);
            assertEquals(1, lines.size());
            String line = lines.get(0).replaceAll(" ms=\\d+", "").replaceAll(" waited=\\d+", "");
            assertEquals("outcome=done asked=3/3 hits=1 failed=2 missing=2 with=1 empty=0 errors=IllegalStateException:1,JSONException:1", line);
            // The runner's own deadline arrives as a library subclass; it is named by its platform parent.
            assertEquals("TimeoutException", ViewModelSearchRunner.kind(new java.util.concurrent.TimeoutException() { }));
            assertEquals("IOException", ViewModelSearchRunner.kind(new java.io.IOException("x")));
            // Stopping a finished search says nothing more; a search cut short says where it was.
            runner.stop();
            assertEquals(1, lines.size());
            var hold = new CountDownLatch(1);
            runner.start(java.util.List.of(good, refuses), site -> () -> { hold.await(); return null; }, result -> {}, status -> {});
            runner.stop();
            hold.countDown();
            assertEquals(2, lines.size());
            assertTrue(lines.get(1), lines.get(1).startsWith("outcome=stopped asked=0/2 hits=0 failed=0 missing=0 ms="));
        } finally { runner.stop(); workers.shutdownNow(); timer.shutdownNow(); }
    }

    @Test public void aPausedSearchStartsNoFurtherSourceUntilResumed() throws Exception {
        var workers = MoreExecutors.listeningDecorator(Executors.newFixedThreadPool(2));
        var timer = Executors.newSingleThreadScheduledExecutor();
        var runner = new ViewModelSearchRunner(workers, timer, 5000, 1);
        var started = new java.util.concurrent.CopyOnWriteArrayList<Site>();
        var firstRunning = new CountDownLatch(1);
        var release = new CountDownLatch(1);
        var done = new CountDownLatch(1);
        Site first = new Site(), second = new Site(), third = new Site();
        try {
            runner.start(java.util.List.of(first, second, third), site -> () -> {
                started.add(site);
                if (site == first) { firstRunning.countDown(); release.await(); }
                return result("hit");
            }, result -> {}, status -> { if (status.startsWith("搜索完成 3/3")) done.countDown(); });
            assertTrue(firstRunning.await(1, TimeUnit.SECONDS));
            assertEquals("two sources wait while the screen is hidden", 2, runner.pause());
            assertEquals(1, runner.running());
            // The source already running finishes; the next one is not started.
            release.countDown();
            Thread.sleep(300);
            assertEquals(java.util.List.of(first), started);
            assertFalse(runner.finished());
            // Pausing again while paused changes nothing; resuming starts the two left.
            assertEquals(2, runner.pause());
            assertEquals(2, runner.resume());
            assertTrue(done.await(2, TimeUnit.SECONDS));
            assertEquals(3, started.size());
            assertEquals("not paused any more", -1, runner.resume());
            assertEquals("nothing left to wait", -1, runner.pause());
            assertEquals(-1, runner.resume());
        } finally { release.countDown(); runner.stop(); workers.shutdownNow(); timer.shutdownNow(); }
    }

    /** A configuration loaded meanwhile ends the search: whoever waits for it has to hear of it, and not as "finished". */
    @Test public void aSearchCutShortByAConfigurationSaysSo() throws Exception {
        var http = MoreExecutors.listeningDecorator(Executors.newSingleThreadExecutor());
        var timer = Executors.newSingleThreadScheduledExecutor();
        var runner = new ViewModelSearchRunner(http, timer, 5000, 1);
        CountDownLatch started = new CountDownLatch(1), release = new CountDownLatch(1), told = new CountDownLatch(1);
        AtomicInteger cuts = new AtomicInteger();
        var statuses = new CopyOnWriteArrayList<String>();
        try {
            runner.start(java.util.List.of(new Site(), new Site()), 1, (site, query) -> () -> { started.countDown(); release.await(); return null; },
                    result -> {}, statuses::add, () -> { cuts.incrementAndGet(); told.countDown(); });
            assertTrue(started.await(1, TimeUnit.SECONDS));
            new com.fongmi.android.tv.api.config.VodConfig().config(null);
            release.countDown();
            assertTrue("The end of the search was kept quiet", told.await(1, TimeUnit.SECONDS));
            assertFalse(runner.finished());
            assertEquals("Only the opening line, no end", 1, statuses.size());
            assertEquals(0, runner.running());
            assertEquals(1, cuts.get());
        } finally { release.countDown(); runner.stop(); http.shutdownNow(); timer.shutdownNow(); }
    }

    /** Stopped, or replaced by another search, it has nobody left to tell. */
    @Test public void aSearchStoppedBeforeTheConfigurationSaysNothing() throws Exception {
        var http = MoreExecutors.listeningDecorator(Executors.newFixedThreadPool(2));
        var timer = Executors.newSingleThreadScheduledExecutor();
        var runner = new ViewModelSearchRunner(http, timer, 5000, 1);
        CountDownLatch started = new CountDownLatch(1), release = new CountDownLatch(1), done = new CountDownLatch(1);
        AtomicInteger cuts = new AtomicInteger();
        try {
            runner.start(java.util.List.of(new Site()), 1, (site, query) -> () -> {
                started.countDown();
                while (release.getCount() > 0) try { release.await(); } catch (InterruptedException ignored) { }
                return null;
            }, result -> {}, status -> {}, cuts::incrementAndGet);
            assertTrue(started.await(1, TimeUnit.SECONDS));
            new com.fongmi.android.tv.api.config.VodConfig().config(null);
            runner.start(java.util.List.of(new Site()), 1, (site, query) -> () -> null, result -> {},
                    status -> { if (status.startsWith("搜索完成")) done.countDown(); }, cuts::incrementAndGet);
            release.countDown();
            assertTrue(done.await(1, TimeUnit.SECONDS));
            assertTrue(runner.finished());
            assertEquals(0, cuts.get());
        } finally { release.countDown(); runner.stop(); http.shutdownNow(); timer.shutdownNow(); }
    }

    /** Behind the player while a phone puts another configuration in place: on the way back none of the old one's sources is started. */
    @Test public void aPausedSearchFromBeforeAConfigurationAsksNobodyOnReturnAndSaysSo() throws Exception {
        var http = MoreExecutors.listeningDecorator(Executors.newSingleThreadExecutor());
        var timer = Executors.newSingleThreadScheduledExecutor();
        var runner = new ViewModelSearchRunner(http, timer, 5000, 1);
        AtomicInteger asked = new AtomicInteger(), cuts = new AtomicInteger();
        try {
            runner.pause();
            runner.start(java.util.List.of(new Site(), new Site()), 1, (site, query) -> () -> { asked.incrementAndGet(); return null; },
                    result -> {}, status -> {}, cuts::incrementAndGet);
            new com.fongmi.android.tv.api.config.VodConfig().config(null);
            assertEquals("told on the way back", 0, cuts.get());
            runner.resume();
            http.submit(() -> {}).get(1, TimeUnit.SECONDS);
            assertEquals("a source of the configuration before was asked", 0, asked.get());
            assertEquals(1, cuts.get());
            assertEquals("nothing is left of it", -1, runner.pause());
        } finally { runner.stop(); http.shutdownNow(); timer.shutdownNow(); }
    }
    @Test public void aSearchStartedWhilePausedWaitsForTheScreen() throws Exception {
        var workers = MoreExecutors.listeningDecorator(Executors.newSingleThreadExecutor());
        var timer = Executors.newSingleThreadScheduledExecutor();
        var runner = new ViewModelSearchRunner(workers, timer, 5000, 2);
        var asked = new AtomicInteger();
        var done = new CountDownLatch(1);
        try {
            runner.pause();
            runner.start(java.util.List.of(new Site(), new Site()), site -> () -> { asked.incrementAndGet(); return null; },
                    result -> {}, status -> { if (status.startsWith("搜索完成 2/2")) done.countDown(); });
            Thread.sleep(200);
            assertEquals(0, asked.get());
            assertEquals(2, runner.resume());
            assertTrue(done.await(2, TimeUnit.SECONDS));
            assertEquals(2, asked.get());
        } finally { runner.stop(); workers.shutdownNow(); timer.shutdownNow(); }
    }

    private static com.fongmi.android.tv.bean.Result result(String id) {
        var vod = new com.fongmi.android.tv.bean.Vod() {
            @Override public String getId() { return id; }
            @Override public String getName() { return id; }
            @Override public boolean isFolder() { return false; }
            @Override public boolean isAction() { return false; }
            @Override public String getSiteKey() { return "test-source"; }
        };
        var result = new com.fongmi.android.tv.bean.Result(); result.setList(java.util.List.of(vod)); return result;
    }
}
