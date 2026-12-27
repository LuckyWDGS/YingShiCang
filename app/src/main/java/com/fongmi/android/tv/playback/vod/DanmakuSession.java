package com.fongmi.android.tv.playback.vod;

import com.fongmi.android.tv.api.DanmakuMatch;
import com.fongmi.android.tv.bean.Danmaku;
import com.fongmi.android.tv.player.media.PlaySpec;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Function;

/**
 * The danmaku of what one player page plays: chosen automatically, or by the user in 换弹幕 (#103, 2026-12-26). Each
 * play address has a PlaySpec that holds what there is and which one is shown; this decides what is searched for, and
 * what goes along to the next address. Main thread only.
 */
public final class DanmakuSession {

    public interface Search {

        boolean ready();

        /** found answers with the one taken. Running what is returned stops the search: neither answer comes then. */
        Runnable start(String word, String episode, Function<List<Danmaku>, Danmaku> found, Runnable failed);
    }

    public interface Player {

        /** The danmaku of this play has changed; anew: its address is to be loaded again. */
        void sync(PlaySpec spec, boolean anew);
    }

    /** What the user picked for a title, for its next episodes: the words asked with and the show, null when unknown. */
    private record Hint(String word, DanmakuMatch.Show show) {
    }

    private static final int MAX_HINTS = 30;
    // As long as the process lives, never on disk: a wrong show need not be corrected at every episode.
    private static final Map<String, Hint> HINTS = new LinkedHashMap<>(16, 0.75f, true) {
        @Override
        protected boolean removeEldestEntry(Map.Entry<String, Hint> eldest) {
            return size() > MAX_HINTS;
        }
    };

    private static final Runnable NOTHING = () -> {};

    private final Search search;
    private final Player player;
    private Runnable listener = NOTHING;
    private boolean open;

    private PlaySpec spec;
    private String title;
    private String episode;
    private boolean allowed;
    private boolean automatic;
    private boolean ownFirst;

    // The automatic search of this address: under way, and whether there was one.
    private Runnable stopAuto;
    private String autoWord;
    private Runnable autoMissing = NOTHING;
    private boolean asked;
    // On screen is the show the user picked at an earlier episode; the pushed one was the user's choice in the plugin's window.
    private boolean followed;
    private boolean pushedByUser;

    // The list to pick from, of this episode.
    private Runnable stopList;
    private String word;
    private List<Danmaku> results;
    private boolean failed;

    public DanmakuSession(Search search, Player player) {
        this.search = search;
        this.player = player;
    }

    /**
     * A play address has arrived; spec is null when nothing came to play from it. allowed: the source lets the app
     * search; automatic: search at once; ownFirst: the source has danmaku of its own and that goes before the search's.
     */
    public void load(PlaySpec spec, String title, String episode, boolean allowed, boolean automatic, boolean ownFirst) {
        if (title == null) title = "";
        PlaySpec before = this.spec;
        boolean same = before != null && DanmakuMatch.sameEpisode(this.title, this.episode, title, episode);
        // The retry after this one takes over from the address before.
        if (same && spec == null) return;
        stopAuto();
        if (!same) {
            clearList(null);
            pushedByUser = false;
        }
        followed = false;
        this.spec = spec;
        this.title = title;
        this.episode = episode;
        this.allowed = allowed;
        this.automatic = automatic;
        this.ownFirst = ownFirst;
        asked = false;
        if (spec == null) return;
        if (same && before != spec) {
            Danmaku shown = spec.getSelectedDanmaku();
            spec.keepDanmaku(before);
            if (shown != spec.getSelectedDanmaku()) player.sync(spec, false);
        }
        // A source that brings a wrong one of its own does so at every episode: what the user put in its place is asked for.
        boolean follow = allowed && isFollowing() && search.ready();
        if ((automatic || follow) && !spec.isDanmakuByHand()) searchAuto(NOTHING);
        if (open) list();
        listener.run();
    }

    /** The user has just switched danmaku on: this episode is searched, and missing told when nothing turns up. */
    public void searchNow(Runnable missing) {
        if (spec != null && allowed && search.ready()) searchAuto(missing);
        else missing.run();
    }

    /**
     * What this address had was empty or did not load, and nothing is left to show: the app's search takes over, once
     * for each address. False when it cannot, or has had its turn; missing is told when it finds nothing either.
     */
    public boolean searchInstead(Runnable missing) {
        if (spec == null || spec.isDanmakuByHand() || !allowed || !search.ready()) return false;
        if (stopAuto != null) autoMissing = missing;
        else if (asked) return false;
        else searchAuto(missing);
        return true;
    }

    private void searchAuto(Runnable missing) {
        stopAuto();
        asked = true;
        autoMissing = missing;
        Hint hint = HINTS.get(DanmakuMatch.titleKey(title));
        autoWord = hint == null ? title : hint.word();
        // Asked for this episode already, before a retry or for the list: a search can take half a minute.
        if (autoWord.equals(word) && results != null && !results.isEmpty()) {
            found(hint, results);
            return;
        }
        stopAuto = search.start(autoWord, episode, items -> {
            stopAuto = null;
            if (word == null || autoWord.equals(word)) show(autoWord, items);
            return found(hint, items);
        }, () -> {
            stopAuto = null;
            if (word == null || autoWord.equals(word)) fail(autoWord);
            missing();
        });
    }

    private Danmaku found(Hint hint, List<Danmaku> items) {
        Danmaku before = spec.getSelectedDanmaku();
        Danmaku found = hint != null && hint.show() != null ? DanmakuMatch.follow(items, hint.show(), episode) : DanmakuMatch.pick(items, autoWord, episode);
        if (found == null) {
            missing();
            return null;
        }
        found.origin(Danmaku.API);
        boolean pushed = before != null && Danmaku.PUSH.equals(before.getOrigin());
        // A later answer does not take away what a plugin handed over, nor the source's own when that goes first. What
        // comes by itself at every episode gives way to the show the user picked before: it would have to be picked at
        // every episode again.
        if (pushed && pushedByUser || hint == null && (pushed || ownFirst)) spec.addDanmaku(found);
        else spec.selectDanmaku(found);
        if (before != spec.getSelectedDanmaku()) player.sync(spec, false);
        followed = hint != null && found.equals(spec.getSelectedDanmaku());
        listener.run();
        return found;
    }

    private void missing() {
        Runnable missing = autoMissing;
        autoMissing = NOTHING;
        if (!spec.isDanmakuByHand()) missing.run();
        listener.run();
    }

    /**
     * A plugin hands over a danmaku; byUser: chosen in the plugin's own window. False when it is only listed: the
     * user's pick stays on screen, and so do the show picked before and one chosen there when this one comes by itself.
     */
    public boolean push(Danmaku item, boolean byUser) {
        if (spec == null || item.isEmpty()) return false;
        Danmaku before = spec.getSelectedDanmaku();
        boolean anew = false;
        if (spec.isDanmakuByHand() || !byUser && (followed || pushedByUser)) {
            spec.addDanmaku(item);
        } else {
            anew = spec.selectDanmaku(item);
            pushedByUser = byUser;
            followed = false;
        }
        if (anew || before != spec.getSelectedDanmaku()) player.sync(spec, anew);
        listener.run();
        return item.equals(spec.getSelectedDanmaku());
    }

    /** By the user. Stays until the user picks another, goes back to automatic, or another episode plays. */
    public void pick(Danmaku item) {
        if (spec == null) return;
        String key = DanmakuMatch.titleKey(title);
        if (results != null && results.contains(item)) HINTS.put(key, new Hint(word, DanmakuMatch.show(results, item, episode)));
        else HINTS.remove(key);
        player.sync(spec, spec.pickDanmaku(item));
        listener.run();
    }

    /** Back to automatic, as if this address had just come, and without what was picked for the title before. */
    public void restore() {
        if (spec == null) return;
        HINTS.remove(DanmakuMatch.titleKey(title));
        stopAuto();
        asked = false;
        followed = false;
        if (!title.equals(word)) clearList(title);
        player.sync(spec, spec.resetDanmaku());
        if ((automatic || spec.getSelectedDanmaku() == null) && allowed && search.ready()) searchAuto(NOTHING);
        if (open) list();
        listener.run();
    }

    /** The list is on screen: what the search has for this episode is asked for when nobody has yet, or it failed. Changes nothing that is shown. */
    public void open(Runnable listener) {
        this.listener = listener;
        open = true;
        failed = false;
        list();
        listener.run();
    }

    public void close() {
        listener = NOTHING;
        open = false;
    }

    public boolean isOpen() {
        return open;
    }

    /** Something the list shows has changed outside. */
    public void changed() {
        listener.run();
    }

    private void list() {
        if (word == null) word = getHintWord();
        if (results == null && !failed && !isSearching()) search(word);
    }

    private String getHintWord() {
        Hint hint = HINTS.get(DanmakuMatch.titleKey(title));
        return hint == null ? title : hint.word();
    }

    /** With other words, for the list alone. */
    public void search(String words) {
        if (spec == null) return;
        clearList(words);
        if (search.ready() && !isSearching()) stopList = search.start(words, episode, items -> {
            stopList = null;
            show(words, items);
            return DanmakuMatch.pick(items, words, episode);
        }, () -> {
            stopList = null;
            fail(words);
        });
        listener.run();
    }

    private void clearList(String words) {
        stopList();
        word = words;
        results = null;
        failed = false;
    }

    private void show(String words, List<Danmaku> items) {
        word = words;
        items.forEach(item -> item.origin(Danmaku.API));
        results = DanmakuMatch.order(items, words, episode);
        failed = false;
        listener.run();
    }

    private void fail(String words) {
        word = words;
        failed = true;
        listener.run();
    }

    private void stopAuto() {
        if (stopAuto != null) stopAuto.run();
        stopAuto = null;
        autoMissing = NOTHING;
    }

    private void stopList() {
        if (stopList != null) stopList.run();
        stopList = null;
    }

    public void release() {
        stopAuto();
        stopList();
        close();
    }

    /** The address loaded last; null before the first. */
    public PlaySpec getSpec() {
        return spec;
    }

    public boolean isByHand() {
        return spec != null && spec.isDanmakuByHand();
    }

    /** Automatic goes by what the user picked for this title at an earlier episode. */
    public boolean isFollowing() {
        return title != null && HINTS.containsKey(DanmakuMatch.titleKey(title));
    }

    public boolean isSearching() {
        return stopList != null || stopAuto != null && autoWord.equals(word);
    }

    public boolean isFailed() {
        return failed;
    }

    public String getWord() {
        return word == null ? "" : word;
    }

    /** This episode's first; empty while nothing has been found. */
    public List<Danmaku> getResults() {
        return results == null ? List.of() : results;
    }
}
