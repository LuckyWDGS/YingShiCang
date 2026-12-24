package com.fongmi.android.tv.discovery;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * The order of 电影筛选 / 电视筛选 cards (user 2026-11-22: the source filters looked broken: one source's old
 * films filled the first rows, 近期热度 ordered nothing, and each title came once per language version).
 * Sources that cannot sort by 热度 are ordered newest first, the sources then take turns, 首映时间 / 高分优先
 * sort the whole list, and versions of one title (language marks, the same film from several sources, which
 * these categories do not label) share one card. Pure Java: the runner supplies the fields.
 */
public final class SourceDiscoveryOrder {
    public interface Fields<T> {
        String title(T item);
        String year(T item);
        String score(T item);
    }

    private static final String MARK = "(?:粤|粵|粤语|粵語|粤配|粵配|国|國|国语|國語|普通话|普通話|国粤|國粵|国粤双语|國粵雙語"
            + "|双语|雙語|国配|國配|原声|原聲|英语|英語)(?:版)?";
    private static final Pattern LANGUAGE = Pattern.compile("\\s*[(（\\[【]\\s*" + MARK + "\\s*[)）\\]】]\\s*$");
    private static final Pattern CANTONESE = Pattern.compile("[(（\\[【]\\s*(?:粤|粵|粤语|粵語|粤配|粵配)(?:版)?\\s*[)）\\]】]\\s*$");
    private static final Pattern YEAR = Pattern.compile("(?<!\\d)(?:18|19|20)\\d{2}(?!\\d)");

    /**
     * A card with what tells whether two are the same title; year 0: none is known. Worked out once, where there is time
     * for it: a title is HTML to begin with, and several hundred of them on the main thread held it up just as the user
     * went into the cards.
     */
    public record Card<T>(T item, String base, int year, boolean cantonese) {
        static <T> Card<T> of(T item, Fields<T> fields) {
            String title = fields.title(item);
            return new Card<>(item, baseTitle(title), SourceDiscoveryOrder.year(fields.year(item)), SourceDiscoveryOrder.cantonese(title));
        }
    }

    private SourceDiscoveryOrder() {}

    /**
     * slots: each source's accepted cards in arrival order; byYear[i]: that source could not sort by 热度
     * itself, so its cards go newest first. sort: the selected 排序 value ("" or U 热度, R 首映时间, S 高分优先).
     */
    public static <T> List<Card<T>> order(List<List<T>> slots, boolean[] byYear, String sort, Fields<T> fields) {
        boolean heat = sort == null || sort.isEmpty() || sort.equals("U");
        List<List<T>> lists = new ArrayList<>();
        for (int i = 0; i < slots.size(); i++) {
            List<T> list = new ArrayList<>(slots.get(i));
            if (heat && i < byYear.length && byYear[i]) list.sort(newestFirst(fields));
            lists.add(list);
        }
        List<T> merged = new ArrayList<>();
        int count = lists.stream().mapToInt(List::size).max().orElse(0);
        for (int i = 0; i < count; i++) for (List<T> list : lists) if (i < list.size()) merged.add(list.get(i));
        if ("S".equals(sort)) merged.sort(Comparator.comparingDouble((T item) -> number(fields.score(item))).reversed());
        else if ("R".equals(sort)) merged.sort(newestFirst(fields));
        return dedupe(merged, fields);
    }

    /**
     * One card per title: the first position of the title is kept, showing a non-Cantonese version when there is one.
     * The card carries the title's year also when the version shown has none of its own.
     */
    static <T> List<Card<T>> dedupe(List<T> items, Fields<T> fields) {
        List<Card<T>> result = new ArrayList<>();
        Groups titles = new Groups();
        for (T item : items) {
            Card<T> card = Card.of(item, fields);
            int title = titles.of(card).number;
            if (title == result.size()) {
                result.add(card);
                continue;
            }
            Card<T> shown = result.get(title), chosen = shown.cantonese() && !card.cantonese() ? card : shown;
            result.set(title, new Card<>(chosen.item(), chosen.base(), shown.year() == 0 ? card.year() : shown.year(), chosen.cantonese()));
        }
        return result;
    }

    /**
     * Tells titles apart by name and year. A title met without a year takes that of the first version that has one:
     * standing for every year it hid the film of 2019 behind that of 1994 (2026-12-23, found in review).
     */
    static final class Groups {
        private final Map<String, List<Title>> byName = new HashMap<>();
        private int size;

        /** The card's title; a new one is added. */
        Title of(Card<?> card) {
            List<Title> titles = byName.computeIfAbsent(card.base(), name -> new ArrayList<>());
            for (Title title : titles) {
                if (card.year() != 0 && title.year != 0 && Math.abs(title.year - card.year()) > 1) continue;
                title.learn(card.year());
                return title;
            }
            Title title = new Title(size++, card.year());
            titles.add(title);
            return title;
        }

        /** Adds a card's title; false when it was met before. */
        boolean admit(Card<?> card) {
            int before = size;
            of(card);
            return size > before;
        }
    }

    /** One title: its number, counted from 0 in the order met, and the year its versions tell, 0 when none has. */
    static final class Title {
        final int number;
        private int year;

        Title(int number, int year) {
            this.number = number;
            this.year = year;
        }

        void learn(int year) {
            if (this.year == 0) this.year = year;
        }
    }

    /**
     * The list the page shows, kept where it is shown. Until the user is in the cards each batch replaces it; from
     * then on it only grows at its end. The last word is said here, right before a batch is drawn: one put in order
     * just before the user went into the cards used to arrive just after and moved them under the focus (2026-12-23,
     * read in the code).
     */
    public static final class Shown<T> {
        // Every version met since the list stands still, on screen or not, with its title.
        private final Map<T, Title> seen = new IdentityHashMap<>();
        private List<Card<T>> last = List.of();
        private List<T> items = List.of();
        private Groups groups;

        /** What to draw for a batch as order() gave it; settled: the user is in the cards, for good. */
        public List<T> accept(List<Card<T>> batch, boolean settled) {
            if (!settled) {
                last = batch;
                return items = batch.stream().map(Card::item).toList();
            }
            if (groups == null) {
                groups = new Groups();
                for (Card<T> card : last) seen.put(card.item(), groups.of(card));
            }
            // First the years that versions found since give the films on screen: without them a film of the same name from
            // another year is taken for the one there, and never comes (2026-12-23, found in review).
            for (Card<T> card : batch) {
                Title title = seen.get(card.item());
                if (title != null) title.learn(card.year());
            }
            List<T> added = new ArrayList<>();
            for (Card<T> card : batch) {
                if (seen.containsKey(card.item())) continue;
                int before = groups.size;
                seen.put(card.item(), groups.of(card));
                if (groups.size > before) added.add(card.item());
            }
            if (added.isEmpty()) return items;
            List<T> next = new ArrayList<>(items);
            next.addAll(added);
            return items = Collections.unmodifiableList(next);
        }
    }

    /** The title without trailing language marks such as (粤) or （国语）, case and spaces ignored. */
    public static String baseTitle(String title) {
        String value = title == null ? "" : title.trim();
        for (Matcher matcher = LANGUAGE.matcher(value); matcher.find(); matcher = LANGUAGE.matcher(value))
            value = value.substring(0, matcher.start()).trim();
        return value.replaceAll("\\s+", "").toLowerCase(Locale.ROOT);
    }

    static boolean cantonese(String title) {
        return title != null && CANTONESE.matcher(title.trim()).find();
    }

    static int year(String text) {
        Matcher matcher = YEAR.matcher(text == null ? "" : text);
        return matcher.find() ? Integer.parseInt(matcher.group()) : 0;
    }

    private static <T> Comparator<T> newestFirst(Fields<T> fields) {
        // Stable: equal years (and items without a year, which go last) keep the source's own order.
        return Comparator.comparingInt((T item) -> year(fields.year(item))).reversed();
    }

    private static double number(String text) {
        try { return Double.parseDouble(text == null ? "" : text.trim()); } catch (RuntimeException ignored) { return 0; }
    }
}
