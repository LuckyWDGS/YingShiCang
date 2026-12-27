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
        return seasons(listing, films, false, id, name);
    }

    private static String seasons(SeasonListing listing, boolean films, boolean series, String id, String name) {
        SeasonTitles.Group group = listing.group(films, series, id, name, "");
        return group == null ? "none" : String.join(" ", group.seasons().stream().map(season -> season.number() + ":" + season.entry().id()).toList());
    }

    @Test
    public void twoVersionsOfOneSeriesHaveSeasonsOfTheirOwn() {
        SeasonListing listing = SeasonListing.of(List.of(title("old1", "流星花园", "全27集", "2001"), title("old2", "流星花园2", "全31集", "2002-11-11"), title("new1", "流星花园", "全49集", "2018")));
        assertEquals("none", seasons(listing, true, "new1", "流星花园"));
        // From one list, whichever of them asked for it.
        assertEquals("1:old1 2:old2", seasons(listing, true, "old1", "流星花园"));
        assertEquals("1:old1 2:old2", seasons(listing, true, "old2", "流星花园2"));
        assertEquals("not in the answer its year is not known", "none", seasons(listing, true, "elsewhere", "流星花园"));
        // Both versions with a second season: each its own, from either end.
        SeasonListing both = SeasonListing.of(List.of(title("old1", "流星花园", "全27集", "2001"), title("old2", "流星花园2", "全31集", "2002"), title("new1", "流星花园", "全49集", "2018"), title("new2", "流星花园第二季", "全40集", "2019")));
        assertEquals("1:new1 2:new2", seasons(both, true, "new1", "流星花园"));
        assertEquals("1:new1 2:new2", seasons(both, true, "new2", "流星花园第二季"));
        assertEquals("1:old1 2:old2", seasons(both, true, "old1", "流星花园"));
        assertEquals("1:old1 2:old2", seasons(both, true, "old2", "流星花园2"));
    }

    @Test
    public void theYearIsHeldAgainstTheNumberInTheGroup() {
        SeasonListing listing = SeasonListing.of(List.of(title("a", "代号", "全30集", "2018"), title("b", "代号2", "全20集", "2002"), title("c", "代号2第二季", "全20集", "2003")));
        assertEquals("none", seasons(listing, true, "a", "代号"));
        assertEquals("1:b 2:c", seasons(listing, true, "b", "代号2"));
    }

    @Test
    public void theFirstSeasonNeedsNoCountOfEpisodes() {
        SeasonListing listing = SeasonListing.of(List.of(title("a", "庆余年", "已完结", "2019"), title("b", "庆余年第二季", "4K", "2024")));
        assertEquals("1:a 2:b", seasons(listing, true, "a", "庆余年"));
        assertEquals("1:a 2:b", seasons(listing, true, "b", "庆余年第二季"));
    }

    @Test
    public void aSeriesKnownByItsEpisodesNeedsNoRemarks() {
        SeasonListing listing = SeasonListing.of(List.of(title("b", "欢乐颂2", "已完结", "2017"), title("c", "欢乐颂3", "全33集", "2022")));
        assertEquals("none", seasons(listing, true, "b", "欢乐颂2"));
        assertEquals("2:b 3:c", seasons(listing, true, true, "b", "欢乐颂2"));
    }

    @Test
    public void aFilmIsNoFirstSeason() {
        for (String remarks : new String[]{"HD", "HD国语", "BD1080P", "正片", "抢先版"}) {
            SeasonListing listing = SeasonListing.of(List.of(title("film", "唐人街探案", remarks, "2015"), title("web", "唐人街探案2", "全16集", "2024")));
            assertEquals(remarks, "none", seasons(listing, true, true, "web", "唐人街探案2"));
        }
        for (String remarks : new String[]{"4K HDR", "已完结", ""}) {
            SeasonListing listing = SeasonListing.of(List.of(title("a", "庆余年", remarks, "2019"), title("b", "庆余年第二季", "HD", "2024")));
            assertEquals(remarks, "1:a 2:b", seasons(listing, true, true, "b", "庆余年第二季"));
        }
    }

    @Test
    public void ofTwoVersionsTheOneWithoutAYearIsNearerThanOneFarAway() {
        SeasonListing listing = SeasonListing.of(List.of(title("us1", "纸牌屋", "全13集", ""), title("us2", "纸牌屋第二季", "全13集", "2014"), title("uk", "纸牌屋", "全4集", "1990")));
        assertEquals("1:us1 2:us2", seasons(listing, true, true, "us2", "纸牌屋第二季"));
    }

    @Test
    public void aLongAnswerIsJudgedAtOnce() {
        List<Vod> many = new java.util.ArrayList<>(List.of(title("own", "剧场", "全30集", "2030")));
        for (int i = 2; i < 100; i++) for (int k = 0; k < 5; k++) many.add(title("t" + i + "-" + k, "剧场" + i, "全20集", String.valueOf(1990 + i % 30)));
        long start = System.nanoTime();
        assertEquals("none", seasons(SeasonListing.of(many), true, "own", "剧场"));
        assertTrue((System.nanoTime() - start) / 1_000_000 < 2_000);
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
        assertEquals("nor from the second one", "none", seasons(listing, true, "w2", "战狼2"));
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
        assertFalse(empty.tells("a", empty.group(false, false, "a", "逆袭", "")));
        assertFalse(other.tells("a", other.group(false, false, "a", "逆袭", "")));
        assertTrue(season.tells("a", season.group(false, false, "a", "逆袭", "")));
        assertTrue(own.tells("a", null));
        assertNull(own.group(false, false, "a", "逆袭", ""));
    }
}
