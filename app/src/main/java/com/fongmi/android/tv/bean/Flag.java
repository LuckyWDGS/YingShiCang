package com.fongmi.android.tv.bean;

import android.os.Parcel;
import android.os.Parcelable;
import android.text.TextUtils;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import com.fongmi.android.tv.App;
import com.fongmi.android.tv.impl.Diffable;
import com.fongmi.android.tv.utils.Util;
import com.github.catvod.utils.Trans;
import com.google.gson.annotations.SerializedName;

import org.simpleframework.xml.Attribute;
import org.simpleframework.xml.Text;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Objects;

public class Flag implements Parcelable, Diffable<Flag> {

    @Attribute(name = "flag", required = false)
    @SerializedName("flag")
    private String flag;
    private String show;

    @Text
    private String urls;

    @SerializedName("episodes")
    private List<Episode> episodes;

    private boolean selected;
    private int position;

    public Flag() {
        this.position = -1;
        this.episodes = new ArrayList<>();
    }

    public Flag(String flag) {
        this.flag = flag;
        this.position = -1;
        this.episodes = new ArrayList<>();
    }

    protected Flag(Parcel in) {
        this.flag = in.readString();
        this.show = in.readString();
        this.urls = in.readString();
        this.episodes = in.createTypedArrayList(Episode.CREATOR);
        this.selected = in.readByte() != 0;
        this.position = in.readInt();
    }

    public static Flag create(String flag) {
        return new Flag(flag).trans();
    }

    public static Flag create(String flag, String url) {
        Flag item = create(flag);
        item.setEpisodes(url);
        return item;
    }

    public String getShow() {
        return TextUtils.isEmpty(show) ? getFlag() : show;
    }

    public String getFlag() {
        return TextUtils.isEmpty(flag) ? "" : flag;
    }

    public void setFlag(String flag) {
        this.flag = flag;
    }

    public String getUrls() {
        return TextUtils.isEmpty(urls) ? "" : urls;
    }

    public List<Episode> getEpisodes() {
        return episodes;
    }

    public void setEpisodes(String url) {
        String[] urls = url.contains("#") ? url.split("#") : new String[]{url};
        for (int i = 0; i < urls.length; i++) {
            String[] split = urls[i].split("\\$", 2);
            String number = String.format(Locale.getDefault(), "%02d", i + 1);
            Episode episode = split.length > 1 ? Episode.create(split[0].isEmpty() ? number : split[0].trim(), split[1]) : Episode.create(number, urls[i]);
            if (!getEpisodes().contains(episode)) getEpisodes().add(episode);
        }
    }

    public boolean isSelected() {
        return selected;
    }

    public void setSelected(Flag item) {
        this.selected = item.equals(this);
        if (selected) item.episodes = episodes;
    }

    private void setSelected(Episode episode) {
        setPosition(getEpisodes().indexOf(episode));
        for (int i = 0; i < getEpisodes().size(); i++) getEpisodes().get(i).setSelected(i == getPosition());
    }

    public int getPosition() {
        return position;
    }

    public void setPosition(int position) {
        this.position = position;
    }

    public void toggle(boolean selected, Episode episode) {
        if (selected) setSelected(episode);
        else getEpisodes().forEach(Episode::deselect);
    }

    public Episode find(String remarks, boolean strict) {
        if (getEpisodes().isEmpty()) return null;
        if (getEpisodes().size() == 1) return getEpisodes().get(0);
        Episode same = same(remarks);
        return same != null ? same : other(strict);
    }

    /** Like find, but a line without that episode offers the one closest to its number (user 2026-11-04). */
    public Episode closest(String remarks, boolean strict) {
        if (getEpisodes().isEmpty()) return null;
        if (getEpisodes().size() == 1) return getEpisodes().get(0);
        Episode same = same(remarks);
        if (same != null) return same;
        Episode near = nearest(remarks);
        return near != null ? near : other(strict);
    }

    // A list can hold several seasons: 第22集 of the season the name states comes before another season's.
    /** This line's own copy of that episode, or null when it has none. */
    public Episode same(String remarks) {
        int number = Util.getNumber(remarks);
        int season = Episode.season(remarks);
        return getEpisodes().stream()
                .map(episode -> {
                    int score = episode.getScore(remarks, number);
                    return new Episode.Rule(episode, score > 0 && season != -1 && Episode.season(episode.getName()) == season ? score + 1 : score);
                })
                .filter(Episode.Rule::find).max(Comparator.comparingInt(Episode.Rule::score)).map(Episode.Rule::episode).orElse(null);
    }

    /**
     * True only when this line clearly has no such episode: the name states a number, the line numbers
     * its episodes, and none matches it. A line naming episodes some other way may still have it.
     */
    public boolean lacks(String remarks) {
        if (remarks == null || remarks.isEmpty() || getEpisodes().size() <= 1) return false;
        if (same(remarks) != null) return false;
        if (Util.getNumber(remarks) <= 0) return false;
        return getEpisodes().stream().anyMatch(episode -> episode.getNumber() > 0);
    }

    private Episode nearest(String remarks) {
        int number = Util.getNumber(remarks);
        if (number < 0) return null;
        int season = Episode.season(remarks);
        List<Episode> numbered = getEpisodes().stream().filter(episode -> episode.getNumber() > 0).toList();
        List<Episode> sameSeason = numbered.stream().filter(episode -> Episode.season(episode.getName()) == season).toList();
        return (season != -1 && !sameSeason.isEmpty() ? sameSeason : numbered).stream()
                .min(Comparator.<Episode>comparingInt(episode -> Math.abs(episode.getNumber() - number)).thenComparingInt(Episode::getNumber)).orElse(null);
    }

    private Episode other(boolean strict) {
        return isPositionValid() ? getEpisodes().get(getPosition()) : strict ? null : getEpisodes().get(0);
    }

    private boolean isPositionValid() {
        return getPosition() >= 0 && getPosition() < getEpisodes().size();
    }

    /**
     * The source's own list takes the place of the one from the kept copy of the detail. An episode of the
     * same name keeps its place in memory and its state and takes the fresh address. Adding whatever was
     * "new" by name and address doubled the list when a drive source gave new addresses (20 episodes became
     * 40 on a TV, 2026-11-28), and the episode asked again after a failure was still the kept one.
     */
    public void refreshEpisodes(List<Episode> fresh, boolean rev) {
        if (fresh.isEmpty()) return;
        Episode playing = position >= 0 && position < getEpisodes().size() ? getEpisodes().get(position) : null;
        java.util.Map<String, java.util.ArrayDeque<Episode>> kept = new java.util.HashMap<>();
        // In the source's order (the list in hand is reversed under 倒序), so the n-th of a name meets the n-th.
        List<Episode> inOrder = new ArrayList<>(getEpisodes());
        if (rev) java.util.Collections.reverse(inOrder);
        for (Episode item : inOrder) kept.computeIfAbsent(item.getName(), name -> new java.util.ArrayDeque<>()).add(item);
        List<Episode> merged = new ArrayList<>(fresh.size() + 1);
        boolean held = false;
        for (Episode item : fresh) {
            java.util.ArrayDeque<Episode> same = kept.get(item.getName());
            Episode old = same == null ? null : same.poll();
            if (old != null) old.refreshUrl(item.getUrl());
            if (old != null && old == playing) held = true;
            merged.add(old != null ? old : item);
        }
        if (rev) java.util.Collections.reverse(merged);
        // The episode in hand is no longer in the source's list: it stays where it was, so what plays holds.
        if (playing != null && !held) merged.add(Math.min(position, merged.size()), playing);
        getEpisodes().clear();
        getEpisodes().addAll(merged);
        if (playing == null) return;
        for (int i = 0; i < merged.size(); i++) if (merged.get(i) == playing) position = i;
    }

    public void mergeEpisodes(List<Episode> items, boolean rev) {
        for (Episode item : items) {
            if (getEpisodes().contains(item)) continue;
            if (rev) {
                getEpisodes().add(0, item);
                // The episode in hand moved down a place: a retry asked for the one after it (2026-12-23, found in review).
                if (position >= 0) position++;
            } else getEpisodes().add(item);
        }
    }

    public Flag trans() {
        if (Trans.pass()) return this;
        this.show = Trans.s2t(flag);
        return this;
    }

    @Override
    public boolean equals(@Nullable Object obj) {
        if (this == obj) return true;
        if (!(obj instanceof Flag it)) return false;
        return Objects.equals(getFlag(), it.getFlag());
    }

    @Override
    public int hashCode() {
        return Objects.hash(getFlag());
    }

    @NonNull
    @Override
    public String toString() {
        return App.gson().toJson(this);
    }

    @Override
    public int describeContents() {
        return 0;
    }

    @Override
    public void writeToParcel(Parcel dest, int flags) {
        dest.writeString(this.flag);
        dest.writeString(this.show);
        dest.writeString(this.urls);
        dest.writeTypedList(this.episodes);
        dest.writeByte(this.selected ? (byte) 1 : (byte) 0);
        dest.writeInt(this.position);
    }

    @Override
    public boolean isSameItem(Flag other) {
        return equals(other);
    }

    @Override
    public boolean isSameContent(Flag other) {
        return equals(other);
    }

    public static final Creator<Flag> CREATOR = new Creator<>() {
        @Override
        public Flag createFromParcel(Parcel source) {
            return new Flag(source);
        }

        @Override
        public Flag[] newArray(int size) {
            return new Flag[size];
        }
    };
}
