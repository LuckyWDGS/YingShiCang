package com.fongmi.android.tv.follow;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.concurrent.TimeUnit;

/**
 * The seasons each followed title's source lists for it (user 2026-12-27: 比如更新了第二季也提示). A source calls every season a
 * title of its own, so a second one never shows in the count of episodes of the first. Titles are told by the ids their
 * source gave, not by their names. Kept apart from FollowList: a version before this one reads that and knows nothing of
 * this.
 */
public final class SeasonList {

    static final long CHECK_EVERY_MS = TimeUnit.HOURS.toMillis(24);
    static final long RETRY_MS = TimeUnit.HOURS.toMillis(6);
    static final int MAX_SERIES = 300;

    /** place: the configuration and the source in it. */
    public record Title(String place, String id) {
    }

    private static final class Series {
        final String place;
        // As the source lists them now: a season taken off its list is not shown any more.
        TreeMap<Integer, String> seasons = new TreeMap<>();
        // The highest one ever listed: one that was gone for a day and is back is not new.
        int known;
        long due;
        // The season to announce, and the one that came out since the user last had the title open (新出第2季 and not 已有第2季);
        // 0 when there is none. By their numbers: news of the second one is none of a third that was known before.
        int untold, fresh;

        Series(String place) {
            this.place = place;
        }

        int numberOf(String id) {
            for (Map.Entry<Integer, String> season : seasons.entrySet()) if (season.getValue().equals(id)) return season.getKey();
            return 0;
        }

        int last() {
            return seasons.isEmpty() ? 0 : seasons.lastKey();
        }
    }

    private final List<Series> all = new ArrayList<>();

    SeasonList(String saved) {
        load(saved);
    }

    private Series find(Title title) {
        for (Series series : all) if (series.place.equals(title.place()) && series.numberOf(title.id()) > 0) return series;
        return null;
    }

    /** The titles to ask for now, those waiting longest first; of a series the last season among them alone. */
    synchronized List<Title> due(Collection<Title> titles, long now, int limit) {
        Map<Object, Title> last = new LinkedHashMap<>();
        for (Title title : titles) {
            Series series = find(title);
            if (series == null) last.put(title, title);
            else last.merge(series, title, (held, other) -> series.numberOf(other.id()) > series.numberOf(held.id()) ? other : held);
        }
        List<Title> due = new ArrayList<>();
        for (Title title : last.values()) if (isDue(find(title), now)) due.add(title);
        due.sort(Comparator.comparingLong(title -> find(title) == null ? 0 : find(title).due));
        return new ArrayList<>(due.subList(0, Math.min(limit, due.size())));
    }

    // Due much later than any wait there is: the clock moved back since.
    private static boolean isDue(Series series, long now) {
        return series == null || now >= series.due || series.due - now > CHECK_EVERY_MS;
    }

    /**
     * What the source lists. seasons: with the title itself among them. shown: the page of the title showed them to the
     * user, so none is news. True when there is one more than ever before; the first look at a title reports nothing.
     */
    synchronized boolean listed(Title title, Map<Integer, String> seasons, boolean shown, long now) {
        Series series = new Series(title.place());
        series.seasons = new TreeMap<>(seasons);
        series.due = now + CHECK_EVERY_MS;
        boolean before = false, had = false;
        for (Series held : List.copyOf(all)) {
            if (!held.place.equals(title.place()) || held.seasons.values().stream().noneMatch(seasons::containsValue)) continue;
            before |= held.known > 0;
            // Followed by itself, under a number of its own: 某剧2 is no news with 某剧.
            had |= held.seasons.containsValue(series.seasons.lastEntry().getValue());
            series.known = Math.max(series.known, held.known);
            series.untold = Math.max(series.untold, held.untold);
            series.fresh = Math.max(series.fresh, held.fresh);
            all.remove(held);
        }
        boolean more = before && !had && series.last() > series.known && series.last() > series.numberOf(title.id());
        series.known = Math.max(series.known, series.last());
        if (more) series.untold = series.fresh = series.last();
        // What was news of a season before the last one known is none any more.
        if (shown || series.untold < series.known) series.untold = 0;
        if (shown || series.fresh < series.known) series.fresh = 0;
        all.add(series);
        return more && !shown;
    }

    /** No answer, or one without the title that was asked for: what is known of it stays, and it is asked for again after wait. */
    synchronized void unanswered(Title title, long now, long wait) {
        Series series = find(title);
        if (series == null) {
            series = new Series(title.place());
            series.seasons.put(1, title.id());
            // known stays 0: what the first answer lists is no news.
            all.add(series);
        }
        series.due = now + wait;
    }

    /** The last season that is out after this title and after every one of the series the user has watched; 0 when none. */
    synchronized int later(Title title, Collection<Title> watched) {
        Series series = find(title);
        if (series == null) return 0;
        int own = series.numberOf(title.id()), last = series.last();
        if (last <= own) return 0;
        for (Map.Entry<Integer, String> season : series.seasons.tailMap(own, false).entrySet()) if (watched.contains(new Title(title.place(), season.getValue()))) return 0;
        return last;
    }

    /** The season the title is; 0 when nothing is known of it. */
    synchronized int number(Title title) {
        Series series = find(title);
        return series == null ? 0 : series.numberOf(title.id());
    }

    synchronized boolean fresh(Title title) {
        Series series = find(title);
        return series != null && series.fresh > 0 && series.fresh == series.last();
    }

    /** Whether the source is known to have other seasons of the title. */
    synchronized boolean links(Title title) {
        Series series = find(title);
        return series != null && series.seasons.size() > 1;
    }

    /** The season to announce with this title; 0 when there is none, or it was announced. */
    synchronized int untold(Title title, Collection<Title> watched) {
        Series series = find(title);
        return series == null || series.untold == 0 || series.untold != series.last() ? 0 : later(title, watched);
    }

    /** The title's page is open, with its seasons in a row: nothing is left to announce. True when its card says something else now. */
    synchronized boolean seen(Title title) {
        Series series = find(title);
        if (series == null) return false;
        boolean fresh = series.fresh > 0;
        series.untold = series.fresh = 0;
        return fresh;
    }

    synchronized void told(Title title, int season) {
        Series series = find(title);
        if (series != null && series.untold == season) series.untold = 0;
    }

    private void load(String saved) {
        if (saved == null || saved.isEmpty()) return;
        JsonArray array;
        try {
            array = JsonParser.parseString(saved).getAsJsonArray();
        } catch (RuntimeException broken) {
            return;
        }
        for (JsonElement element : array) {
            try {
                JsonObject item = element.getAsJsonObject();
                Series series = new Series(item.get("place").getAsString());
                item.getAsJsonObject("seasons").entrySet().forEach(season -> series.seasons.put(Integer.parseInt(season.getKey()), season.getValue().getAsString()));
                series.known = item.get("known").getAsInt();
                series.due = item.get("due").getAsLong();
                series.untold = item.get("untold").getAsInt();
                series.fresh = item.get("fresh").getAsInt();
                if (!series.seasons.isEmpty()) all.add(series);
            } catch (RuntimeException ignored) {
                // One that cannot be read is looked at anew; the others stay.
            }
        }
    }

    synchronized String save() {
        if (all.size() > MAX_SERIES) {
            all.sort(Comparator.comparingLong(series -> -series.due));
            all.subList(MAX_SERIES, all.size()).clear();
        }
        JsonArray array = new JsonArray();
        for (Series series : all) {
            JsonObject item = new JsonObject(), seasons = new JsonObject();
            series.seasons.forEach((number, id) -> seasons.addProperty(String.valueOf(number), id));
            item.addProperty("place", series.place);
            item.add("seasons", seasons);
            item.addProperty("known", series.known);
            item.addProperty("due", series.due);
            item.addProperty("untold", series.untold);
            item.addProperty("fresh", series.fresh);
            array.add(item);
        }
        return array.toString();
    }
}
