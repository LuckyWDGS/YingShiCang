package com.fongmi.android.tv.search;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.util.ArrayList;
import java.util.List;

/** The titles of 2026-12-26 are what the source of 短剧漫剧 listed on LDPlayer that day. */
public class SeasonTitlesTest {

    /** The numbers of the seasons for the title that is open, the open one in brackets; "none" without a row. */
    private static String seasons(String open, String... others) {
        List<SeasonTitles.Entry> entries = new ArrayList<>();
        entries.add(entry("open", open, ""));
        for (int i = 0; i < others.length; i++) entries.add(entry("" + i, others[i], ""));
        return describe(SeasonTitles.group("open", entries));
    }

    private static String describe(SeasonTitles.Group group) {
        if (group == null) return "none";
        StringBuilder text = new StringBuilder();
        for (SeasonTitles.Season season : group.seasons()) text.append(season == group.open() ? "[" + season.number() + "]" : season.number()).append(' ');
        return text.toString().trim();
    }

    private static SeasonTitles.Entry entry(String id, String name, String remarks) {
        return new SeasonTitles.Entry(id, name, "", SeasonTitles.isCounted(remarks));
    }

    private static String ids(SeasonTitles.Group group) {
        return String.join(" ", group.seasons().stream().map(season -> season.entry().id()).toList());
    }

    // As the source listed them.

    @Test
    public void aTitleWithoutNumberIsNoSeasonBesideOneThatSaysItIsTheFirst() {
        List<SeasonTitles.Entry> entries = List.of(
                entry("up", "反向拿捏", ""),
                entry("s2", "反向拿捏第2季", "共120集"),
                entry("s1", "反向拿捏第1季", "共126集"),
                entry("s4", "反向拿捏第4季", "共112集"),
                entry("s3", "反向拿捏第3季", "共110集"),
                entry("x", "穿越妯娌太飒了！《反向拿捏：和闺蜜穿七零》", "共80集"));
        assertEquals("1 [2] 3 4", describe(SeasonTitles.group("s2", entries)));
        assertEquals("s1 s2 s3 s4", ids(SeasonTitles.group("s2", entries)));
        assertEquals("[1] 2 3 4", describe(SeasonTitles.group("s1", entries)));
        assertFalse(SeasonTitles.group("s4", entries).hasNext());
        assertEquals("the upload does not know its place", "none", describe(SeasonTitles.group("up", entries)));
        assertEquals("none", describe(SeasonTitles.group("x", entries)));
    }

    @Test
    public void aNumberAtTheEndIsASeasonAmongOthersOfThatName() {
        assertEquals("1 2 [3]", seasons("蜜梨传3", "蜜梨传1", "蜜梨传2"));
        assertEquals("[1] 2 3", seasons("蜜梨传1", "蜜梨传3", "蜜梨传2"));
        assertEquals("none", seasons("蜜梨传3"));
        assertEquals("蜜梨传", SeasonTitles.keyword("蜜梨传3"));
    }

    @Test
    public void aTitleWithoutNumberIsTheFirstSeason() {
        String paragraph = "她本是红尘里最不起眼的一个，谁知卿本红尘却相宜，一朝入宫步步惊心，且看她如何在深宫之中步步为营，最终翻身";
        List<SeasonTitles.Entry> entries = List.of(
                entry("p", paragraph, ""),
                entry("s1", "卿本红尘却相宜", "共103集"),
                entry("s3", "卿本红尘却相宜第三季", "更新至20集"),
                entry("s2", "卿本红尘却相宜 第二季", "共115集"));
        assertEquals("[1] 2 3", describe(SeasonTitles.group("s1", entries)));
        assertEquals("s1 s2 s3", ids(SeasonTitles.group("s3", entries)));
        assertEquals("none", describe(SeasonTitles.group("p", entries)));
        assertEquals("a paragraph is not searched for", "", SeasonTitles.keyword(paragraph));
    }

    @Test
    public void twoTitlesOfOneNameAreNotTakenForSeasons() {
        List<SeasonTitles.Entry> entries = List.of(entry("a", "极品皇太子", "共81集"), entry("b", "极品皇太子", "共93集"));
        assertEquals("none", describe(SeasonTitles.group("a", entries)));
        assertEquals("none", describe(SeasonTitles.group("b", entries)));
        // Opened from the list in which the source calls it by its season.
        List<SeasonTitles.Entry> told = SeasonTitles.with(entries, "b", "极品皇太子第2季", "");
        assertEquals("1 [2]", describe(SeasonTitles.group("b", told)));
        assertEquals("a b", ids(SeasonTitles.group("b", told)));
        assertEquals("and the first one knows of it from then on", "[1] 2", describe(SeasonTitles.group("a", SeasonTitles.with(told, "a", "极品皇太子", ""))));
    }

    @Test
    public void theSeasonAfterAColonIsOne() {
        assertEquals("[1] 2", seasons("持械入宋：第一季", "持械入宋：第二季"));
        assertEquals("[1] 2", seasons("持械入宋：第一季", "持械入宋第二季"));
        assertEquals("持械入宋", SeasonTitles.keyword("持械入宋：第一季"));
    }

    // The forms of a season.

    @Test
    public void everyFormOfASeasonIsRead() {
        for (String second : new String[]{"逆袭第2季", "逆袭第二季", "逆袭 第 2 季", "逆袭第02季", "逆袭第２季", "逆袭第二部", "逆袭第2部", "逆袭第两季",
                "逆袭S2", "逆袭 s02", "逆袭Season 2", "逆袭 Season 2！", "逆袭 season2", "逆袭2", "逆袭 2", "逆袭（二）", "逆袭(2)", "逆袭（2）", "《逆袭》第二季", "逆襲第二季", "逆袭第二季！"}) {
            assertEquals(second, "1 [2]", seasons(second, "逆袭"));
            assertEquals(second, "[1] 2", seasons("逆袭", second));
            assertEquals(second, "逆袭", SeasonTitles.keyword(second));
            assertEquals(second, SeasonTitles.base("逆袭"), SeasonTitles.base(second));
        }
    }

    @Test
    public void numbersAboveTenAreRead() {
        assertEquals("1 [10] 11 12 20 21", seasons("剑来第十季", "剑来第一季", "剑来第十一季", "剑来第12季", "剑来第二十季", "剑来第二十一季"));
    }

    @Test
    public void whatIsNotASeasonIsNotRead() {
        for (String other : new String[]{"逆袭第一部分", "逆袭第2集", "逆袭第二季：重逢", "逆袭第2季番外", "逆袭之第二季的她", "我的逆袭第二季", "逆袭第1-2季", "逆袭第一二季",
                "逆袭第0季", "逆袭第100季", "逆袭2050", "逆袭1921", "逆袭24小时", "逆袭：第二春", "逆袭第二次", "逆袭 7-11", "逆袭3.5", "逆袭PS2", "逆袭 全2季", "逆袭上部", "逆袭2%", "逆袭²", "逆袭2℃", "《逆袭第二季》", "《逆袭2》"})
            assertEquals(other, "none", seasons("逆袭", other));
    }

    @Test
    public void aFilmAfterAFilmIsNoSeason() {
        for (String[] film : new String[][]{{"战狼2", "HD国语"}, {"战狼2", ""}, {"战狼2", null}, {"战狼2", "已完结"}, {"哈利·波特第二部", "蓝光"}, {"战狼", "正片"}, {"流浪地球2", "9.2"}, {"换季", "HD"}, {"战狼全集", "全集"}})
            assertFalse(film[0], SeasonTitles.isSerial(entry(film[0], film[0], film[1])));
        for (String[] series : new String[][]{{"庆余年第二季", "4K"}, {"庆余年 第二季！", null}, {"Friends Season 2", ""}, {"欢乐颂2", "全42集"}, {"欢乐颂2", "更新至20集"}, {"庆余年第二部", "36集全"}})
            assertTrue(series[0], SeasonTitles.isSerial(entry(series[0], series[0], series[1])));
    }

    @Test
    public void theNumberOfATitleIsReadAmongTheOthers() {
        assertEquals(1, SeasonTitles.number("庆余年", List.of("庆余年", "庆余年第二季")));
        assertEquals(2, SeasonTitles.number("庆余年第二季", List.of("庆余年", "庆余年第二季")));
        assertEquals(3, SeasonTitles.number("蜜梨传3", List.of("蜜梨传", "蜜梨传2")));
        assertEquals(1, SeasonTitles.number("重返90", List.of("重返90", "重返90第二季")));
        assertEquals("alone the number can be of the name", 1, SeasonTitles.numberAlone("重返90"));
        assertEquals(2, SeasonTitles.numberAlone("庆余年第二季"));
        assertEquals(1, SeasonTitles.numberAlone(null));
    }

    // Numbers that belong to the name.

    @Test
    public void namesWithNumbersAreNames() {
        for (String name : new String[]{"三十而已", "1921", "24小时", "重生之我是9527", "末世2050", "第一次当爹就上手", "第一部分", "十二生肖", "2012末日", "开局3个亿",
                "九九八十一", "7-11", "3.14", "第四季", "12", "S2", "一年一度", "零下30度", "九千岁", "我在八零当后妈", "100天后分手"}) {
            assertEquals(name, "none", seasons(name));
            assertEquals(name, "none", seasons(name, "别的剧", "别的剧第二季", "三十", "第一", "末世", "重生之我是"));
            assertEquals("its seasons are seasons of the whole name", "[1] 2", seasons(name, name + "第二季"));
        }
        for (String name : new String[]{"三十而已", "1921", "24小时", "重生之我是9527", "末世2050", "第一次当爹就上手", "第一部分"})
            assertEquals(name, SeasonTitles.keyword(name));
    }

    @Test
    public void aTwoDigitNumberNeedsTheSeasonBeforeIt() {
        assertEquals("none", seasons("重返90", "重返"));
        assertEquals("none", seasons("重返", "重返90"));
        assertEquals("none", seasons("房间18", "房间", "房间（18）"));
        assertEquals("[1] 2 3", seasons("猎场", "猎场2", "猎场10", "猎场3"));
    }

    @Test
    public void aBareNumberNeedsTheSeasonBeforeItToo() {
        // Names of people and things, not the ninth season of anything.
        assertEquals("none", seasons("代号9", "代号"));
        assertEquals("none", seasons("代号", "代号9"));
        assertEquals("none", seasons("代号9", "代号7"));
        assertEquals("none", seasons("特工A7", "特工A"));
        assertEquals("none", seasons("迈巴赫", "迈巴赫S8", "迈巴赫S6"));
        assertEquals("none", seasons("玩家（八）", "玩家"));
        assertEquals("[1] 2 3", seasons("蜜梨传", "蜜梨传2", "蜜梨传3", "蜜梨传5"));
        assertEquals("2 [3]", seasons("蜜梨传3", "蜜梨传2"));
        assertEquals("1 [2] 3", seasons("机甲S2", "机甲S1", "机甲S3"));
        assertEquals("told in words it needs none", "1 [3]", seasons("代号第三季", "代号"));
        // Told by one of the two titles it has, whichever of them is taken.
        assertEquals("1 [3]", seasons("代号3", "代号", "代号第三季"));
        List<SeasonTitles.Entry> entries = List.of(entry("1", "代号", ""), entry("3", "代号第三季", ""), entry("3b", "代号3", "共80集"));
        assertEquals("1 3b", ids(SeasonTitles.group("1", entries)));
    }

    @Test
    public void theSourceIsAskedInItsOwnWriting() {
        // It looks for the letters it has: with a half-width ： or ， in the question it may find nothing.
        assertEquals("一品布衣：开局救下落难女", SeasonTitles.keyword("一品布衣：开局救下落难女2"));
        assertEquals("十八岁太奶奶驾到，重整家族荣耀", SeasonTitles.keyword("十八岁太奶奶驾到，重整家族荣耀 第二部"));
        assertEquals("什么？我成了女帝", SeasonTitles.keyword("什么？我成了女帝！第二季"));
        assertEquals("等等……别走", SeasonTitles.keyword(" 等等……别走（２）"));
        assertEquals("一品布衣：开局救下落难女", SeasonTitles.keyword("一品布衣：开局救下落难女"));
        assertEquals("compared it is one name all the same", SeasonTitles.base("一品布衣:开局救下落难女"), SeasonTitles.base("一品布衣：开局救下落难女2"));
    }

    @Test
    public void aNameThatEndsInANumberHasSeasonsOfItsOwn() {
        assertEquals("[1] 2", seasons("重返90", "重返90第二季", "重返"));
        assertEquals("1 [2]", seasons("重返90第二季", "重返90"));
        assertEquals("1 [2]", seasons("1921 第二季", "1921"));
        assertEquals("1921", SeasonTitles.keyword("1921 第二季"));
        assertEquals("归途S2 is not called 归途2", "1 [2] 3", seasons("归途S2", "归途S1", "归途S3", "归途2第二季"));
        assertEquals("another season of 代号2 says that 2 is of the name", "[1] 2", seasons("代号2", "代号", "代号3", "代号2第二季"));
    }

    /** Listed twice under two numbers, the same title would follow itself without end. */
    @Test
    public void aTitleListedTwiceStandsOnce() {
        List<SeasonTitles.Entry> entries = List.of(entry("a", "归途第一季", ""), entry("b", "归途第二季", ""), entry("a", "归途第三季", ""), entry("b", "归途第四季", ""));
        assertEquals("[1] 2", describe(SeasonTitles.group("a", entries)));
        assertEquals("1 [2]", describe(SeasonTitles.group("b", entries)));
        entries = List.of(entry("a", "归途第一季", ""), entry("b", "归途", ""), entry("b", "归途第二季", ""), entry("c", "归途第三季", ""));
        assertEquals("by the name that tells the season", "[1] 2 3", describe(SeasonTitles.group("a", entries)));
    }

    // Two titles for one season.

    @Test
    public void theTitleWithACountIsTakenThenTheFirst() {
        List<SeasonTitles.Entry> entries = List.of(
                entry("1", "逆袭第1季", "共80集"),
                entry("2a", "逆袭第2季", "热播"),
                entry("2b", "逆袭第二季", "更新至20集"),
                entry("2c", "逆袭2", "共90集"),
                entry("3a", "逆袭第3季", ""),
                entry("3b", "逆袭第三季", ""));
        assertEquals("1 2b 3a", ids(SeasonTitles.group("1", entries)));
        assertEquals("the open one is always itself", "1 2a 3a", ids(SeasonTitles.group("2a", entries)));
        assertEquals("1 2b 3b", ids(SeasonTitles.group("3b", entries)));
    }

    @Test
    public void theFirstSeasonWithoutANumberIsTheOneWithACount() {
        List<SeasonTitles.Entry> entries = List.of(entry("a", "逆袭", ""), entry("b", "逆袭", "全80集"), entry("c", "逆袭第二季", "全80集"));
        assertEquals("b c", ids(SeasonTitles.group("c", entries)));
        assertEquals("a c", ids(SeasonTitles.group("a", entries)));
    }

    @Test
    public void aGapStaysAGap() {
        assertEquals("[1] 3", seasons("逆袭第一季", "逆袭第三季"));
    }

    @Test
    public void countsAreEpisodes() {
        for (String remarks : new String[]{"共126集", "更新至20集", "全 80 集", "80集全"}) assertTrue(remarks, SeasonTitles.isCounted(remarks));
        for (String remarks : new String[]{"", "热播", "8.5", "第一季", null}) assertFalse("" + remarks, SeasonTitles.isCounted(remarks));
    }

    @Test
    public void theNameThatTellsTheSeasonIsKept() {
        assertEquals("极品皇太子第2季", SeasonTitles.telling("极品皇太子", "极品皇太子第2季"));
        assertEquals("极品皇太子第2季", SeasonTitles.telling("极品皇太子第2季", "极品皇太子"));
        assertEquals("蜜梨传2", SeasonTitles.telling("蜜梨传", "蜜梨传2"));
        assertEquals("another title says nothing of this one", "极品皇太子", SeasonTitles.telling("极品皇太子", "反向拿捏第2季"));
        assertEquals("极品皇太子第3季", SeasonTitles.telling("极品皇太子第3季", "极品皇太子第2季"));
        assertEquals("", SeasonTitles.telling("", "极品皇太子第2季"));
    }

    @Test
    public void aTitleTheSourceDidNotListStandsBesideTheOthers() {
        List<SeasonTitles.Entry> listed = List.of(entry("1", "逆袭第1季", "共80集"), entry("3", "逆袭第3季", "共80集"));
        SeasonTitles.Group group = SeasonTitles.group("2", SeasonTitles.with(listed, "2", "逆袭第2季", ""));
        assertEquals("1 [2] 3", describe(group));
        assertEquals("none", describe(SeasonTitles.group("2", listed)));
        assertEquals("", SeasonTitles.keyword(null));
        assertEquals("none", seasons(""));
    }
}
