package com.fongmi.android.tv.search;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import com.fongmi.android.tv.bean.Vod;

import org.junit.Test;

import java.util.List;

public class SeasonListingTest {

    private static final class Title extends Vod {
        private final String id, name, remarks, year;

        Title(String id, String name, String remarks, String year) {
            this.id = id;
            this.name = name;
            this.remarks = remarks;
            this.year = year;
        }

        @Override public String getId() { return id; }
        @Override public String getName() { return name; }
        @Override public String getRemarks() { return remarks; }
        @Override public String getYear() { return year; }
    }

    private static Vod title(String id, String name, String remarks, String year) {
        return new Title(id, name, remarks, year);
    }

    private static String seasons(SeasonListing listing, boolean films, String id, String name) {
        SeasonTitles.Group group = listing.group(films, id, name, "");
        return group == null ? "none" : String.join(" ", group.seasons().stream().map(season -> season.number() + ":" + season.entry().id()).toList());
    }

    @Test
    public void twoVersionsOfOneSeriesHaveSeasonsOfTheirOwn() {
        SeasonListing listing = SeasonListing.of(List.of(title("old1", "流星花园", "全27集", "2001"), title("old2", "流星花园2", "全31集", "2002-11-11"), title("new1", "流星花园", "全49集", "2018")));
        assertEquals("none", seasons(listing, true, "new1", "流星花园"));
        // From one list, whichever of them asked for it.
        assertEquals("1:old1 2:old2", seasons(listing, true, "old1", "流星花园"));
        assertEquals("1:old1 2:old2", seasons(listing, true, "old2", "流星花园2"));
        assertEquals("the year is not known", "1:elsewhere 2:old2", seasons(listing, true, "elsewhere", "流星花园"));
    }

    @Test
    public void aNameThatEndsInANumberHasSeasonsToo() {
        SeasonListing listing = SeasonListing.of(List.of(title("a", "重返90", "全30集", "2020"), title("b", "重返90第二季", "全20集", "2023")));
        assertEquals("1:a 2:b", seasons(listing, true, "a", "重返90"));
        assertEquals("1:a 2:b", seasons(listing, true, "b", "重返90第二季"));
    }

    @Test
    public void filmsAreNoSeasons() {
        SeasonListing listing = SeasonListing.of(List.of(title("w1", "战狼", "HD", "2015"), title("w2", "战狼2", "已完结", "2017")));
        assertEquals("none", seasons(listing, true, "w1", "战狼"));
        assertEquals("a source of short dramas has none", "1:w1 2:w2", seasons(listing, false, "w1", "战狼"));
    }

    @Test
    public void whatIsNoTitleIsNotTakenForASeason() {
        for (String id : new String[]{"", " ", "msearch:逆袭", "push://http://127.0.0.1/a"}) {
            SeasonListing listing = SeasonListing.of(List.of(title("a", "逆袭", "共80集", ""), title(id, "逆袭第二季", "共80集", "")));
            assertEquals(id, "none", seasons(listing, false, "a", "逆袭"));
        }
    }

    @Test
    public void anAnswerWithoutTheTitleTellsNothingUnlessASeasonIsInIt() {
        SeasonListing empty = SeasonListing.of(List.of()), other = SeasonListing.of(List.of(title("x", "别的剧", "共80集", ""))), season = SeasonListing.of(List.of(title("b", "逆袭第二季", "共80集", ""))), own = SeasonListing.of(List.of(title("a", "逆袭", "", "")));
        assertFalse(empty.tells("a", empty.group(false, "a", "逆袭", "")));
        assertFalse(other.tells("a", other.group(false, "a", "逆袭", "")));
        assertTrue(season.tells("a", season.group(false, "a", "逆袭", "")));
        assertTrue(own.tells("a", null));
        assertNull(own.group(false, "a", "逆袭", ""));
    }
}
