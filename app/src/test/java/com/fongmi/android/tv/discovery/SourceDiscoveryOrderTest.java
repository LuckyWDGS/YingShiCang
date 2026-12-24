package com.fongmi.android.tv.discovery;

import org.junit.Test;
import java.util.List;
import static org.junit.Assert.*;

public class SourceDiscoveryOrderTest {
    private record Item(String title, String year, String score) {}
    private static final SourceDiscoveryOrder.Fields<Item> FIELDS = new SourceDiscoveryOrder.Fields<>() {
        @Override public String title(Item item) { return item.title(); }
        @Override public String year(Item item) { return item.year(); }
        @Override public String score(Item item) { return item.score(); }
    };
    private static Item item(String title, String year) { return new Item(title, year, ""); }
    private static Item scored(String title, String score) { return new Item(title, "", score); }
    private static SourceDiscoveryOrder.Card<Item> card(Item item) { return SourceDiscoveryOrder.Card.of(item, FIELDS); }
    private static List<SourceDiscoveryOrder.Card<Item>> batch(Item... items) { return List.of(items).stream().map(SourceDiscoveryOrderTest::card).toList(); }
    /** A batch as the page shows it before the user is in the cards. */
    private static List<Item> once(List<SourceDiscoveryOrder.Card<Item>> cards) { return new SourceDiscoveryOrder.Shown<Item>().accept(cards, false); }
    private static List<String> titles(List<SourceDiscoveryOrder.Card<Item>> cards) { return shown(once(cards)); }
    private static List<String> shown(List<Item> items) { return items.stream().map(Item::title).toList(); }

    @Test public void baseTitleDropsOnlyLanguageMarks() {
        String base = SourceDiscoveryOrder.baseTitle("出更二人组");
        for (String title : List.of("出更二人组(粤)", "出更二人组(普通话)", "出更二人组（國語）", "出更二人组 [粤语版]", "出更二人组【国粤】", "出更二人组(粤)(国语)"))
            assertEquals(title, base, SourceDiscoveryOrder.baseTitle(title));
        assertNotEquals(base, SourceDiscoveryOrder.baseTitle("出更二人组(上)"));
        assertNotEquals(SourceDiscoveryOrder.baseTitle("英雄"), SourceDiscoveryOrder.baseTitle("英雄(2024)"));
        assertEquals("phantom", SourceDiscoveryOrder.baseTitle(" Phan tom "));
    }

    @Test public void versionsOfOneTitleShareTheFirstPositionPreferringNonCantonese() {
        List<Item> items = List.of(item("智勇双妹唛(粤)", "1990"), item("妙探对讲机(粤)", "1991"), item("智勇双妹唛(普通话)", "1990"),
                item("妙探对讲机", ""), item("另一部", "2020"));
        assertEquals(List.of("智勇双妹唛(普通话)", "妙探对讲机", "另一部"), titles(batch(items.toArray(Item[]::new))));
        // Only Cantonese versions: the first one stays.
        assertEquals(List.of("A(粤)"), titles(batch(item("A(粤)", "2000"), item("A(粵語)", "2000"))));
    }

    @Test public void sameTitleFromDifferentYearsStaysSeparate() {
        List<Item> shown = once(batch(item("小妇人", "1994"), item("小妇人", "2019"), item("小妇人", "2020"), item("小妇人(国语)", "")));
        assertEquals(List.of("1994", "2019"), shown.stream().map(Item::year).toList());
        // The one of 2019 is a year from both others, which are two apart.
        assertEquals(List.of("2019", "2018"), once(batch(item("甲", "2019"), item("甲", "2020"), item("甲", "2018"))).stream().map(Item::year).toList());
    }

    /** A version without a year stood for the title in every year, and the other film never came to the screen. */
    @Test public void aVersionWithoutAYearDoesNotHideTheFilmOfAnotherYear() {
        Item cantonese = item("小妇人(粤)", "1994"), mandarin = item("小妇人(国语)", ""), other = item("小妇人", "2019");
        for (List<Item> source : List.of(List.of(cantonese, mandarin, other), List.of(mandarin, cantonese, other))) {
            List<SourceDiscoveryOrder.Card<Item>> ordered = SourceDiscoveryOrder.order(List.of(source), new boolean[]{false}, "", FIELDS);
            assertEquals(List.of("小妇人(国语)", "小妇人"), titles(ordered));
            // As the runner hands it on, before and after the user goes into the cards.
            SourceDiscoveryOrder.Shown<Item> shown = new SourceDiscoveryOrder.Shown<>();
            assertEquals(List.of("小妇人(国语)", "小妇人"), shown(shown.accept(ordered, false)));
            assertEquals(List.of("小妇人(国语)", "小妇人"), shown(shown.accept(ordered, true)));
            // A third one that comes in later is a film of its own; another version of one on screen is not.
            assertEquals(List.of("小妇人(国语)", "小妇人", "小妇人"),
                    shown(shown.accept(batch(item("小妇人", "1949"), item("小妇人(国语)", "1994"), item("小妇人", "2020")), true)));
        }
        // The other way round: the film of 2019 is appended when only the one of 1994 was on screen.
        SourceDiscoveryOrder.Shown<Item> shown = new SourceDiscoveryOrder.Shown<>();
        shown.accept(SourceDiscoveryOrder.order(List.of(List.of(cantonese, mandarin)), new boolean[]{false}, "", FIELDS), false);
        assertEquals(List.of("小妇人(国语)", "小妇人"), shown(shown.accept(batch(other), true)));
    }

    /** On screen without a year; a version found later tells it, and only then the film of another year comes in. */
    @Test public void theYearOfAFilmOnScreenCanComeLater() {
        Item mandarin = item("小妇人(国语)", ""), cantonese = item("小妇人(粤)", "1994"), other = item("小妇人", "2019");
        // Wherever the order of the last batch puts the other film: the one on screen knows its year by now.
        for (List<Item> last : List.of(List.of(mandarin, cantonese, other), List.of(mandarin, other, cantonese), List.of(other, mandarin, cantonese))) {
            SourceDiscoveryOrder.Shown<Item> shown = new SourceDiscoveryOrder.Shown<>();
            assertEquals(List.of(mandarin), shown.accept(batch(mandarin), false));
            assertEquals(List.of(mandarin), shown.accept(batch(mandarin, cantonese), true));
            assertEquals(List.of(mandarin, other), shown.accept(batch(last.toArray(Item[]::new)), true));
        }
    }

    /** Sources that answer in any order, films of one name, the user in the cards from some batch on: none is lost, none twice. */
    @Test public void noFilmIsLostOrMovedHoweverTheVersionsArrive() {
        java.util.Random random = new java.util.Random(20261223);
        String[] years = {"", "1994", "1995", "1996", "2019"}, marks = {"", "(国语)", "(粤)"};
        for (int round = 0; round < 3000; round++) {
            SourceDiscoveryOrder.Shown<Item> shown = new SourceDiscoveryOrder.Shown<>();
            List<Item> versions = new java.util.ArrayList<>(), before = List.of();
            int still = 1 + random.nextInt(4);
            for (int step = 0; step < 6; step++) {
                for (int i = random.nextInt(3); i >= 0; i--) versions.add(item("甲" + marks[random.nextInt(3)], years[random.nextInt(5)]));
                java.util.Collections.shuffle(versions, random);
                List<Item> now = shown.accept(batch(versions.toArray(Item[]::new)), step >= still);
                if (step >= still) assertEquals("what is on screen stays", before, now.subList(0, before.size()));
                java.util.TreeSet<Integer> known = new java.util.TreeSet<>();
                for (Item version : versions) if (!version.year().isEmpty()) known.add(Integer.parseInt(version.year()));
                // At least as many cards as it takes when each stands for two years running, at most one for each year.
                int least = 0, until = 0;
                for (int year : known) if (year > until) { least++; until = year + 1; }
                assertTrue(known + " " + now, now.size() >= Math.max(1, least) && now.size() <= Math.max(1, known.size()));
                before = now;
            }
        }
    }

    @Test public void heatOrdersSourcesWithoutTheirOwnSortNewestFirstThenTakesTurns() {
        List<Item> oldFirst = List.of(item("老1", "1990"), item("新1", "2025"), item("无年份", ""), item("中1", "2010"));
        List<Item> sorted = List.of(item("热A", "2001"), item("热B", "2024"));
        List<SourceDiscoveryOrder.Card<Item>> result = SourceDiscoveryOrder.order(List.of(oldFirst, sorted), new boolean[]{true, false}, "U", FIELDS);
        assertEquals(List.of("新1", "热A", "中1", "热B", "老1", "无年份"), titles(result));
        // The default selection ("") is 近期热度 too.
        assertEquals(titles(result), titles(SourceDiscoveryOrder.order(List.of(oldFirst, sorted), new boolean[]{true, false}, "", FIELDS)));
    }

    @Test public void releaseAndScoreSortTheWholeList() {
        List<Item> a = List.of(item("a1", "2000"), item("a2", "2023"));
        List<Item> b = List.of(item("b1", "2025"), item("b2", ""));
        assertEquals(List.of("b1", "a2", "a1", "b2"), titles(SourceDiscoveryOrder.order(List.of(a, b), new boolean[]{true, true}, "R", FIELDS)));
        List<Item> s1 = List.of(scored("x", "7.1"), scored("y", ""));
        List<Item> s2 = List.of(scored("z", "9.0"), scored("w", "8.2"));
        assertEquals(List.of("z", "w", "x", "y"), titles(SourceDiscoveryOrder.order(List.of(s1, s2), new boolean[]{true, true}, "S", FIELDS)));
    }

    @Test public void duplicatesAcrossSourcesAreMergedAfterOrdering() {
        List<Item> a = List.of(item("同一部", "2024"), item("甲", "2023"));
        List<Item> b = List.of(item("同一部(国语)", "2024"), item("乙", "2022"));
        assertEquals(List.of("同一部", "甲", "乙"), titles(SourceDiscoveryOrder.order(List.of(a, b), new boolean[]{false, false}, "U", FIELDS)));
    }

    @Test public void eachTitleHasOneCard() {
        // The last one, without a year, is taken for one of them.
        assertEquals(List.of("皆大欢喜古装版(普通话)", "皆大欢喜时装版(粤)", "皆大欢喜古装版"), titles(batch(item("皆大欢喜古装版(粤)", "2001"),
                item("皆大欢喜古装版(普通话)", "2001"), item("皆大欢喜时装版(粤)", "2003"), item("皆大欢喜古装版", "2015"), item("皆大欢喜古装版", ""))));
    }

    @Test public void eachBatchReplacesTheListUntilTheUserIsInTheCards() {
        SourceDiscoveryOrder.Shown<Item> shown = new SourceDiscoveryOrder.Shown<>();
        Item low = scored("低分", "6.0"), high = scored("高分", "9.0"), middle = scored("中分", "8.0");
        assertEquals(List.of("低分"), shown(shown.accept(batch(low), false)));
        assertEquals(List.of("高分", "低分"), shown(shown.accept(batch(high, low), false)));
        // Put in order before the user went into the cards, drawn after: what is on screen stays where it is.
        assertEquals(List.of("高分", "低分", "中分"), shown(shown.accept(batch(high, middle, low), true)));
        // So do later batches, whose own order never knew of it.
        Item best = scored("最高分", "9.9");
        assertEquals(List.of("高分", "低分", "中分", "最高分"), shown(shown.accept(batch(best, high, middle, low), true)));
        assertEquals(List.of("高分", "低分", "中分", "最高分"), shown(shown.accept(batch(best, high, middle, low), true)));
    }

    @Test public void aVersionOfATitleOnScreenIsNotAppended() {
        SourceDiscoveryOrder.Shown<Item> shown = new SourceDiscoveryOrder.Shown<>();
        Item cantonese = item("出更二人组(粤)", "2001"), mandarin = item("出更二人组(国语)", "2001"), other = item("出更二人组", "2015");
        assertEquals(List.of("出更二人组(粤)"), shown(shown.accept(batch(cantonese), false)));
        // The batch prefers the version that is not Cantonese; on screen the title is there already.
        assertEquals(List.of("出更二人组(粤)", "出更二人组"), shown(shown.accept(batch(mandarin, other), true)));
    }
}
