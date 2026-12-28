package com.fongmi.android.tv.model;

import androidx.lifecycle.LiveData;
import androidx.lifecycle.MutableLiveData;

import com.fongmi.android.tv.Constant;
import com.fongmi.android.tv.App;
import com.fongmi.android.tv.api.SiteApi;
import com.fongmi.android.tv.api.compat.AiDramaIdentity;
import com.fongmi.android.tv.api.config.VodConfig;
import com.fongmi.android.tv.bean.Result;
import com.fongmi.android.tv.bean.Vod;
import com.fongmi.android.tv.exception.ExtractException;
import com.fongmi.android.tv.playback.PlaybackResult;
import com.fongmi.android.tv.diagnostics.DiagnosticLog;
import com.fongmi.android.tv.playback.vod.VodDataSource;
import com.fongmi.android.tv.playback.vod.VodDetailCache;
import com.fongmi.android.tv.playback.vod.VodDetailResult;
import com.fongmi.android.tv.playback.vod.VodPlayRequest;
import com.fongmi.android.tv.playback.vod.VodPlaybackController;
import com.fongmi.android.tv.playback.vod.VodPlaybackHost;
import com.fongmi.android.tv.playback.vod.VodPlaybackState;
import com.fongmi.android.tv.playback.vod.VodSeasonResult;
import com.fongmi.android.tv.resource.ResourceHealth;
import com.fongmi.android.tv.utils.Task;
import com.github.catvod.utils.Trans;

import java.util.List;
import java.util.function.Consumer;

public class VideoViewModel extends SiteViewModel implements VodDataSource {

    private final MutableLiveData<VodDetailResult> detail;
    private final MutableLiveData<PlaybackResult<VodPlayRequest>> preload;
    private final MutableLiveData<PlaybackResult<VodPlayRequest>> playback;
    private final MutableLiveData<VodSeasonResult> seasons;
    private final ViewModelTaskRunner<TaskType> requestTasks;
    private final VodPlaybackState playbackState;
    private int detailGeneration, fetchGeneration, playbackGeneration, preloadGeneration;

    public VideoViewModel() {
        detail = new MutableLiveData<>();
        preload = new MutableLiveData<>();
        playback = new MutableLiveData<>();
        seasons = new MutableLiveData<>();
        requestTasks = new ViewModelTaskRunner<>(TaskType.class);
        playbackState = new VodPlaybackState();
    }

    public LiveData<VodDetailResult> getDetail() {
        return detail;
    }

    public LiveData<PlaybackResult<VodPlayRequest>> getPreload() {
        return preload;
    }

    public LiveData<PlaybackResult<VodPlayRequest>> getPlayback() {
        return playback;
    }

    public LiveData<VodSeasonResult> getSeasons() {
        return seasons;
    }

    public VodPlaybackController createPlaybackController(VodPlaybackHost host) {
        return new VodPlaybackController(host, this, playbackState);
    }

    // After a cached detail: the source is asked again once the first play address has answered (so a
    // plugin serving one call at a time, as WoGG's lock does, answers the address first), or after a while.
    static final long FRESH_DETAIL_DELAY_MS = 8_000;
    private Runnable freshDetail;
    private final Runnable freshDetailDue = this::startFreshDetail;

    @Override
    public String configUrl() {
        return VodConfig.getUrl();
    }

    @Override
    public int configId() {
        return VodConfig.getCid();
    }

    // Only a newer request makes an answer void. One from before the configuration was loaded anew or replaced is handed on
    // like any other: the page asks again or says so (VodPlaybackController.isConfigChanged). Dropped here, it waited for good.
    @Override
    public void detailContent(String key, String id) {
        requestTasks.cancelAll();
        int generation = ++detailGeneration;
        long revision = VodConfig.getDiscoveryRevision();
        String config = VodConfig.getUrl();
        clearFreshDetail();
        Task.execute(() -> {
            Result cached = VodDetailCache.get(config, key, id, System.currentTimeMillis());
            App.post(() -> {
                if (generation != detailGeneration) return;
                if (cached == null) {
                    fetchDetail(key, id, config, generation, revision);
                    return;
                }
                freshDetail = () -> fetchDetail(key, id, config, generation, revision);
                App.post(freshDetailDue, FRESH_DETAIL_DELAY_MS);
                DiagnosticLog.write(App.get(), "vod_detail_cached", "lines=" + cached.getVod().getFlags().size());
                detail.setValue(new VodDetailResult(key, id, cached, true));
            });
        });
    }

    @Override
    public void freshDetail(String key, String id) {
        // Same generation: the title on screen is the same one, and a preload under way stays valid.
        clearFreshDetail();
        fetchDetail(key, id, VodConfig.getUrl(), detailGeneration, VodConfig.getDiscoveryRevision());
    }

    private void startFreshDetail() {
        Runnable start = freshDetail;
        clearFreshDetail();
        if (start != null) start.run();
    }

    private void clearFreshDetail() {
        freshDetail = null;
        App.removeCallbacks(freshDetailDue);
    }

    private void fetchDetail(String key, String id, String config, int generation, long revision) {
        int token = ++fetchGeneration;
        requestTasks.execute(
                TaskType.DETAIL,
                Constant.TIMEOUT_VOD,
                () -> new VodDetailResult(key, id, loadDetail(key, id)),
                value -> {
                    String kept = VodDetailCache.encode(config, key, id, value.result(), System.currentTimeMillis());
                    App.post(() -> {
                        if (generation != detailGeneration || token != fetchGeneration) return;
                        ResourceHealth.recordDetail(key, id, value.result(), revision);
                        if (revision == VodConfig.getDiscoveryRevision()) Task.execute(() -> VodDetailCache.write(config, key, id, kept));
                        detail.setValue(value);
                    });
                },
                error -> App.post(() -> {
                    if (generation != detailGeneration || token != fetchGeneration) return;
                    ResourceHealth.recordDetailFailure(key, id, error, revision);
                    detail.setValue(new VodDetailResult(key, id, Result.error(
                            ResourceHealth.failureStatus(error) == ResourceHealth.Status.INVALID
                                    ? "此资源暂时不可用" : "暂时无法连接此资源，请稍后再试")));
                }));
    }

    private Result loadDetail(String key, String id) throws Exception {
        boolean firstWasEmpty = false;
        try {
            Result result = SiteApi.detailContent(key, id);
            if (ResourceHealth.detailStatus(result) == ResourceHealth.Status.AVAILABLE) return result;
            firstWasEmpty = result != null && !result.hasMsg()
                    && ResourceHealth.detailStatus(result) == ResourceHealth.Status.INVALID;
            // Confirm a valid-but-empty response once before hiding its card.
        }
        catch (Exception error) {
            if (error instanceof AiDramaIdentity.Refused) throw error;
            if (Thread.currentThread().isInterrupted() || ResourceHealth.failureStatus(error) != ResourceHealth.Status.TRANSIENT) throw error;
        }
        // One fresh attempt stays inside the original total request deadline.
        Thread.sleep(500);
        Result retry = SiteApi.detailContent(key, id);
        if (!firstWasEmpty && retry != null && !retry.hasMsg()
                && ResourceHealth.detailStatus(retry) == ResourceHealth.Status.INVALID)
            throw new java.io.IOException("Unconfirmed empty detail response");
        return retry;
    }

    @Override
    public void playerContent(VodPlayRequest request) {
        loadPlayback(request, TaskType.PLAYBACK, playback);
    }

    @Override
    public void preloadContent(VodPlayRequest request) {
        loadPlayback(request, TaskType.PRELOAD, preload);
    }

    private void loadPlayback(VodPlayRequest request, TaskType type, MutableLiveData<PlaybackResult<VodPlayRequest>> output) {
        int detailToken = detailGeneration;
        int token = type == TaskType.PLAYBACK ? ++playbackGeneration : ++preloadGeneration;
        java.util.function.Consumer<PlaybackResult<VodPlayRequest>> publish = value -> App.post(() -> {
            if (detailToken != detailGeneration) return;
            if (token != (type == TaskType.PLAYBACK ? playbackGeneration : preloadGeneration)) return;
            output.setValue(value);
            if (type == TaskType.PLAYBACK) startFreshDetail();
        });
        // Waiting on the source's own QR/login dialog is the user scanning, not a slow line.
        requestTasks.execute(
                type,
                Constant.TIMEOUT_VOD,
                com.fongmi.android.tv.cloudlogin.LoginWait::pausedMillis,
                () -> new PlaybackResult<>(request, SiteApi.playerContent(request.getKey(), request.getFlag(), request.getId())),
                publish,
                error -> publish.accept(new PlaybackResult<>(request, handleError(error), error)));
    }

    /** The search of one source, as SiteViewModel has it: on the searches' workers, within their time, and only cards that can be opened. */
    @Override
    public void seasonContent(String key, String keyword) {
        // A page made anew is given the last value again: an answer to an earlier question is none to this one.
        seasons.setValue(null);
        int detailToken = detailGeneration;
        Consumer<List<Vod>> publish = items -> App.post(() -> {
            if (detailToken == detailGeneration) seasons.setValue(new VodSeasonResult(key, keyword, items));
        });
        requestTasks.execute(
                TaskType.SEASONS,
                Constant.TIMEOUT_SEARCH,
                SiteApi.searchTask(VodConfig.get().getSite(key), Trans.t2s(keyword), false, "1"),
                value -> publish.accept(filterSearchResult(value).getList()),
                error -> publish.accept(null));
    }

    private Result handleError(Throwable error) {
        error.printStackTrace();
        return error instanceof ExtractException ? Result.error(error.getMessage()) : Result.empty();
    }

    @Override
    protected void onCleared() {
        detailGeneration++;
        clearFreshDetail();
        requestTasks.cancelAll();
        playbackState.reset();
        super.onCleared();
    }

    private enum TaskType {DETAIL, PLAYBACK, PRELOAD, SEASONS}
}
