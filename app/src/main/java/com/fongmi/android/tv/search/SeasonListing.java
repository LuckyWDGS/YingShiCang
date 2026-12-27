package com.fongmi.android.tv.search;

import com.fongmi.android.tv.api.config.VodConfig;
import com.fongmi.android.tv.bean.Vod;
import com.fongmi.android.tv.resource.ResourceHealth;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * What a source answered to the name of a title, for the page's row of seasons and for the reminder. Kept whole: which of it
 * are seasons depends on the title that asks, since two versions of a series go by one name.
 */
public record SeasonListing(List<Item> items) {

    private static final Pattern YEAR = Pattern.compile("(?:19|20)[0-9]{2}");
    // Ids that lead to a search or to what a phone pushes, not to a title of the source.
    private static final Pattern ELSEWHERE = Pattern.compile("^(?:msearch:|push://)");

    /** year: 0 when the source does not say. */
    public record Item(SeasonTitles.Entry entry, int year) {
    }

    public static SeasonListing of(List<Vod> answer) {
        long revision = VodConfig.getDiscoveryRevision();
        return new SeasonListing(answer.stream()
                .filter(item -> ResourceHealth.isSearchCard(item) && !ELSEWHERE.matcher(item.getId()).find() && !ResourceHealth.isFiltered(revision, item.getSiteKey(), item.getId()))
                .map(item -> new Item(new SeasonTitles.Entry(item.getId(), item.getName(), item.getPic(), SeasonTitles.isCounted(item.getRemarks())), year(item.getYear()))).toList());
    }

    private static int year(String text) {
        Matcher year = YEAR.matcher(text == null ? "" : text);
        return year.find() ? Integer.parseInt(year.group()) : 0;
    }

    private List<SeasonTitles.Entry> entries() {
        return items.stream().map(Item::entry).toList();
    }

    /** With the title that is open in it by the more telling of its two names. */
    public SeasonListing with(String id, String name, String pic) {
        List<SeasonTitles.Entry> entries = SeasonTitles.with(entries(), id, name, pic);
        List<Item> result = new ArrayList<>();
        for (int i = 0; i < entries.size(); i++) result.add(new Item(entries.get(i), i < items.size() ? items.get(i).year() : 0));
        return new SeasonListing(List.copyOf(result));
    }

    /**
     * The seasons the title is one of, or null. films: the source has films as well, so that only what can be a series counts
     * (SeasonTitles.isSerial), and nothing older than the season before it: 流星花园2 (2002) follows no 流星花园 of 2018. That
     * is judged by the title's own year, so it has to be in the answer there.
     */
    public SeasonTitles.Group group(boolean films, String id, String name, String pic) {
        SeasonListing all = with(id, name, pic);
        if (!films) return SeasonTitles.group(id, all.entries());
        if (!has(id)) return null;
        Item own = all.items().stream().filter(item -> item.entry().id().equals(id)).findFirst().orElseThrow();
        // 战狼2 with nothing that calls it a series: 战狼 is no first season of it either.
        if (!SeasonTitles.isSerial(own.entry())) return null;
        List<Item> left = new ArrayList<>(all.items());
        left.removeIf(item -> item != own && !SeasonTitles.isSerial(item.entry()));
        // Of two titles for one season the first is taken: that of the version nearer in time.
        left.sort(Comparator.comparingInt(item -> item == own ? -1 : item.year() == 0 || own.year() == 0 ? 1000 : Math.abs(item.year() - own.year())));
        while (true) {
            SeasonTitles.Group group = SeasonTitles.group(id, left.stream().map(Item::entry).toList());
            if (group == null || !left.removeIf(item -> isOutOfOrder(item, own, group))) return group;
        }
    }

    /** By the numbers the seasons have in the group, not by those their names seem to tell. */
    private static boolean isOutOfOrder(Item item, Item own, SeasonTitles.Group group) {
        if (item.year() == 0 || own.year() == 0) return false;
        for (SeasonTitles.Season season : group.seasons())
            if (season.entry().id().equals(item.entry().id())) return Integer.signum(item.year() - own.year()) * Integer.signum(season.number() - group.open().number()) < 0;
        return false;
    }

    public boolean has(String id) {
        return items.stream().anyMatch(item -> item.entry().id().equals(id));
    }

    /** Whether the answer says something of the title: one that lacks it, and has no season of it, may lack anything. */
    public boolean tells(String id, SeasonTitles.Group group) {
        return group != null || has(id);
    }
}
