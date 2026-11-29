package com.fongmi.android.tv.playback.vod;

import com.fongmi.android.tv.bean.Site;

import java.util.List;

public interface VodDataSource {

    /** Runs ready once the configuration has its sites, on the main thread. */
    default void awaitConfig(Runnable ready) {
        ready.run();
    }

    void detailContent(String key, String id);

    /** The source's own detail, never the kept copy: for a title already on screen whose lines stopped working. */
    default void freshDetail(String key, String id) {
        detailContent(key, id);
    }

    void playerContent(VodPlayRequest request);

    void preloadContent(VodPlayRequest request);

    void searchContent(List<Site> sites, String keyword, boolean quick);
}
