package com.fongmi.android.tv.playback.vod;

import com.fongmi.android.tv.bean.Episode;
import com.fongmi.android.tv.bean.Flag;
import com.fongmi.android.tv.bean.History;
import com.fongmi.android.tv.db.AppDatabase;
import com.fongmi.android.tv.utils.Util;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Where a title that is new to this configuration was left under another one: the user is asked whether to go on there
 * (user 2026-12-28). Every configuration keeps its own histories, so after a change 第12集 began at 第1集. They hold no year,
 * and a remake has the same name: hence a question, and none where it cannot be told what the place belongs to.
 */
final class Elsewhere {

    // Not worth a question: hardly begun there.
    private static final long BEGUN_MS = 2 * 60_000L;
    // In the name of a film's file these are its picture, not an episode.
    private static final Set<Integer> PICTURE = Set.of(480, 576, 720, 1080, 1280, 1920, 2160);

    // A name that says which episode it is, and is no film's file.
    private static final Pattern STATED = Pattern.compile("(?i)^\\s*0*(\\d{1,3})\\s*$|第\\s*0*(\\d{1,4})\\s*[集话話期回]|(?<![a-z])ep?\\s?0*(\\d{1,4})(?!\\d)");

    /** surely: the same title of the same source, not only of its name. */
    record Place(History row, String line, Episode episode, boolean surely) {
    }

    private Elsewhere() {
    }

    /**
     * drama: the source is 短剧漫剧, where one name can be two titles; there only the same id is the same title.
     * first: the line in hand, on which the episode is looked for before the others.
     */
    static Place find(String key, int cid, String name, boolean drama, List<Flag> lines, Flag first, List<History> all, long since) {
        if (name == null || name.isBlank()) return null;
        List<History> rows = all.stream()
                .filter(row -> row.getCid() != cid && !row.isAside() && row.getCreateTime() >= since && row.getPosition() > 0 && row.getDuration() > 0)
                .filter(row -> row.getVodName() != null && row.getVodName().trim().equals(name.trim()))
                .sorted(Comparator.comparingLong(History::getCreateTime).reversed()).toList();
        List<History> same = rows.stream().filter(row -> id(row.getKey()).equals(id(key)) && (drama || site(row.getKey()).equals(site(key)))).toList();
        if (same.isEmpty() && (drama || isTwoTitles(rows))) return null;
        List<History> usable = same.isEmpty() ? rows : same;
        return usable.isEmpty() ? null : place(usable.get(0), lines, first, !same.isEmpty());
    }

    /** One source of another configuration knows the name under two ids: which of them this is nobody can say. */
    private static boolean isTwoTitles(List<History> rows) {
        Map<String, String> ids = new HashMap<>();
        for (History row : rows) {
            String held = ids.putIfAbsent(row.getCid() + AppDatabase.SYMBOL + site(row.getKey()), id(row.getKey()));
            if (held != null && !held.equals(id(row.getKey()))) return true;
        }
        return false;
    }

    private static Place place(History row, List<Flag> lines, Flag first, boolean surely) {
        List<Flag> ordered = new ArrayList<>(lines);
        ordered.remove(first);
        ordered.add(0, first);
        for (Flag line : ordered) {
            Episode episode = episode(row.getVodRemarks(), line.getEpisodes());
            if (episode == null) continue;
            int index = line.getEpisodes().indexOf(episode);
            boolean begun = index > 0 || row.getPosition() >= Math.min(BEGUN_MS, row.getDuration() / 2);
            boolean done = index == line.getEpisodes().size() - 1 && VodSkipPolicy.isOver(row.getPosition(), row.getDuration(), row.getLineEnding());
            return begun && !done ? new Place(row, line.getFlag(), episode, surely) : null;
        }
        return null;
    }

    /** That very episode or none: by its name, or the only one of its season and number. A film is not an episode of a series. */
    static Episode episode(String watched, List<Episode> episodes) {
        int number = number(watched);
        if (episodes.size() == 1 && number <= 0) return number(episodes.get(0).getName()) <= 0 && !Episode.partsDiffer(episodes.get(0).getName(), watched) ? episodes.get(0) : null;
        for (Episode item : episodes) if (item.getName().equalsIgnoreCase(watched)) return item;
        if (number <= 0) return null;
        List<Episode> same = episodes.stream().filter(item -> number(item.getName()) == number && Episode.season(item.getName()) == Episode.season(watched) && Episode.part(item.getName()).equals(Episode.part(watched))).toList();
        return same.size() == 1 ? same.get(0) : null;
    }

    /** The number of the episode: 第2季第5集 is the fifth. */
    static int number(String name) {
        int number = Util.getNumber(name.replaceAll("第\\s*[0-9一二三四五六七八九十]{1,3}\\s*季", " "));
        return PICTURE.contains(number) ? -1 : number;
    }

    /** Whether two names say themselves that they are two episodes. The only one of a line can be called anything (正片, 1080P). */
    static boolean areTwo(String one, String other) {
        int number = stated(one), of = stated(other);
        return Episode.partsDiffer(one, other) || Episode.seasonsDiffer(one, other) || number > 0 && of > 0 && number != of;
    }

    private static int stated(String name) {
        Matcher matcher = STATED.matcher(name);
        if (!matcher.find()) return -1;
        int number = -1;
        for (int i = 1; i <= matcher.groupCount(); i++) if (matcher.group(i) != null) number = Integer.parseInt(matcher.group(i));
        return PICTURE.contains(number) ? -1 : number;
    }

    private static String site(String key) {
        return key.split(AppDatabase.SYMBOL)[0];
    }

    private static String id(String key) {
        String[] parts = key.split(AppDatabase.SYMBOL);
        return parts.length > 1 ? parts[1] : "";
    }
}
