package com.fongmi.android.tv.search;

import com.fongmi.android.tv.api.config.VodConfig;
import com.fongmi.android.tv.bean.Vod;
import com.fongmi.android.tv.resource.ResourceHealth;

import java.util.ArrayList;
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
     * The seasons the title is one of, or null. films: the source has films as well, so that only what is said to be a
     * series counts (SeasonTitles.isSerial), and nothing older than the season before it: 流星花园2 (2002) follows no
     * 流星花园 of 2018.
     */
    public SeasonTitles.Group group(boolean films, String id, String name, String pic) {
        SeasonListing all = with(id, name, pic);
        if (!films) return SeasonTitles.group(id, all.entries());
        Item own = all.items().stream().filter(item -> item.entry().id().equals(id)).findFirst().orElseThrow();
        List<String> names = all.entries().stream().map(SeasonTitles.Entry::name).toList();
        int number = SeasonTitles.number(own.entry().name(), names);
        return SeasonTitles.group(id, all.items().stream().filter(item -> item == own
                || SeasonTitles.isSerial(item.entry()) && isInOrder(SeasonTitles.number(item.entry().name(), names), item.year(), number, own.year())).map(Item::entry).toList());
    }

    private static boolean isInOrder(int number, int year, int ownNumber, int ownYear) {
        return year == 0 || ownYear == 0 || Integer.signum(year - ownYear) * Integer.signum(number - ownNumber) >= 0;
    }

    /** Whether the answer says something of the title: one that lacks it, and has no season of it, may lack anything. */
    public boolean tells(String id, SeasonTitles.Group group) {
        return group != null || items.stream().anyMatch(item -> item.entry().id().equals(id));
    }
}
