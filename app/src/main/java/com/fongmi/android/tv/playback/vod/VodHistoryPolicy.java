package com.fongmi.android.tv.playback.vod;

import android.text.TextUtils;

import androidx.media3.common.C;

import com.fongmi.android.tv.Constant;
import com.fongmi.android.tv.bean.Episode;
import com.fongmi.android.tv.bean.Flag;
import com.fongmi.android.tv.bean.History;
import com.fongmi.android.tv.bean.SameName;
import com.fongmi.android.tv.bean.Vod;
import com.fongmi.android.tv.db.AppDatabase;
import com.fongmi.android.tv.event.RefreshEvent;
import com.fongmi.android.tv.setting.Setting;
import com.fongmi.android.tv.utils.Task;

import java.util.List;

public class VodHistoryPolicy {

    // The line to keep as the saved one while playback only passes through another for an episode
    // (VodPlaybackController.homeLine): the title opens on it again, from the history too.
    private String savedLine;

    public void setSavedLine(String line) {
        savedLine = line;
    }

    public String getSavedLine() {
        return savedLine;
    }

    /** What is written for this history: the record as it is, on the line that is to stay the saved one. */
    History forSave(History copy) {
        if (savedLine != null && !savedLine.isEmpty()) copy.setVodFlag(savedLine);
        return copy;
    }

    public History findOrCreate(String key, int cid, String mark, Vod item) {
        History history = History.find(cid, key);
        history = history == null ? create(key, cid, item) : history;
        if (!TextUtils.isEmpty(mark)) history.setVodRemarks(mark);
        history.setVodName(item.getName());
        return history;
    }

    /** The title goes on under another id of its source; watched privately it leaves the record of the time before as it is. */
    public void replaceKey(History history, String key) {
        if (Setting.isIncognito()) history.setKey(key);
        else history.replace(key);
    }

    /** The episode a title is opened for: the one asked for, its row's, or without a row here the one last watched on another source. */
    public String wanted(String key, int cid, String mark, String name) {
        if (!TextUtils.isEmpty(mark)) return mark;
        History history = History.find(cid, key);
        if (history == null) history = History.related(cid, key, name).stream().findFirst().orElse(null);
        return history == null ? "" : history.getVodRemarks();
    }

    /** Where a title without a row of its own was left under another configuration, or null. */
    Elsewhere.Place elsewhere(String key, int cid, String name, List<Flag> lines, Flag first) {
        try {
            // Known here from another source: what was watched there is this configuration's own.
            if (!History.related(cid, key, name).isEmpty()) return null;
            boolean drama = isDrama(cid, key.split(AppDatabase.SYMBOL)[0]);
            long since = System.currentTimeMillis() - Constant.HISTORY_TIME;
            return Elsewhere.find(key, cid, name, drama, lines, first, History.elsewhere(cid, name, since), since);
        } catch (Exception e) {
            return null;
        }
    }

    /** The title was watched to its end before (VodSeasons). */
    public boolean isWatched(String key, int cid, Vod item) {
        return VodSeasons.isWatched(History.find(cid, key), item.getFlags());
    }

    /** A title that was watched to its end starts again. */
    public void startOver(History history, Vod item) {
        for (Flag flag : item.getFlags()) {
            if (!flag.getFlag().equals(history.getVodFlag()) || flag.getEpisodes().isEmpty()) continue;
            history.setVodRemarks(flag.getEpisodes().get(0).getName());
            history.setEpisodeUrl(flag.getEpisodes().get(0).getUrl());
            history.setPosition(C.TIME_UNSET);
            history.setDuration(C.TIME_UNSET);
            return;
        }
    }

    /** Whether the source is 短剧漫剧, where a name stands for as many titles as it has ids. */
    public boolean isDrama(int cid, String site) {
        return History.isDrama(cid, site);
    }

    /** The 短剧 a title opened by its card goes on with (SameName.dramasOf). */
    public List<String> dramasOf(String key, int cid, String name) {
        return SameName.dramasOf(key, History.findByName(cid, name).stream().map(History::getKey).toList(), site -> isDrama(cid, site));
    }

    /** A 短剧 is left for another source. Without a row of its own that one's history would pass for the other of its name. */
    public void mark(String key, int cid, String name) {
        if (Setting.isIncognito()) return;
        // At once: the other one's kept copy can open in the same moment. What that one brings back has time.
        History.mark(cid, key, name);
        Task.executeSerial(() -> History.bringBack(cid, key, name));
    }

    /** The place a title is left at that had nothing to open; null: the next source finds it by the name. */
    public History leftWith(String key, int cid, String name) {
        return History.leftWith(cid, key, name);
    }

    private History create(String key, int cid, Vod item) {
        History history = new History();
        history.setKey(key);
        history.setCid(cid);
        history.setVodName(item.getName());
        history.findEpisode(item.getFlags());
        return history;
    }

    public void save(History history) {
        save(history, false);
    }

    public void save(History history, boolean exit) {
        if (history == null || !history.canSave() || Setting.isIncognito()) return;
        History copy = copyForSave(history);
        // Not a place only brought along to a source that has not played: it took the title's card away with it, and
        // showed none itself, or this one's of an earlier time (2026-12-27, found in review).
        boolean played = copy.getCreateTime() > 0;
        if (played) history.arrived();
        Task.executeSerial(() -> {
            if (played) copy.merge().save();
            if (exit) RefreshEvent.history();
        });
    }

    public void saveProgress(History history, boolean exit, long time, long position, long duration) {
        applyProgress(history, time, position, duration);
        save(history, exit);
    }

    public void saveVisit(History history, boolean exit, long time) {
        if (history == null || Setting.isIncognito()) return;
        history.setCreateTime(time);
        history.setPosition(C.TIME_UNSET);
        history.setDuration(C.TIME_UNSET);
        History copy = copyForSave(history);
        Task.executeSerial(() -> {
            copy.save();
            if (exit) RefreshEvent.history();
        });
    }

    public void saveCurrent(History history) {
        // Never played, it is no history yet: it was written over the row a 短剧 had been put aside with.
        if (history == null || history.getCreateTime() <= 0 || Setting.isIncognito()) return;
        History copy = copyForSave(history);
        Task.executeSerial(copy::save);
    }

    public void updateEpisode(History history, Flag flag, Episode episode) {
        if (history == null || flag == null || episode == null) return;
        boolean match = episode.matchesName(history.getEpisode());
        if (!match) history.setPosition(C.TIME_UNSET);
        if (!match) history.setDuration(C.TIME_UNSET);
        history.setVodFlag(flag.getFlag());
        history.setVodRemarks(episode.getName());
        history.setEpisodeUrl(episode.getUrl());
    }

    public void updateProgress(History history, long time, long position, long duration) {
        applyProgress(history, time, position, duration);
        if (history == null || !history.canSave()) return;
        // At once and not when the title is left: the process can end before that, with both sources' cards there.
        if (history.isArriving()) save(history);
        else if (history.canScheduleSave()) saveCurrent(history);
    }

    private void applyProgress(History history, long time, long position, long duration) {
        if (history == null || position < 0 || duration <= 0) return;
        history.setCreateTime(time);
        history.setPosition(position);
        history.setDuration(duration);
    }

    private History copyForSave(History history) {
        history.markSaveScheduled();
        return forSave(history.copy());
    }

    public long startPositionMs(History history) {
        if (history == null) return C.TIME_UNSET;
        return VodSkipPolicy.startPosition(history.getPosition(), history.getLineOpening(), history.getLineEnding(), history.getDuration());
    }
}
