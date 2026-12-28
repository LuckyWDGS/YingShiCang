package com.fongmi.android.tv.bean;

import android.text.TextUtils;
import android.view.View;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.media3.common.C;
import androidx.room.Entity;
import androidx.room.PrimaryKey;

import com.fongmi.android.tv.App;
import com.fongmi.android.tv.Constant;
import com.fongmi.android.tv.R;
import com.fongmi.android.tv.api.SiteApi;
import com.fongmi.android.tv.api.config.VodConfig;
import com.fongmi.android.tv.db.AppDatabase;
import com.fongmi.android.tv.discovery.AiDramaRunner;
import com.fongmi.android.tv.event.RefreshEvent;
import com.fongmi.android.tv.impl.Diffable;
import com.fongmi.android.tv.utils.Task;
import com.google.gson.annotations.SerializedName;
import com.google.gson.reflect.TypeToken;

import java.lang.reflect.Type;
import java.util.Collections;
import java.util.List;
import java.util.Objects;
import java.util.concurrent.TimeUnit;

@Entity
public class History implements Diffable<History> {

    @NonNull
    @PrimaryKey
    @SerializedName("key")
    private String key;
    @SerializedName("vodPic")
    private String vodPic;
    @SerializedName("vodName")
    private String vodName;
    @SerializedName("vodFlag")
    private String vodFlag;
    @SerializedName("vodRemarks")
    private String vodRemarks;
    @SerializedName("episodeUrl")
    private String episodeUrl;
    @SerializedName("revSort")
    private boolean revSort;
    @SerializedName("revPlay")
    private boolean revPlay;
    @SerializedName("createTime")
    private long createTime;
    @SerializedName("opening")
    private long opening;
    @SerializedName("ending")
    private long ending;
    @SerializedName("skipFlag")
    private String skipFlag;
    @SerializedName("position")
    private long position;
    @SerializedName("duration")
    private long duration;
    @SerializedName("speed")
    private float speed;
    @SerializedName("scale")
    private int scale;
    @SerializedName("cid")
    private int cid;

    // Added to the time a row was last watched, which puts it aside: no list finds it. A 短剧 watched on on another source is
    // kept that way, where any other title's row is deleted. It tells that another title of its name is another title, and
    // comes back with its card once there is one.
    private static final long ASIDE = Long.MIN_VALUE;

    // The row the place in hand was brought from, by its key, until this source has played and is saved: then that one goes.
    private transient String from;
    private transient long saveTime;

    public History() {
        this.speed = 1;
        this.scale = -1;
        this.ending = C.TIME_UNSET;
        this.opening = C.TIME_UNSET;
        this.position = C.TIME_UNSET;
        this.duration = C.TIME_UNSET;
    }

    public static History objectFrom(String str) {
        return App.gson().fromJson(str, History.class);
    }

    public static List<History> arrayFrom(String str) {
        Type listType = TypeToken.getParameterized(List.class, History.class).getType();
        List<History> items = App.gson().fromJson(str, listType);
        return items == null ? Collections.emptyList() : items;
    }

    /** Of the other configurations, watched since then: the rows whose title has this name in it, no more is read of a long history. */
    public static List<History> elsewhere(int cid, String name, long since) {
        return AppDatabase.get().getHistoryDao().findElsewhere(cid, name.trim(), since);
    }

    /** Of every configuration, none left out. */
    public static List<History> all() {
        return AppDatabase.get().getHistoryDao().findAll();
    }

    public static List<History> get() {
        return get(VodConfig.getCid());
    }

    public static List<History> get(int cid) {
        return AppDatabase.get().getHistoryDao().find(cid, System.currentTimeMillis() - Constant.HISTORY_TIME);
    }

    public static History find(String key) {
        return find(VodConfig.getCid(), key);
    }

    /** Not one that is put aside: its title goes on where the other source was left, unless there are two of its name. */
    public static History find(int cid, String key) {
        History row = AppDatabase.get().getHistoryDao().find(cid, key);
        if (row == null || !row.isAside()) return row;
        return !row.isMark() && isShared(cid, key, findByName(cid, row.getVodName())) ? row.back() : null;
    }

    public static List<History> findByName(String name) {
        return findByName(VodConfig.getCid(), name);
    }

    /** The rows of this title, the one watched last first. */
    public static List<History> findByName(int cid, String name) {
        try {
            return AppDatabase.get().getHistoryDao().findByName(cid, name);
        } catch (Exception e) {
            return Collections.emptyList();
        }
    }

    /**
     * Whether the source is 短剧漫剧. One that is not there to tell may be (its configuration is another one or is being
     * loaded, or it was taken out): that costs a card too many, the other way two titles become one for good.
     */
    public static boolean isDrama(int cid, String key) {
        Site site = cid == VodConfig.getCid() ? VodConfig.get().getSite(key) : new Site();
        return site.isEmpty() ? !SiteApi.PUSH.equals(key) : AiDramaRunner.supportedApi(site.getApi());
    }

    private static boolean isShared(int cid, String key, List<History> rows) {
        return SameName.isShared(key, rows.stream().map(History::getKey).toList(), site -> isDrama(cid, site));
    }

    /** The rows a title can go on from, the last watched first: those of its name, or its own alone when two 短剧 have the name. */
    public static List<History> related(int cid, String key, String name) {
        List<History> rows = findByName(cid, name);
        boolean shared = isShared(cid, key, rows);
        return rows.stream().filter(row -> !row.isAside() && (!shared || row.getKey().equals(key))).toList();
    }

    /** This 短剧 exists, of which nothing else is known: left for another source before it had played, or its card deleted. */
    public static void mark(int cid, String key, String name) {
        if (name == null || name.isEmpty()) return;
        History row = new History();
        row.setKey(key);
        row.setCid(cid);
        row.setVodName(name);
        // For 3.8.1, given this row by a backup: without a line it ended there, without an episode it played nothing.
        row.setVodFlag("");
        row.setVodRemarks("1");
        row.setCreateTime(ASIDE);
        if (isDrama(cid, row.getSiteKey())) AppDatabase.get().getHistoryDao().insert(row);
    }

    /** A second 短剧 of the name is known by now: the first one's row, put aside, gets its card back. */
    public static void bringBack(int cid, String key, String name) {
        List<History> rows = findByName(cid, name);
        if (isShared(cid, key, rows)) rows.stream().filter(row -> row.isAside() && !row.isMark()).forEach(row -> row.back().save());
    }

    /**
     * What a title that has nothing to play is left with for another source, when two 短剧 have its name: its own place, or a
     * blank one when it is new here, as whatever was watched there was the other one. Null: that source's own, if any.
     */
    public static History leftWith(int cid, String key, String name) {
        List<History> rows = findByName(cid, name);
        if (!isShared(cid, key, rows)) return null;
        History own = find(cid, key);
        if (own != null || !isDrama(cid, key.split(AppDatabase.SYMBOL)[0]) || rows.stream().anyMatch(row -> row.getKey().equals(key))) return own;
        History blank = new History();
        blank.setKey(key);
        blank.setVodFlag("");
        return blank;
    }

    public static void delete(int cid) {
        AppDatabase.get().getHistoryDao().delete(cid);
    }

    public static void clear(int cid) {
        Task.executeSerial(() -> {
            delete(cid);
            // A page drawn anew in between still found them.
            RefreshEvent.history();
        });
    }

    /** cid: the configuration the records belong to, not whichever is in use by the time each one is written. */
    public static void sync(int cid, List<History> targets) {
        // All of them first: the row of another source, being the newest, had both 短剧 of the name turned away.
        targets.forEach(target -> mark(cid, target.cid(cid).getKey(), target.getVodName()));
        targets.forEach(target -> {
            List<History> items = target.takeable();
            long latestTime = items.stream().mapToLong(History::getCreateTime).max().orElse(ASIDE);
            if (items.isEmpty() || target.getCreateTime() > latestTime) target.mergeFrom(items, true).save();
        });
    }

    @NonNull
    public String getKey() {
        return key;
    }

    public void setKey(@NonNull String key) {
        this.key = key;
    }

    public String getVodPic() {
        return vodPic;
    }

    public void setVodPic(String vodPic) {
        this.vodPic = vodPic;
    }

    public String getVodName() {
        return vodName;
    }

    public void setVodName(String vodName) {
        this.vodName = vodName;
    }

    /** "" for none: a row taken over from another device can be without a line, and opening its title would end the app. */
    public String getVodFlag() {
        return vodFlag == null ? "" : vodFlag;
    }

    public void setVodFlag(String vodFlag) {
        this.vodFlag = vodFlag;
    }

    public String getVodRemarks() {
        return vodRemarks == null ? "" : vodRemarks;
    }

    public void setVodRemarks(String vodRemarks) {
        this.vodRemarks = vodRemarks;
    }

    public String getEpisodeUrl() {
        return episodeUrl == null ? "" : episodeUrl;
    }

    public void setEpisodeUrl(String episodeUrl) {
        this.episodeUrl = episodeUrl;
    }

    public boolean isRevSort() {
        return revSort;
    }

    public void setRevSort(boolean revSort) {
        this.revSort = revSort;
    }

    public boolean isRevPlay() {
        return revPlay;
    }

    public void setRevPlay(boolean revPlay) {
        this.revPlay = revPlay;
    }

    public long getCreateTime() {
        return createTime;
    }

    public void setCreateTime(long createTime) {
        this.createTime = createTime;
    }

    public void markSaveScheduled() {
        saveTime = System.currentTimeMillis();
    }

    public long getOpening() {
        return opening;
    }

    public void setOpening(long opening) {
        this.opening = opening;
    }

    public long getEnding() {
        return ending;
    }

    public void setEnding(long ending) {
        this.ending = ending;
    }

    /** The line (flag) the stored opening/ending were set on. */
    public String getSkipFlag() {
        return skipFlag;
    }

    public void setSkipFlag(String skipFlag) {
        this.skipFlag = skipFlag;
    }

    /**
     * 片头/片尾 differ between sources and between lines of one source, so they apply only on the line they
     * were set on (this record is already one source). Rows without a line (older backups) apply as before.
     */
    public boolean isSkipLine() {
        return skipFlag == null || skipFlag.isEmpty() || skipFlag.equals(getVodFlag());
    }

    public long getLineOpening() {
        return isSkipLine() ? opening : C.TIME_UNSET;
    }

    public long getLineEnding() {
        return isSkipLine() ? ending : C.TIME_UNSET;
    }

    /** Sets both times for the playing line; another line's times are replaced. */
    public void setLineSkip(long opening, long ending) {
        this.opening = opening;
        this.ending = ending;
        this.skipFlag = getVodFlag();
    }

    public long getPosition() {
        return position;
    }

    public void setPosition(long position) {
        this.position = position;
    }

    public long getDuration() {
        return duration;
    }

    public void setDuration(long duration) {
        this.duration = duration;
    }

    public float getSpeed() {
        return speed;
    }

    public void setSpeed(float speed) {
        this.speed = speed;
    }

    public int getScale() {
        return scale;
    }

    public void setScale(int scale) {
        this.scale = scale;
    }

    public int getCid() {
        return cid;
    }

    public void setCid(int cid) {
        this.cid = cid;
    }

    public History cid(int cid) {
        setKey(getSiteKey().concat(AppDatabase.SYMBOL).concat(getVodId()).concat(AppDatabase.SYMBOL) + cid);
        setCid(cid);
        return this;
    }

    public String getSiteName() {
        return VodConfig.get().getSite(getSiteKey()).getName();
    }

    public String getSiteKey() {
        return getKey().split(AppDatabase.SYMBOL)[0];
    }

    public String getVodId() {
        return getKey().split(AppDatabase.SYMBOL)[1];
    }

    public Flag getFlag() {
        return Flag.create(getVodFlag());
    }

    public Episode getEpisode() {
        return Episode.create(getVodRemarks(), getEpisodeUrl());
    }

    public int getSiteVisible() {
        return TextUtils.isEmpty(getSiteName()) ? View.GONE : View.VISIBLE;
    }

    public int getRevPlayText() {
        return isRevPlay() ? R.string.play_backward : R.string.play_forward;
    }

    public int getRevPlayHint() {
        return isRevPlay() ? R.string.play_backward_hint : R.string.play_forward_hint;
    }

    private boolean shouldMerge(History item, boolean force) {
        if (!force && getKey().equals(item.getKey())) return false;
        if (getDuration() <= 0 || item.getDuration() <= 0) return false;
        return Math.abs(getDuration() - item.getDuration()) <= TimeUnit.MINUTES.toMillis(10);
    }

    /** Skip times carry over only within one source and line; another source cuts its files differently. */
    private void copyTo(History item) {
        if (getSkipFlag() == null || getSkipFlag().isEmpty() || !getSiteKey().equals(item.getSiteKey())) return;
        if (getOpening() == C.TIME_UNSET && getEnding() == C.TIME_UNSET) return;
        item.setOpening(getOpening());
        item.setEnding(getEnding());
        item.setSkipFlag(getSkipFlag());
    }

    public boolean canSave() {
        return getPosition() >= 0 && getDuration() > 0;
    }

    public boolean canScheduleSave() {
        return System.currentTimeMillis() - saveTime > TimeUnit.SECONDS.toMillis(5);
    }

    public History copy() {
        History item = new History();
        item.key = key;
        item.vodPic = vodPic;
        item.vodName = vodName;
        item.vodFlag = vodFlag;
        item.vodRemarks = vodRemarks;
        item.episodeUrl = episodeUrl;
        item.revSort = revSort;
        item.revPlay = revPlay;
        item.createTime = createTime;
        item.opening = opening;
        item.ending = ending;
        item.skipFlag = skipFlag;
        item.position = position;
        item.duration = duration;
        item.speed = speed;
        item.scale = scale;
        item.cid = cid;
        item.from = from;
        return item;
    }

    // Among the rows of its own configuration: with those of the one in use, a film left after a phone had put another
    // configuration in place deleted that one's history of the title (2026-12-23, found in review).
    public History merge() {
        return mergeFrom(takeable(), false);
    }

    // What a row about to be written can take in: the others of its name. With two 短剧 of the name that is only another
    // source's the place was brought from, and those put aside while there was one get their cards back.
    private List<History> takeable() {
        bringBack(getCid(), getKey(), getVodName());
        List<History> rows = findByName(getCid(), getVodName());
        if (!isShared(getCid(), getKey(), rows)) return rows.stream().filter(row -> !row.isAside()).toList();
        return rows.stream().filter(row -> !row.isAside() && (row.getKey().equals(getKey()) || isFrom(row) && !isDrama(getCid(), row.getSiteKey()))).toList();
    }

    public boolean isAside() {
        return createTime < ASIDE / 2;
    }

    private boolean isMark() {
        return createTime == ASIDE;
    }

    /** Its place was brought from another source, and it has not played yet: no row has it. */
    public boolean isCarried() {
        return from != null && createTime == 0;
    }

    /** The place is that of the row of this key, and becomes this one's when it plays (VodHistoryPolicy.save). */
    public void carriedFrom(String key) {
        from = key;
        createTime = 0;
    }

    /** Where the place in hand can be read: here, or where it was brought from. */
    public String placeKey() {
        return isCarried() ? from : getKey();
    }

    /** The row its place was brought from is still there: the first save of it as watched here takes that one in. */
    public boolean isArriving() {
        return from != null;
    }

    public void arrived() {
        from = null;
    }

    private boolean isFrom(History row) {
        return row.getKey().equals(from) && !row.getKey().equals(getKey());
    }

    private History back() {
        createTime -= ASIDE;
        return this;
    }

    /** Its title goes on in the row of another source. */
    private void giveWay() {
        if (!isDrama(getCid(), getSiteKey())) delete();
        else if (!isAside()) {
            createTime += ASIDE;
            save();
        }
    }

    private History mergeFrom(List<History> items, boolean force) {
        // The source left has its files cut otherwise: found by their length alone, a title had two cards after a change
        // from one of 90 minutes to one of 115.
        List<History> matches = items.stream().filter(item -> isFrom(item) || item.shouldMerge(this, force)).toList();
        if (matches.isEmpty()) return this;
        matches.get(0).copyTo(this);
        matches.forEach(History::giveWay);
        return this;
    }

    /** The title has another id from now on. Its row goes over as it is: this one may have come along and never play. */
    public void replace(String key) {
        History row = AppDatabase.get().getHistoryDao().find(getCid(), getKey());
        History there = AppDatabase.get().getHistoryDao().find(getCid(), key);
        delete();
        setKey(key);
        if (row == null || there != null && !there.isMark()) return;
        row.setKey(key);
        row.save();
    }

    public History save() {
        saveTime = System.currentTimeMillis();
        AppDatabase.get().getHistoryDao().insertOrUpdate(this);
        return this;
    }

    public History delete() {
        AppDatabase.get().getHistoryDao().delete(getCid(), getKey());
        AppDatabase.get().getTrackDao().delete(getKey());
        return this;
    }

    /** Its card is deleted. That a 短剧 of the name was watched stays known until the last card of the name goes: another's is its. */
    public History forget() {
        List<History> rows = findByName(getCid(), getVodName());
        delete();
        if (rows.stream().allMatch(row -> row.isAside() || row.equals(this))) rows.stream().filter(History::isAside).forEach(History::delete);
        else mark(getCid(), getKey(), getVodName());
        return this;
    }

    public void findEpisode(List<Flag> flags) {
        if (flags.isEmpty()) return;
        setVodFlag(flags.get(0).getFlag());
        if (!flags.get(0).getEpisodes().isEmpty()) setVodRemarks(flags.get(0).getEpisodes().get(0).getName());
        for (History item : related(getCid(), getKey(), getVodName())) {
            if (getPosition() >= 0) break;
            for (Flag flag : flags) {
                Episode episode = flag.find(item.getVodRemarks(), true);
                if (episode == null) continue;
                item.copyTo(this);
                setVodFlag(flag.getFlag());
                setPosition(item.getPosition());
                setEpisodeUrl(episode.getUrl());
                setVodRemarks(episode.getName());
                break;
            }
        }
    }

    @Override
    public boolean equals(@Nullable Object obj) {
        if (this == obj) return true;
        if (!(obj instanceof History it)) return false;
        return Objects.equals(getKey(), it.getKey());
    }

    @Override
    public int hashCode() {
        return Objects.hash(getKey());
    }

    @NonNull
    @Override
    public String toString() {
        return App.gson().toJson(this);
    }

    @Override
    public boolean isSameItem(History other) {
        return equals(other);
    }

    @Override
    public boolean isSameContent(History other) {
        return Objects.equals(getVodName(), other.getVodName()) && Objects.equals(getVodPic(), other.getVodPic()) && getCreateTime() == other.getCreateTime();
    }
}
