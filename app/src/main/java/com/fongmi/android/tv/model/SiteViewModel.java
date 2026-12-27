package com.fongmi.android.tv.model;

import android.os.SystemClock;

import androidx.lifecycle.LiveData;
import androidx.lifecycle.MutableLiveData;
import androidx.lifecycle.ViewModel;

import com.fongmi.android.tv.App;
import com.fongmi.android.tv.Constant;
import com.fongmi.android.tv.api.SiteApi;
import com.fongmi.android.tv.api.config.VodConfig;
import com.fongmi.android.tv.bean.Result;
import com.fongmi.android.tv.bean.Site;
import com.fongmi.android.tv.bean.Vod;
import com.fongmi.android.tv.exception.ExtractException;
import com.fongmi.android.tv.resource.ResourceHealth;
import com.github.catvod.utils.Trans;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import com.fongmi.android.tv.utils.Task;

import java.util.concurrent.Callable;
import java.util.function.Consumer;

public class SiteViewModel extends ViewModel {

    private static final long CONFIG_WAIT_MS = 45_000;

    /** Handed over by homeContent(key) and categoryContent for a source that did not answer; one that has nothing gives an empty result. */
    public static final Result NO_ANSWER = Result.empty();

    private final MutableLiveData<Result> result;
    private final MutableLiveData<Result> search;
    private final SearchBatches batches = new SearchBatches();
    private final MutableLiveData<Result> action;
    private final MutableLiveData<String> searchStatus = new MutableLiveData<>();
    private int searchGeneration;
    private int configWait;
    private final PageRequest pageRequest = new PageRequest(VodConfig::getDiscoveryRevision);
    private java.util.concurrent.CompletableFuture<Void> configWaiting;

    public LiveData<String> getSearchStatus() { return searchStatus; }

    // The generation of the aggregate search that has heard from every source, or was cut short (searchCutShort).
    private final MutableLiveData<Integer> searchDone = new MutableLiveData<>();

    public LiveData<Integer> getSearchDone() { return searchDone; }

    /** A retained value replayed to a new observer may belong to an earlier search. */
    public boolean isCurrentSearch(Integer generation) { return generation != null && generation == searchGeneration; }

    private void searchStatus(int generation, String status) {
        // Results are posted before the status of the same answer, so the last cards arrive first.
        boolean done = searches.finished();
        com.fongmi.android.tv.App.post(() -> {
            if (generation != searchGeneration) return;
            searchStatus.setValue(status);
            if (done) searchDone.setValue(generation);
        });
    }

    /**
     * A configuration was loaded during the search, which ended with it. Told as its end once that one is there: the page
     * tells the two apart and searches again (SearchSourceGate.searchEnded; a detail only if it still waits,
     * VodFallbackPolicy.searchFinished). It has a wait of its own, since a second awaitConfig would take the place of the
     * first, a detail's or an address's.
     */
    private void searchCutShort(int generation) {
        App.post(() -> {
            if (generation != searchGeneration) return;
            VodConfig.get().whenReady(CONFIG_WAIT_MS).thenRun(() -> App.post(() -> {
                if (generation == searchGeneration) searchDone.setValue(generation);
            }));
        });
    }

    /** Every source of the search begun last has answered. */
    public boolean isSearchFinished() { return searches.finished(); }

    /**
     * A configuration has been loaded, or could not be. A search that was over by then has nothing left to notice it by, so
     * its page is told as of its end, once it shows. Nothing is waited for here: whenReady loads a configuration that is not
     * there, and as every load ends in this event one that cannot be loaded would be asked for without end.
     */
    public void configLoaded() {
        int generation = searchGeneration;
        App.post(() -> { if (generation == searchGeneration) searchDone.setValue(generation); });
    }

    private final ViewModelTaskRunner<TaskType> tasks;
    private final ViewModelSearchRunner searches;

    public SiteViewModel() {
        result = new MutableLiveData<>();
        search = new MutableLiveData<>();
        action = new MutableLiveData<>();
        tasks = new ViewModelTaskRunner<>(TaskType.class);
        searches = new ViewModelSearchRunner();
    }

    public LiveData<Result> getResult() {
        return result;
    }

    /** Tells that an answer of the aggregate search came. A page that stops while it searches takes them with {@link #takeSearch}. */
    public LiveData<Result> getSearch() {
        return search;
    }

    /** The answers that came since this was last asked, none left out, whatever covered the page meanwhile. */
    public List<Result> takeSearch() {
        return batches.take();
    }

    private void searchBatch(int generation, Result value) {
        App.post(() -> {
            if (generation != searchGeneration) return;
            batches.add(value);
            search.setValue(value);
        });
    }

    private int nextGeneration() {
        batches.clear();
        return ++searchGeneration;
    }

    /** Where the searches begun from here on come from (search_round's by=). */
    public void searchFrom(String origin) {
        searches.from(origin);
    }

    public LiveData<Result> getAction() {
        return action;
    }

    public SiteViewModel init() {
        search.setValue(null);
        result.setValue(null);
        action.setValue(null);
        return this;
    }

    public void homeContent() {
        long deadline = deadline();
        execute(TaskType.RESULT, result, () -> SiteApi.homeContent(VodConfig.get().getHome(), false, deadline));
    }

    /** What a source's own page shows, the home source or not. */
    public void homeContent(String key) {
        long deadline = deadline();
        Site site = VodConfig.get().getSite(key);
        page(() -> SiteApi.homeContent(site, true, deadline));
    }

    /** When a request made now is given up: counted from here, not from when a thread takes it up. */
    private static long deadline() {
        return SystemClock.elapsedRealtime() + Constant.TIMEOUT_VOD;
    }

    public void categoryContent(String key, String tid, String page, boolean filter, HashMap<String, String> extend) {
        page(() -> SiteApi.categoryContent(key, tid, page, filter, extend));
    }

    /** The answer to a request that another has taken the place of is dropped, also when it was on its way here already: a list would show both. */
    private void page(Callable<Result> callable) {
        int request = pageRequest.ask();
        Consumer<Result> deliver = value -> App.post(() -> {
            if (pageRequest.answered(request, value)) result.setValue(value);
        });
        tasks.execute(TaskType.RESULT, Constant.TIMEOUT_VOD, callable, deliver, error -> {
            error.printStackTrace();
            deliver.accept(NO_ANSWER);
        });
    }

    /** Whether a result handed over is the answer to what was asked last, of the configuration in use (PageRequest). */
    public boolean isCurrentPage(Result value) {
        return pageRequest.isCurrent(value);
    }

    /** Whether the answer to what was asked last is still to come. */
    public boolean isPageOpen() {
        return pageRequest.isOpen();
    }

    /** Ends what homeContent(key), categoryContent and action have at the source. */
    public void cancelPage() {
        pageRequest.cancel();
        tasks.cancelAll();
    }

    public void action(String key, String act) {
        execute(TaskType.ACTION, action, () -> SiteApi.action(key, act));
    }

    public void detailContent(String key, String id) {
        execute(TaskType.RESULT, result, () -> SiteApi.detailContent(key, id));
    }

    /**
     * A title opened during launch has no sites yet: its detail failed at once and the page was left
     * empty. A configuration address that stops answering takes 20s to fall back to the saved copy.
     */
    public void awaitConfig(Runnable ready) {
        int request = ++configWait;
        if (configWaiting != null) configWaiting.cancel(false);
        if (VodConfig.get().isReady()) {
            ready.run();
            return;
        }
        configWaiting = VodConfig.get().whenReady(CONFIG_WAIT_MS);
        configWaiting.thenRun(() -> {
            App.post(() -> {
                if (request == configWait) ready.run();
            });
        });
    }

    public void searchContent(Site site, String keyword, boolean quick, String page) {
        execute(TaskType.RESULT, result, SearchTask.create(site, keyword, quick, page),
                value -> result.postValue(filterSearchResult(value)));
    }

    public void searchContent(List<Site> sites, String keyword, boolean quick) {
        int generation = nextGeneration();
        // One that does not take part answers with nothing, unasked: that is no answer of the source's.
        List<Site> asked = quick ? sites.stream().filter(Site::isQuickSearch).toList() : sites;
        if (quick) searches.from("detail");
        searches.start(asked, 1, (site, query) -> SearchTask.create(site, keyword, quick),
                value -> searchBatch(generation, value),
                status -> searchStatus(generation, status), () -> searchCutShort(generation));
    }

    /** Several keywords over the same sources, as one aggregate search. */
    public void searchContent(List<Site> sites, List<String> keywords, boolean quick) {
        int generation = nextGeneration();
        searches.start(sites, keywords.size(), (site, query) -> SearchTask.create(site, keywords.get(query), quick),
                value -> searchBatch(generation, value),
                status -> searchStatus(generation, status), () -> searchCutShort(generation));
    }

    private void execute(TaskType type, MutableLiveData<Result> liveData, Callable<Result> callable) {
        execute(type, liveData, callable, liveData::postValue);
    }

    private void execute(TaskType type, MutableLiveData<Result> liveData, Callable<Result> callable,
                         Consumer<Result> onSuccess) {
        tasks.execute(type, callable instanceof SiteApi.SearchTask ? Constant.TIMEOUT_SEARCH : Constant.TIMEOUT_VOD, callable, onSuccess, error -> {
            if (error instanceof ExtractException) liveData.postValue(Result.error(error.getMessage()));
            else liveData.postValue(Result.empty());
            error.printStackTrace();
        });
    }

    /** Apply aggregate-search card/health rules to a single-source page. */
    static Result filterSearchResult(Result value) {
        if (value == null) return null;
        List<Vod> raw = new ArrayList<>(value.getList());
        value.setSearchRawList(raw);
        long revision = VodConfig.getDiscoveryRevision();
        value.setList(raw.stream()
                .filter(ResourceHealth::isSearchCard)
                .filter(item -> !ResourceHealth.isFiltered(revision, item.getSiteKey(), item.getId()))
                .toList());
        return value;
    }

    public void stopSearch() {
        nextGeneration();
        searches.stop();
    }

    /** The results screen went behind another one: start no further source. "pending=N running=M", or "" if none waits. */
    public String pauseSearch() {
        int waiting = searches.pause();
        return waiting < 0 ? "" : "pending=" + waiting + " running=" + searches.running();
    }

    /**
     * Back on the results screen: start the sources still waiting. "pending=N held=M", or "" if there are neither sources
     * waiting nor answers that came meanwhile.
     */
    public String resumeSearch() {
        int waiting = searches.resume();
        return waiting < 0 && batches.size() == 0 ? "" : "pending=" + Math.max(0, waiting) + " held=" + batches.size();
    }

    /** Reset the aggregate result page without sending nulls to playback's quick-search observers. */
    public void resetSearch() {
        stopSearch();
        // A recreated CollectActivity starts observing this retained ViewModel
        // after initView. Its previous batch/status must not be replayed.
        search.setValue(null);
        searchStatus.setValue("");
    }

    @Override
    protected void onCleared() {
        configWait++;
        if (configWaiting != null) configWaiting.cancel(false);
        stopSearch();
        tasks.cancelAll();
    }

    private static final class SearchTask {
        private static final String FIRST_PAGE = "1";
        private static SiteApi.SearchTask create(Site site, String keyword, boolean quick) {
            return create(site, keyword, quick, FIRST_PAGE);
        }
        private static SiteApi.SearchTask create(Site site, String keyword, boolean quick, String page) {
            return SiteApi.searchTask(site, Trans.t2s(keyword), quick, page);
        }
    }

    private enum TaskType {RESULT, ACTION}
}
