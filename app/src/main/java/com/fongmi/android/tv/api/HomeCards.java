package com.fongmi.android.tv.api;

import com.fongmi.android.tv.Constant;
import com.fongmi.android.tv.bean.Vod;
import com.github.catvod.crawler.SpiderDebug;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.concurrent.Callable;
import java.util.concurrent.CancellationException;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

/**
 * The cards a source shows first. A plugin has two calls for them: homeContent, with the categories, and homeVideoContent.
 * The second is an extra: when it failed, the categories and cards of the first were lost with it, and when it answered,
 * it took the place of what a source has to set up, which often comes with the first (issue #103).
 */
final class HomeCards {

    private static final long VIDEO_MS = 10_000;
    // For what comes after the second call, before the page stops waiting.
    private static final long SPARE_MS = 2_000;

    private HomeCards() {
    }

    /**
     * What the second call may take, {@code spent} milliseconds into the first. The page waits Constant.TIMEOUT_VOD for both,
     * and a second call without an answer used that up: the first one's answer never came to the page.
     */
    static long videoMs(long spent) {
        return Math.max(0, Math.min(VIDEO_MS, Constant.TIMEOUT_VOD - SPARE_MS - spent));
    }

    /** The answer of the second call, or nothing when it fails or takes longer than {@code millis}. */
    static String video(ExecutorService workers, long millis, Callable<String> call) throws InterruptedException {
        if (millis <= 0) return "";
        Future<String> answer = workers.submit(call);
        try {
            return answer.get(millis, TimeUnit.MILLISECONDS);
        } catch (ExecutionException | TimeoutException | CancellationException error) {
            SpiderDebug.log(error);
            return "";
        } finally {
            // Too late, or the page was left (interrupted): the plugin is not kept at it.
            answer.cancel(true);
        }
    }

    /** The second call's cards take the place of the first's, except for its actions and folders, which stay in front. */
    static List<Vod> merge(List<Vod> home, List<Vod> video) {
        List<Vod> videos = video.stream().filter(Objects::nonNull).toList();
        List<Vod> cards = new ArrayList<>();
        for (Vod item : home) {
            if (item == null) continue;
            if (videos.isEmpty() || (item.isAction() || item.isFolder()) && videos.stream().noneMatch(other -> same(item, other))) cards.add(item);
        }
        cards.addAll(videos);
        return cards;
    }

    private static boolean same(Vod item, Vod other) {
        if (item.isAction() || other.isAction()) return item.getAction().equals(other.getAction());
        return other.isFolder() && item.getId().equals(other.getId());
    }
}
