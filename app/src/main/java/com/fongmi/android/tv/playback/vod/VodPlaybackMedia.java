package com.fongmi.android.tv.playback.vod;

import androidx.annotation.Nullable;
import androidx.media3.common.MediaMetadata;

import com.fongmi.android.tv.api.DanmakuApi;
import com.fongmi.android.tv.api.config.VodConfig;
import com.fongmi.android.tv.bean.Danmaku;
import com.fongmi.android.tv.bean.Episode;
import com.fongmi.android.tv.bean.History;
import com.fongmi.android.tv.bean.Result;
import com.fongmi.android.tv.player.media.MediaItemFactory;
import com.fongmi.android.tv.player.media.PlaySpec;
import com.fongmi.android.tv.setting.DanmakuSetting;

import java.util.List;
import java.util.function.Function;

public final class VodPlaybackMedia {

    public static MediaMetadata metadata(History history, Episode episode) {
        String title = history.getVodName();
        String name = episode.getName();
        if (name.equals(title)) name = "";
        return MediaItemFactory.buildMetadata(title, name, history.getVodPic(), name);
    }

    /** The danmaku the app's search finds, for a page's DanmakuSession. */
    public static DanmakuSession.Search danmakuSearch() {
        return new DanmakuSession.Search() {
            @Override
            public boolean ready() {
                return DanmakuApi.hasApi();
            }

            @Override
            public boolean on() {
                return DanmakuSetting.isLoad();
            }

            @Override
            public Runnable start(String word, String episode, Function<List<Danmaku>, Danmaku> found, Runnable failed) {
                return DanmakuApi.find(word, episode, found, failed);
            }
        };
    }

    /** A new address: ask searches this episode even with 自动搜索 off. */
    public static void loadDanmaku(DanmakuSession session, @Nullable PlaySpec spec, Result result, History history, Episode episode, boolean ask) {
        boolean allowed = VodConfig.get().getSite(result.getKey()).getDanmaku() != 0;
        boolean search = allowed && (ask ? DanmakuApi.canSearchOnRequest() : DanmakuApi.canSearch());
        session.load(spec, history.getVodName(), episode.getName(), allowed, search, DanmakuSetting.isSpiderFirst() && !result.getDanmaku().isEmpty());
    }
}
