package com.fongmi.android.tv.api;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import com.fongmi.android.tv.bean.Danmaku;

import org.junit.Test;

import java.util.ArrayList;
import java.util.List;

/** Names as search services and sources write them. The cases of before 3.9.0 are in DanmakuApiTest. */
public class DanmakuMatchTest {

    private static List<Danmaku> items(String... names) {
        List<Danmaku> items = new ArrayList<>();
        for (int i = 0; i < names.length; i++) items.add(Danmaku.from(names[i], "https://a.example/" + i));
        return items;
    }

    /** wanted: the place of the right one, or -1 for no danmaku. */
    private static void picks(String title, String episode, int wanted, String... names) {
        Danmaku picked = DanmakuMatch.pick(items(names), title, episode);
        assertEquals(title + " " + episode, wanted < 0 ? null : names[wanted], picked == null ? null : picked.getName());
    }

    @Test
    public void theNamedSeasonDecides() {
        String first = "人生切割术 第一季(2022)【电视剧】from renren - 【renren】 第05集", second = "人生切割术 第二季(2025)【电视剧】from renren - 【renren】 第05集";
        picks("人生切割术 第二季", "第05集", 1, first, second);
        picks("人生切割术", "S02E05.mkv", 1, first, second);
        picks("人生切割术 Season 2", "第05集", 1, first, second);
        picks("人生切割术", "第05集", 1, second, first);
        // Only another season has it, or it is not said which season it is.
        picks("人生切割术 第二季", "第05集", -1, first);
        picks("人生切割术 第二季", "第05集", -1, "人生切割术 第05集");
        picks("人生切割术", "第05集", -1, second);
        picks("人生切割术 第一季", "第05集", 0, "人生切割术 第05集");
        picks("某剧 第一季", "第5集", 0, "某剧 - 第5集 第二季度");
        picks("第一部分", "第5集", 0, "第一部分 - 第5集");
    }

    @Test
    public void aNumberAtTheEndOfATitleIsNoSeasonByItself() {
        picks("庆余年2", "第3集", 1, "庆余年(2019) - 第3集", "庆余年 第二季(2024) - 第3集");
        picks("庆余年 第二季", "第3集", 1, "庆余年(2019) - 第3集", "庆余年2(2024) - 第3集");
        picks("庆余年Ⅱ", "第3集", 1, "庆余年 第一季 - 第3集", "庆余年 第二季 - 第3集");
        picks("超级飞侠16", "第5集", 1, "超级飞侠 第一季 - 第5集", "超级飞侠 第十六季 - 第5集");
        picks("庆余年2", "第3集", -1, "庆余年 - 第3集");
        picks("战狼2", "正片", 1, "战狼(2015) - 正片", "战狼2(2017) - 正片");
        picks("战狼", "正片", -1, "战狼2(2017) - 正片");
        picks("战狼", "正片", -1, "战狼 2 - 正片");
        picks("24小时", "第2集", 1, "24小时 第1集", "24小时 第2集");
        picks("1917", "正片", 0, "1917(2019) - 正片");
    }

    @Test
    public void anotherShowIsLeftOutHoweverWellItsNumberFits() {
        picks("狂飙", "第5集", 1, "狂飙时刻 - 第5集", "狂飙 - 第5集");
        picks("狂飙", "第5集", -1, "狂飙时刻 - 第5集");
        picks("奔跑吧", "第3期", 1, "奔跑吧兄弟 第3期", "奔跑吧 第3期");
        picks("House", "E05", 1, "House of Cards - 第5集", "House - 第5集");
        picks("航海王 剧场版9", "正片", -1, "航海王 - 正片");
        // One that only adds words is taken when it is the only one of its kind.
        picks("三体", "第5集", 1, "三体 动画版 - 第5集", "三体(2023) - 第5集");
        picks("三体", "第5集", 0, "三体 动画版 - 第5集");
        picks("三体", "第5集", -1, "三体 动画版 - 第5集", "三体 电视剧版 - 第5集");
        // Names that cannot be compared are the API's own choice.
        picks("人生切割术", "第5集", 0, "Severance - 第5集");
        picks("某剧", "第5集", 1, "腾讯视频 第4集", "腾讯视频 第5集");
        picks("某剧", "第5集", 0, "腾讯视频 某剧 第5集", "爱奇艺 某剧 第5集");
    }

    @Test
    public void remakesAreToldApartByTheirYear() {
        picks("神雕侠侣(2006)", "第5集", 1, "神雕侠侣(1995) - 第5集", "神雕侠侣(2006) - 第5集");
        picks("神雕侠侣2006", "第5集", 1, "神雕侠侣(1995) - 第5集", "神雕侠侣(2006) - 第5集");
        picks("神雕侠侣(2006)", "第5集", -1, "神雕侠侣(1995) - 第5集");
        picks("神雕侠侣", "第5集", -1, "神雕侠侣(1995) - 第5集", "神雕侠侣(2006) - 第5集");
        // Platforms disagree by a year.
        picks("某剧(2024)", "第5集", 0, "某剧(2025) - 第5集");
    }

    @Test
    public void whatASourceAddsToATitleIsNotTheTitle() {
        picks("【国产剧】某剧[4K]更新至12集", "第5集", 1, "某剧 - 第4集", "某剧(2025)【电视剧】from qq - 【qq】 第5集");
        picks("某剧 国语版", "第5集", 0, "某剧 - 第5集");
        picks("《某剧》", "第5集", 0, "某剧 粤语版 - 第5集");
    }

    @Test
    public void halvesOfAnEpisodeAreNotEachOther() {
        picks("某综艺", "第3期下", 1, "某综艺(2026)【综艺】from qq - 【qq】 第3期上", "某综艺(2026)【综艺】from qq - 【qq】 第3期下");
        picks("某综艺", "第3期（下）", 1, "某综艺 - 第3期上：甲", "某综艺 - 第3期下：乙");
        picks("某综艺", "第3期下", -1, "某综艺 - 第3期上");
        // Nor when the titles cannot be compared.
        picks("", "第3期下", -1, "某综艺 - 第3期上");
        picks("某综艺", "第3期", 0, "某综艺 - 第3期上", "某综艺 - 第3期下");
        // The second half's time is not the whole's.
        picks("某综艺", "第3期", -1, "某综艺 - 第3期下");
        picks("某综艺", "第3期下", -1, "某综艺 - 第3期");
        picks("某综艺", "第3期", 0, "某综艺 - 第3期 下一站是你", "某综艺 - 第4期");
        picks("某片", "下集", 1, "某片 上集", "某片 下集");
    }

    @Test
    public void extraVersionsAreNoMainEpisodes() {
        picks("某综艺", "第3期", 1, "某综艺 - 第3期 加更版", "某综艺 - 第3期");
        picks("某综艺", "第3期加更", 1, "某综艺 - 第3期", "某综艺 - 第3期加更");
        picks("某综艺", "第3期下纯享版", 2, "某综艺 - 第3期下", "某综艺 - 第3期上纯享版", "某综艺 - 第3期下 纯享版");
        picks("某综艺", "先导片", 1, "某综艺 - 第1期", "某综艺 - 先导片");
        picks("某剧", "第3集", 1, "某剧 第3集预告", "某剧 第3集");
        picks("某剧", "第3集", -1, "某剧 预告片", "某剧 花絮");
        picks("某剧", "第5集", 1, "某剧番外篇(2025) - 第5集", "某剧(2025) - 第5集");
        for (String extra : new String[]{"番外1", "番外篇01", "SP1", "OVA1", "特别篇1", "预告01"}) picks("某剧", extra, -1, "某剧 - 第1集", "某剧 - 第2集");
        picks("某剧", "番外1", 1, "某剧 - 第1集", "某剧 - 番外1");
        picks("某剧", "番外第1集", 1, "某剧 第1集", "某剧 番外 第1集");
        picks("某剧", "特别篇1", 1, "某剧 - 第1集", "某剧 - SP1");
        picks("某剧", "第1集", -1, "某剧 番外 第1集");
        picks("某剧", "第5集", -1, "某剧 S00E05");
        // The words in an episode's or a show's own title.
        picks("某剧", "第5集", 0, "某剧 第5集 彩蛋大王来了");
        picks("某剧", "第5集", 1, "某剧 - 第4集", "某剧 - 第5集 剧情解说");
        picks("某动画", "第5集", 0, "某动画 - 第5话 GOSSIP SP");
        picks("幕后之王", "第3集", 0, "幕后之王(2018) - 第3集");
    }

    @Test
    public void anotherDayRulesOutTheSameNumber() {
        picks("某综艺", "第3期 20261129", -1, "某综艺 第3期 2026-11-22");
        picks("某综艺", "第3期 20261129", 1, "某综艺 第3期 2026-11-22", "某综艺 第3期 2026-11-29");
        picks("某综艺", "20261129期下", 1, "某综艺 2026-11-29期上", "某综艺 2026-11-29期下");
        picks("某综艺", "2026年1月5日", 0, "某综艺 2026年1月5日", "某综艺 2026年1月12日");
        picks("某综艺", "20261129期", 0, "某综艺 第十季 2026-11-29期");
    }

    @Test
    public void namesToldApartByANumberAloneAreEpisodes() {
        picks("某剧", "第03集", 2, "某剧 01", "某剧 02", "某剧 03");
        picks("某剧", "03", 2, "某剧_01", "某剧_02", "某剧_03");
        picks("某剧", "第9集", -1, "某剧 01", "某剧 02");
        picks("某剧", "第3集", -1, "某剧 01");
        picks("某剧", "第5集", 1, "04", "05");
        // Years are no episodes.
        picks("某片", "第3集", 0, "某片 (2019)", "某片 (2020)");
    }

    @Test
    public void theNumberOfADriveFileIsNotItsSizeOrItsSound() {
        Object[][] files = {{"第1季05", 5}, {"[05]某剧.mkv", 5}, {"某剧.05.国语.mkv", 5}, {"05.某剧2.mkv", 5}, {"某剧 12.mp4", 12}, {"第二季 08", 8},
                {"4K60帧", -1}, {"1080P", -1}, {"蓝光", -1}, {"[2.1G]某剧.S01E07.2160p.WEB-DL.H265.DDP5.1.mkv", 7}, {"12(1.2G)", 12}, {"12 1920x1080", 12},
                {"01_4K_HDR10.mkv", 1}, {"02_4K_60fps.mkv", 2}, {"1.51GB 02.mkv", 2}, {"02_4K_DDP5.1.mkv", 2}, {"5-1080P.mkv", 5}, {"E05v2.mkv", 5}};
        for (Object[] file : files) assertEquals((String) file[0], file[1], DanmakuMatch.wantedNumber((String) file[0]));
    }

    @Test
    public void anAddressIsNeverReadAsAName() {
        // Episode 5 by its address, which is all the bean has to answer with.
        Danmaku unnamed = Danmaku.from(null, "https://a.example/第5集/ep05");
        assertFalse(unnamed.isNamed());
        assertFalse(Danmaku.from("https://a.example/ep05").isNamed());
        assertFalse(Danmaku.from("/storage/ep05.xml").isNamed());
        Danmaku named = Danmaku.from("某剧 第5集", "https://a.example/x");
        assertEquals(named, DanmakuMatch.pick(List.of(unnamed, named), "某剧", "第5集"));
        assertNull(DanmakuMatch.show(List.of(unnamed), unnamed, "第5集"));
        assertEquals(new DanmakuName("", ""), DanmakuName.of(unnamed));
        assertEquals("found count=1 want=5 got=-", DanmakuApi.outcome(List.of(unnamed), unnamed, "第5集"));
    }

    @Test
    public void theNextEpisodeComesFromTheShowThatWasPicked() {
        List<Danmaku> fifth = items("某剧(2025) - 【qq】 第05集", "某剧之后(2024) - 【qq】 第05集", "某剧之后(2024) - 【qiyi】 第05集");
        DanmakuMatch.Show show = DanmakuMatch.show(fifth, fifth.get(2), "第5集");
        List<Danmaku> sixth = items("某剧(2025) - 【qq】 第06集", "某剧之后(2024) - 【qq】 第06集", "某剧之后(2024) - 【qiyi】 第06集");
        assertEquals("on the same platform", sixth.get(2), DanmakuMatch.follow(sixth, show, "第6集"));
        assertEquals("else the same show", sixth.get(1), DanmakuMatch.follow(sixth.subList(0, 2), show, "第6集"));
        // The show that was replaced by hand does not come back when the picked one has no such episode.
        assertNull(DanmakuMatch.follow(sixth.subList(0, 1), show, "第6集"));
        assertNull(DanmakuMatch.follow(fifth, show, "第6集"));
    }

    @Test
    public void aPickedShowIsFollowedWhateverItsNameSays() {
        // The titles do not agree, nor do the seasons, and the picked one is a 番外: the user knows.
        List<Danmaku> picked = items("另一个名字 第二季 番外 第05集");
        DanmakuMatch.Show show = DanmakuMatch.show(picked, picked.get(0), "第5集");
        List<Danmaku> next = items("另一个名字 第二季 番外 第06集", "某剧 第06集");
        assertEquals(next.get(0), DanmakuMatch.follow(next, show, "第6集"));
        // Numbers alone.
        List<Danmaku> bare = items("某剧 01", "某剧 02");
        assertEquals(bare.get(1), DanmakuMatch.follow(bare, DanmakuMatch.show(bare, bare.get(0), "第1集"), "第2集"));
    }

    @Test
    public void theListHasTheLikeliestFirstAndLeavesNoneOut() {
        List<Danmaku> items = items("某剧 第4集", "某剧 第5集预告", "狂飙 第5集", "某剧 第5集");
        assertEquals(List.of(items.get(3), items.get(0), items.get(1), items.get(2)), DanmakuMatch.order(items, "某剧", "第5集"));
        // Nothing fits: as the API has them.
        assertEquals(items, DanmakuMatch.order(items, "某剧", "第9集"));
    }

    @Test
    public void theSameEpisodeUnderAnotherName() {
        assertTrue(DanmakuMatch.sameEpisode("某剧", "第5集", "某剧", "第5集"));
        assertTrue(DanmakuMatch.sameEpisode("某剧", "第5集", "某剧[4K]", "05.mkv"));
        assertTrue(DanmakuMatch.sameEpisode("某片", "正片", "某片", "正片"));
        assertFalse(DanmakuMatch.sameEpisode("某剧", "第5集", "某剧", "第6集"));
        assertFalse(DanmakuMatch.sameEpisode("某综艺", "第5期上", "某综艺", "第5期下"));
        assertFalse(DanmakuMatch.sameEpisode("某剧 第一季", "第5集", "某剧 第二季", "第5集"));
        assertFalse(DanmakuMatch.sameEpisode("神雕侠侣(1995)", "第5集", "神雕侠侣(2006)", "第5集"));
        assertFalse(DanmakuMatch.sameEpisode("某片", "正片", "另一片", "正片"));
        assertFalse(DanmakuMatch.sameEpisode("某片", "国语", "某片", "花絮"));
        // Each line of a film has its own word for it, which says how it looks and sounds.
        for (String name : new String[]{"HD中字", "1080P", "4K 国语", "正片（粤语版）", "WEB-DL", "蓝光原画"}) assertTrue(name, DanmakuMatch.sameEpisode("某片", "正片", "某片", name));
        assertFalse(DanmakuMatch.sameEpisode("某合集", "战狼", "某合集", "流浪地球"));
        assertFalse(DanmakuMatch.sameEpisode("某片", "正片", "某片", "下集"));
        assertFalse(DanmakuMatch.sameEpisode("某剧", "蓝光", "某剧", "第5集"));
    }

    @Test
    public void oneTitleHoweverItIsDecorated() {
        for (String title : new String[]{"某剧 更新至12集", "某剧 4K", "某剧[4K]", "某剧 国语", "某剧 全40集", "【国产剧】某剧"}) assertEquals(title, DanmakuMatch.titleKey("某剧"), DanmakuMatch.titleKey(title));
        assertNotEquals(DanmakuMatch.titleKey("某剧"), DanmakuMatch.titleKey("某剧 第二季"));
        assertNotEquals(DanmakuMatch.titleKey("某剧"), DanmakuMatch.titleKey("某剧 番外篇"));
        assertNotNull(DanmakuMatch.titleKey(null));
    }

    @Test
    public void theListShowsShowEpisodeAndPlatform() {
        assertEquals(new DanmakuName("某剧 第二季(2025) 第05集 甲", "人人"), DanmakuName.of(Danmaku.from("某剧 第二季(2025)【电视剧】from renren - 【renren】 第05集 甲", "u")));
        assertEquals(new DanmakuName("第5集", "腾讯视频"), DanmakuName.of(Danmaku.from("【qq】第5集", "u")));
        assertEquals(new DanmakuName("某综艺 2026-11-29期", ""), DanmakuName.of(Danmaku.from("某综艺 2026-11-29期", "u")));
        assertEquals(new DanmakuName("Escape from New York", ""), DanmakuName.of(Danmaku.from("Escape from New York", "u")));
    }
}
