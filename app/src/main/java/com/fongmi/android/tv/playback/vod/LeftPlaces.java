package com.fongmi.android.tv.playback.vod;

import com.fongmi.android.tv.bean.Episode;
import com.fongmi.android.tv.bean.Flag;
import com.fongmi.android.tv.bean.History;

import java.util.ArrayList;
import java.util.List;

/**
 * Where the episodes of the title in hand were left by hand: 下集 pressed by mistake and 上集 after it began the episode
 * anew (user 2026-12-28). Kept for as long as the title is open, and not in the history.
 */
final class LeftPlaces {

    private record Place(String line, String name, long position, long duration) {

        /** By its name; on another line, which can call it otherwise, by its season, number and part (上/下). */
        boolean isOf(String line, String name) {
            if (this.name.equalsIgnoreCase(name)) return true;
            int number = Elsewhere.number(name);
            return !this.line.equals(line) && number > 0 && number == Elsewhere.number(this.name) && Episode.season(name) == Episode.season(this.name) && Episode.part(name).equals(Episode.part(this.name));
        }
    }

    // The last one left first: two lines can each have a place of one episode.
    private final List<Place> places = new ArrayList<>();
    private Place brought;

    /** The episode this history stands at is left for another one. One that has not begun to play leaves an earlier place alone. */
    void leave(History history) {
        if (history == null || history.getPosition() <= 0 || history.getDuration() <= 0) return;
        forget(history);
        if (VodSkipPolicy.isOver(history.getPosition(), history.getDuration(), history.getLineEnding())) return;
        places.add(0, new Place(history.getVodFlag(), history.getVodRemarks(), history.getPosition(), history.getDuration()));
    }

    /** The episode has been watched to its end: it starts from the beginning the next time. */
    void forget(History history) {
        if (history != null) places.removeIf(item -> item.isOf(history.getVodFlag(), history.getVodRemarks()));
    }

    /** The user goes to this episode: where it was left, if it was. */
    boolean goBack(History history, Flag line, Episode episode) {
        Place first = brought;
        brought = null;
        if (history == null) return false;
        if (first != null && first.name().equals(episode.getName())) return goBack(history, first);
        for (Place item : places) if (item.isOf(line.getFlag(), episode.getName())) return goBack(history, item);
        return false;
    }

    private static boolean goBack(History history, Place place) {
        history.setPosition(place.position());
        history.setDuration(place.duration());
        return true;
    }

    /** A place that was left under another configuration, for the user going to that episode next. */
    void bring(Episode episode, long position, long duration) {
        brought = new Place("", episode.getName(), position, duration);
    }

    void clear() {
        places.clear();
        brought = null;
    }
}
