package com.fongmi.android.tv.player.media;

import android.net.Uri;

import androidx.annotation.Nullable;
import androidx.media3.common.C;
import androidx.media3.common.MediaMetadata;

import com.fongmi.android.tv.bean.Danmaku;
import com.fongmi.android.tv.bean.Drm;
import com.fongmi.android.tv.bean.Result;
import com.fongmi.android.tv.bean.Sub;
import com.fongmi.android.tv.setting.Setting;
import com.fongmi.android.tv.utils.UrlUtil;
import com.google.common.net.HttpHeaders;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

public class PlaySpec {

    private Map<String, String> headers;
    // What the source, a plugin, the app's search and the user came up with.
    private final List<Danmaku> danmakus;
    // The automatic choice, and the user's (#103; null when switched off by hand), which goes before it whatever
    // arrives meanwhile. Apart, so that going back to automatic does not end on the user's again.
    private Danmaku automatic;
    private Danmaku picked;
    private boolean byHand;
    // Danmaku of this play that came back empty or could not be loaded.
    private final Set<String> emptyDanmakus = new HashSet<>();
    private MediaMetadata metadata;
    private List<Sub> subs;
    private String format;
    private String key;
    private String url;
    private Drm drm;
    // Read by the player's loading threads.
    private volatile boolean refusalFinal;

    private PlaySpec(String key, String url, Map<String, String> headers, String format, Drm drm, List<Sub> subs, List<Danmaku> danmakus, MediaMetadata metadata) {
        this.key = key;
        this.url = url;
        this.drm = drm;
        this.subs = subs;
        this.format = format;
        this.headers = headers;
        this.danmakus = danmakus == null ? new ArrayList<>() : new ArrayList<>(danmakus);
        this.automatic = this.danmakus.isEmpty() ? null : this.danmakus.get(0);
        this.metadata = metadata;
        markDanmaku();
    }

    public static PlaySpec from(String key, String url, Map<String, String> headers, MediaMetadata metadata) {
        return new PlaySpec(key, url, headers, null, null, null, null, metadata);
    }

    public static PlaySpec from(Result result, String key, MediaMetadata metadata) {
        return new PlaySpec(key, result.getRealUrl(), result.getHeader(), result.getFormat(), result.getDrm(), result.getSubs(), result.getDanmaku(), metadata);
    }

    public static PlaySpec fromParse(Result result, String key, MediaMetadata metadata) {
        return new PlaySpec(key, null, null, result.getFormat(), result.getDrm(), result.getSubs(), result.getDanmaku(), metadata);
    }

    public String getKey() {
        return key;
    }

    public void setKey(String key) {
        this.key = key;
    }

    public String getUrl() {
        return url;
    }

    public void setUrl(String url) {
        this.url = url;
    }

    public Uri getUri() {
        return UrlUtil.uri(url);
    }

    public Map<String, String> getHeaders() {
        return headers;
    }

    public void setHeaders(Map<String, String> headers) {
        this.headers = headers;
    }

    public String getFormat() {
        return format;
    }

    public void setFormat(String format) {
        this.format = format;
    }

    /**
     * Whether a server's refusal of the address is taken at its first word (RefusedAddressPolicy): the page asks its source
     * for another one then. Off unless the page says so, and over once the film has been ready.
     */
    public boolean isRefusalFinal() {
        return refusalFinal;
    }

    public PlaySpec setRefusalFinal(boolean refusalFinal) {
        this.refusalFinal = refusalFinal;
        return this;
    }

    public Drm getDrm() {
        return drm;
    }

    public List<Sub> getSubs() {
        return subs;
    }

    public List<Danmaku> getDanmakus() {
        return Collections.unmodifiableList(danmakus);
    }

    /** Those of one origin: the source's own, or pushed by a plugin. */
    public List<Danmaku> getDanmakus(String origin) {
        List<Danmaku> items = new ArrayList<>();
        for (Danmaku item : danmakus) if (origin.equals(item.getOrigin())) items.add(item);
        return items;
    }

    @Nullable
    public Danmaku getSelectedDanmaku() {
        return byHand ? picked : automatic;
    }

    public boolean isDanmakuByHand() {
        return byHand;
    }

    public MediaMetadata getMetadata() {
        return metadata;
    }

    public void setMetadata(MediaMetadata metadata) {
        this.metadata = metadata;
    }

    /** The same film or episode, at another address or the same: a retry, another quality. */
    public boolean isSameEpisode(@Nullable PlaySpec other) {
        if (this == other) return true;
        if (other == null || metadata == null || other.metadata == null || !Objects.equals(key, other.key)) return false;
        return Objects.toString(metadata.title, "").equals(Objects.toString(other.metadata.title, "")) && Objects.toString(metadata.artist, "").equals(Objects.toString(other.metadata.artist, ""));
    }

    public PlaySpec checkUa() {
        if (headers == null) headers = new HashMap<>();
        if (headers.keySet().stream().noneMatch(HttpHeaders.USER_AGENT::equalsIgnoreCase)) headers.put(HttpHeaders.USER_AGENT, Setting.getUa().isEmpty() ? MediaItemFactory.getDefaultUserAgent() : Setting.getUa());
        return this;
    }

    public void setSub(Sub sub) {
        if (subs == null) subs = new ArrayList<>();
        if (sub == null) return;
        subs.remove(sub);
        clearForcedSubtitles();
        subs.add(0, sub);
    }

    private void clearForcedSubtitles() {
        for (Sub sub : subs) if (sub.isForced()) sub.setFlag(C.SELECTION_FLAG_AUTOSELECT);
    }

    /** The automatic choice. One picked by hand stays on screen. True as in pickDanmaku. */
    public boolean selectDanmaku(Danmaku item) {
        if (item == null || item.isEmpty()) return false;
        int index = danmakus.indexOf(item);
        if (index < 0) danmakus.add(index = 0, item);
        automatic = danmakus.get(index);
        markDanmaku();
        return emptyDanmakus.remove(item.getUrl());
    }

    /** By hand. True when it had been found empty or failed before: it is to be loaded anew, not taken as loaded. */
    public boolean pickDanmaku(Danmaku item) {
        if (item == null || item.isEmpty()) return false;
        byHand = true;
        picked = listed(item);
        markDanmaku();
        return emptyDanmakus.remove(item.getUrl());
    }

    /**
     * Back to automatic, begun anew: what failed gets another chance, and what the search had found is left out, to be
     * searched for again. True as in pickDanmaku.
     */
    public boolean resetDanmaku() {
        byHand = false;
        picked = null;
        danmakus.removeIf(item -> Danmaku.API.equals(item.getOrigin()));
        if (!danmakus.contains(automatic)) automatic = danmakus.isEmpty() ? null : danmakus.get(0);
        markDanmaku();
        boolean anew = automatic != null && emptyDanmakus.contains(automatic.getUrl());
        emptyDanmakus.clear();
        return anew;
    }

    /** The same episode at another address (a retry, another quality or line): what a plugin pushed and what the user picked go along. */
    public void keepDanmaku(PlaySpec before) {
        for (Danmaku item : before.getDanmakus(Danmaku.PUSH)) {
            Danmaku kept = listed(item);
            if (item == before.automatic && !before.emptyDanmakus.contains(item.getUrl())) automatic = kept;
        }
        byHand = before.byHand;
        picked = before.picked == null ? null : listed(freshDanmaku(before));
        markDanmaku();
    }

    private Danmaku listed(Danmaku item) {
        if (!danmakus.contains(item)) danmakus.add(item);
        return danmakus.get(danmakus.indexOf(item));
    }

    /** A source's own may have an address for one play only: the one of the same name in the new answer, or in the same place when they have none. */
    private Danmaku freshDanmaku(PlaySpec before) {
        Danmaku old = before.picked;
        List<Danmaku> own = getDanmakus(Danmaku.SOURCE);
        if (own.contains(old)) return own.get(own.indexOf(old));
        int place = before.getDanmakus(Danmaku.SOURCE).indexOf(old);
        if (place < 0) return old;
        if (!old.isNamed()) return place < own.size() && !own.get(place).isNamed() ? own.get(place) : old;
        for (Danmaku item : own) if (old.getName().equals(item.getName())) return item;
        return old;
    }

    public void toggleDanmaku(Danmaku item) {
        if (item == null || item.isEmpty()) return;
        boolean off = item.equals(getSelectedDanmaku());
        pickDanmaku(item);
        if (off) picked = null;
        markDanmaku();
    }

    private void markDanmaku() {
        for (Danmaku item : danmakus) item.setSelected(false);
        Danmaku selected = getSelectedDanmaku();
        if (selected != null) selected.setSelected(true);
    }

    /** Adds one to choose from. It is shown at once, and true returned, when nothing usable is selected. */
    public boolean addDanmaku(Danmaku item) {
        if (item == null || item.isEmpty() || danmakus.contains(item)) return false;
        item.setSelected(false);
        danmakus.add(item);
        if (automatic != null && !emptyDanmakus.contains(automatic.getUrl())) return false;
        selectDanmaku(item);
        return !byHand;
    }

    /**
     * The selected danmaku had nothing in it (a source's own often has: 44 of 62 loads in users' logs,
     * 2026-11-29) or could not be loaded: the next one not found empty takes its place. False when none is left,
     * and for one picked by hand, which only the user replaces.
     */
    public boolean replaceEmptyDanmaku() {
        Danmaku selected = getSelectedDanmaku();
        if (selected == null) return false;
        emptyDanmakus.add(selected.getUrl());
        if (byHand) return false;
        for (Danmaku item : danmakus) {
            if (emptyDanmakus.contains(item.getUrl())) continue;
            selectDanmaku(item);
            return true;
        }
        return false;
    }
}
