package com.fongmi.android.tv.search;

import com.github.catvod.utils.Trans;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Which titles of one source are the seasons of one work, told by their names alone (user 2026-12-26: 短剧漫剧 lists every
 * season as a title of its own, and each had to be searched for by hand). A wrong link is worse than a missing one: a title
 * counts only when it is the name and a season, with nothing more to it, and a season nobody states is never made up.
 */
public final class SeasonTitles {

    private static final String NUMBER = "0?[1-9][0-9]?|[一二两三四五六七八九]?十[一二三四五六七八九]?|[一二两三四五六七八九]";
    // 第2季, 第二部, Season 2, each at the very end: 第一部分 and 第二季：重逢 are no seasons.
    private static final Pattern TOLD = Pattern.compile("^(.*?)(?:第\\s*(" + NUMBER + ")\\s*[季部]|(?i:(?<![a-z0-9])season\\s*(0?[1-9][0-9]?)))$");
    private static final Pattern SHORT = Pattern.compile("^(.*?)(?i:(?<![a-z0-9])s(0?[1-9][0-9]?))$");
    private static final Pattern BRACKETS = Pattern.compile("^(.*?)\\(\\s*(" + NUMBER + ")\\s*\\)$");
    // Not the end of a longer number (1921, 末世2050) nor of 7-11, 3.14 or 24/7.
    private static final Pattern BARE = Pattern.compile("^(.*?)(?<![0-9])(?<![0-9][^\\p{L}\\p{N}\\s])(0?[1-9]|[1-9][0-9])$");
    // 幸福2% and 心动² tell no season by their number, and 《逆袭第二季》 is what a paragraph is about.
    private static final Pattern MORE_BEHIND = Pattern.compile("[^\\p{L}\\p{N}\\s]\\s*$|[\\u00B2\\u00B3\\u00B9]\\s*$"), QUOTED = Pattern.compile("》\\s*$");
    private static final Pattern EDGES = Pattern.compile("^[^\\p{L}\\p{N}]+|[^\\p{L}\\p{N}]+$");
    private static final Pattern COUNT = Pattern.compile("[0-9]+\\s*集");
    // 第二季 and Season 2 are said of series; 第二部 and a bare 2 of films as well.
    private static final Pattern SERIAL_NAME = Pattern.compile("(?:第\\s*(?:" + NUMBER + ")\\s*季|(?i:season\\s*[0-9]+))[^\\p{L}\\p{N}]*$");
    // Some entries are called by a whole paragraph: that is no name to look for.
    private static final int LONGEST_NAME = 40;

    private SeasonTitles() {
    }

    /** One title of the source. counted: it says how many episodes it has, as one that can be played does. */
    public record Entry(String id, String name, String pic, boolean counted) {
    }

    public record Season(int number, Entry entry) {
    }

    /** The seasons in their order, at least two; at: the place of the one that is open. */
    public record Group(List<Season> seasons, int at) {

        public Season open() {
            return seasons.get(at);
        }

        public boolean hasNext() {
            return at + 1 < seasons.size();
        }
    }

    /** NONE: no season. LOOSE: a number that can belong to the name as well (蜜梨传3, 重返90, 迈巴赫S8). TOLD: a season in words. */
    private enum Kind {NONE, LOOSE, TOLD}

    /** text: the name without the season, in one spelling. base: the same for comparing. whole: all of the title for comparing. */
    private record Title(Kind kind, String text, String base, String whole, int number) {
    }

    private record Slot(Entry entry, boolean loose) {
    }

    /** Whether remarks give a number of episodes: 共126集, 更新至20集. */
    public static boolean isCounted(String remarks) {
        return remarks != null && COUNT.matcher(remarks).find();
    }

    /**
     * What a source that has films as well lists of a series (user 2026-12-27: a second season is to be told of any series
     * in the history). 战狼2 is a film after a film: a title with a number counts there when its name says 季 or its remarks
     * count episodes. The plain name is the first season of whatever has a second one.
     */
    public static boolean isSerial(Entry entry) {
        return entry.counted() || isPlain(entry.name()) || SERIAL_NAME.matcher(SearchResultRanker.simplified(entry.name())).find();
    }

    /** No season is told by the name, in words or by a number. */
    public static boolean isPlain(String name) {
        return read(name).kind() == Kind.NONE;
    }

    /** What to call the series in a sentence. number: the season the title is of it; 欢乐颂2 is the second of 欢乐颂, 重返90 the first of 重返90. */
    public static String series(String name, int number) {
        Title title = read(name);
        String keyword = title.kind() == Kind.TOLD || title.kind() == Kind.LOOSE && title.number() == number ? keyword(name) : "";
        return keyword.isEmpty() ? name : keyword;
    }

    /** The number of a title that stands alone: only what is told in words, since any other can belong to the name. */
    public static int numberAlone(String name) {
        Title title = read(name);
        return title.kind() == Kind.TOLD ? title.number() : 1;
    }

    /** What to ask the source for to be given every season; empty when the title is none to ask for. */
    public static String keyword(String name) {
        String text = read(name).text();
        return text.isEmpty() || text.codePointCount(0, text.length()) > LONGEST_NAME ? "" : written(name, text);
    }

    /** The name with the punctuation its source gave it: asked for 开局：逆袭 with a half-width colon it may find nothing. */
    private static String written(String name, String text) {
        for (int end = 1; end <= name.length(); end++) {
            String head = EDGES.matcher(name.substring(0, end)).replaceAll("");
            if (SearchResultRanker.simplified(head).equals(text)) return Trans.t2s(false, head);
        }
        return text;
    }

    /** The name all seasons of the title have in common, for comparing. */
    public static String base(String name) {
        return read(name).base();
    }

    /**
     * The name to go by for a title that its source calls name here and other there: 极品皇太子 in one list was
     * 极品皇太子第2季 in another. The one that tells the season, if that is all they differ in.
     */
    public static String telling(String name, String other) {
        Title here = read(name), there = read(other);
        return here.kind() == Kind.NONE && there.kind() != Kind.NONE && there.base().equals(here.whole()) ? other : name;
    }

    /** What the source listed, with the title that is open in it by the more telling of its two names. */
    public static List<Entry> with(List<Entry> entries, String id, String name, String pic) {
        List<Entry> result = new ArrayList<>(entries);
        for (int i = 0; i < result.size(); i++) {
            Entry entry = result.get(i);
            if (!entry.id().equals(id)) continue;
            result.set(i, new Entry(id, telling(name, entry.name()), entry.pic(), entry.counted()));
            return result;
        }
        result.add(new Entry(id, name, pic, false));
        return result;
    }

    /** The seasons the title of this id is one of; null when it has no other, or its own place among them is not told. */
    public static Group group(String id, List<Entry> listed) {
        List<Entry> entries = once(listed);
        Entry self = entries.stream().filter(entry -> entry.id().equals(id)).findFirst().orElse(null);
        if (self == null) return null;
        Title own = read(self.name());
        // 代号2第二季 says of 代号2 that the number is of its name; 归途S2 is not called 归途2.
        String name = EDGES.matcher(SearchResultRanker.simplified(self.name())).replaceAll("");
        boolean named = own.kind() == Kind.LOOSE && entries.stream().map(entry -> read(entry.name())).anyMatch(title -> title.kind() == Kind.TOLD && title.text().equalsIgnoreCase(name));
        Group group = named || own.kind() == Kind.NONE ? null : group(self, own.base(), own.number(), own.kind() == Kind.LOOSE, entries);
        // 重返90 is no season of 重返, but 重返90第二季 is one of 重返90.
        return group != null || own.kind() == Kind.TOLD ? group : group(self, own.whole(), 0, false, entries);
    }

    /** Each title once, by the first of its names or the one that tells its season: under two numbers it would follow itself without end. */
    private static List<Entry> once(List<Entry> listed) {
        Map<String, Entry> entries = new LinkedHashMap<>();
        for (Entry entry : listed) entries.merge(entry.id(), entry, (held, again) -> new Entry(held.id(), telling(held.name(), again.name()), held.pic(), held.counted() || again.counted()));
        return List.copyOf(entries.values());
    }

    /** number: the season the open title tells, 0 when none. */
    private static Group group(Entry self, String base, int number, boolean loose, List<Entry> entries) {
        if (base.isEmpty()) return null;
        TreeMap<Integer, Slot> slots = new TreeMap<>();
        if (number > 0) slots.put(number, new Slot(self, loose));
        Entry untold = number > 0 ? null : self;
        for (Entry entry : entries) {
            if (entry.id().equals(self.id())) continue;
            Title title = read(entry.name());
            if (title.kind() != Kind.TOLD && title.whole().equals(base)) {
                if (isBetter(entry, untold, self)) untold = entry;
            } else if (title.kind() != Kind.NONE && title.base().equals(base)) {
                Slot held = slots.get(title.number());
                // Told by one of its titles, a season is told, whichever is taken.
                boolean bare = title.kind() == Kind.LOOSE && (held == null || held.loose());
                slots.put(title.number(), new Slot(isBetter(entry, held == null ? null : held.entry(), self) ? entry : held.entry(), bare));
            }
        }
        // Without a season it is the first one, unless another title says that of itself.
        if (!slots.containsKey(1)) {
            if (untold != null) slots.put(1, new Slot(untold, false));
        } else if (untold == self) return null;
        // 代号 and 代号9 are two works, and so are 代号7 and 代号9: a third season by its number alone has a second one before it.
        for (int season : List.copyOf(slots.keySet())) if (season > 2 && slots.get(season).loose() && !slots.containsKey(season - 1)) slots.remove(season);
        List<Season> seasons = new ArrayList<>();
        int at = -1;
        for (int season : slots.keySet()) {
            Entry entry = slots.get(season).entry();
            if (entry == self) at = seasons.size();
            seasons.add(new Season(season, entry));
        }
        return at < 0 || seasons.size() < 2 ? null : new Group(List.copyOf(seasons), at);
    }

    /** Two titles for one season: the open one is itself, then one that counts its episodes, then the first. */
    private static boolean isBetter(Entry entry, Entry held, Entry self) {
        return held == null || held != self && !held.counted() && entry.counted();
    }

    private static Title read(String name) {
        String all = SearchResultRanker.simplified(name == null ? "" : name).trim();
        if (QUOTED.matcher(all).find()) return plain(all);
        String bare = EDGES.matcher(all).replaceAll("");
        Title title = match(BRACKETS, Kind.LOOSE, all, all);
        if (title == null) title = match(TOLD, Kind.TOLD, bare, all);
        if (title == null) title = match(SHORT, Kind.LOOSE, bare, all);
        if (title == null && !MORE_BEHIND.matcher(name == null ? "" : name).find()) title = match(BARE, Kind.LOOSE, bare, all);
        return title == null ? plain(all) : title;
    }

    private static Title plain(String all) {
        String whole = SearchResultRanker.normalizeTitle(all);
        return new Title(Kind.NONE, EDGES.matcher(all).replaceAll(""), whole, whole, 0);
    }

    private static Title match(Pattern pattern, Kind kind, String text, String all) {
        Matcher matcher = pattern.matcher(text);
        if (!matcher.matches()) return null;
        String number = matcher.group(2) != null ? matcher.group(2) : matcher.group(3);
        String before = EDGES.matcher(matcher.group(1)).replaceAll("");
        String base = SearchResultRanker.normalizeTitle(before);
        // 第四季 alone, or 12: that is the name.
        if (base.isEmpty()) return plain(all);
        return new Title(kind, before, base, SearchResultRanker.normalizeTitle(all), SearchResultRanker.seasonNumber(number));
    }
}
