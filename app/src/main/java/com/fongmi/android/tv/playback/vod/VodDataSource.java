package com.fongmi.android.tv.playback.vod;

import com.fongmi.android.tv.bean.Site;

import java.util.List;

public interface VodDataSource {

    /** Runs ready once the configuration has its sites, on the main thread. */
    default void awaitConfig(Runnable ready) {
        ready.run();
    }

    /** The address of the configuration in use. Loaded anew it is the same one, with the same sources. */
    default String configUrl() {
        return "";
    }

    /** Its number in the app's database: the last part of the key of a history, of a favourite and of the player's film. */
    default int configId() {
        return 0;
    }

    void detailContent(String key, String id);

    /** The source's own detail, never the kept copy: for a title already on screen whose lines stopped working. */
    default void freshDetail(String key, String id) {
        detailContent(key, id);
    }

    void playerContent(VodPlayRequest request);

    void preloadContent(VodPlayRequest request);

    void searchContent(List<Site> sites, String keyword, boolean quick);

    /** What this one source lists for the keyword, its first page: the seasons of a title. Called off with the next detail. */
    default void seasonContent(String key, String keyword) {
    }
}
