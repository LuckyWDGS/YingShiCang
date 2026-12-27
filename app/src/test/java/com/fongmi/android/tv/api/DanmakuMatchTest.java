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

    /** What the user picked for an episode of a title. */
    private static DanmakuMatch.Show show(List<Danmaku> items, Danmaku item, String title, String episode) {
        return DanmakuMatch.show(items, item, title, episode);
    }

    /** The first of these names was picked for an episode; of the others, wanted is the one the next episode takes, -1 for none. */
    private static void follows(String title, String episode, String picked, String next, int wanted, String... names) {
        List<Danmaku> before = items(picked), items = items(names);
        Danmaku found = DanmakuMatch.follow(items, show(before, before.get(0), title, episode), next);
        assertEquals(picked + " for " + title + " " + episode + ", then " + next, wanted < 0 ? null : names[wanted], found == null ? null : found.getName());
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
    public void aSeasonInBracketsIsOne() {
        picks("逆袭（二）", "第1集", 1, "逆袭（一） - 第1集", "逆袭（二） - 第1集");
        picks("逆袭（二）", "第1集", 1, "逆袭 - 第1集", "逆袭（二）[4K] 第1集");
        picks("逆袭（二） 4K", "第1集", 1, "逆袭（一） 第1集", "逆袭 第二季(2024) - 第1集");
        picks("逆袭（二）", "逆袭（二） 第1集.mkv", 1, "逆袭（一） 第1集", "逆袭（二） 第1集");
        picks("逆袭（二）", "第1集", -1, "逆袭（一） - 第1集");
        picks("逆袭（二）", "正片", 0, "逆袭（二）");
        picks("某剧", "第40集", 0, "某剧 第40集 大结局（二）");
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
    public void namesAsUsersHaveThem() {
        picks("狂飆", "第05集", 0, "狂飙 第05集");
        picks("庆余年2", "S02E03.mkv", 0, "庆余年 第二季 第03集");
        picks("流浪地球2", "正片", 0, "流浪地球2正片");
        picks("繁花", "第2集 2023-12-27", 1, "繁花 第1集 2023-12-27", "繁花 第2集 2023-12-27");
        // It is not said which season it is.
        picks("庆余年 第二季", "第5集", -1, "庆余年 第05集");
        picks("白夜追凶", "05", 1, "白夜追凶 第4集", "白夜追凶 第5集");
        picks("甄嬛传", "第十三集", 1, "甄嬛传 第3集", "甄嬛传 第13集");
        picks("三体", "EP07", 1, "三体 第6集", "三体 第7集");
        picks("长相思 第二季", "S02E05", 1, "长相思 第一季 第5集", "长相思 第二季 第5集");
        picks("开端", "[1.51GB]02_4K_HDR.mkv", 1, "开端 第1集", "开端 第2集");
        picks("名侦探柯南", "第1102话", 1, "名侦探柯南 第1101话", "名侦探柯南 第1102话");
        picks("雪中悍刀行", "03.mkv", 1, "雪中悍刀行 第2集", "雪中悍刀行 第3集");
        picks("斗罗大陆", "第100集", 1, "斗罗大陆 第10集", "斗罗大陆 第100集");
        picks("我在他乡挺好的", "第 03 集", 1, "我在他乡挺好的 第2集", "我在他乡挺好的 第3集");
        picks("24小时", "E02", 1, "24小时 第1集", "24小时 第2集");
        picks("战狼2", "HD中字", 0, "战狼2(2017) - 正片");
        picks("大明王朝1566", "第6集", 1, "大明王朝1566 第5集", "大明王朝1566 第6集");
        picks("奔跑吧", "第3期下", 1, "奔跑吧 第3期上", "奔跑吧 第3期下");
        picks("快乐大本营", "20201107期", 1, "快乐大本营 2020-10-31", "快乐大本营 2020-11-07");
        picks("庆余年Ⅱ", "第3集", 1, "庆余年 第一季 第3集", "庆余年 第二季 第3集");
    }

    @Test
    public void traditionalAndSimplifiedCharactersAreTheSame() {
        picks("狂飙", "第05集", 0, "狂飆 第05話");
        assertTrue(DanmakuMatch.sameEpisode("狂飆", "第5集", "狂飙", "05"));
        assertEquals(DanmakuMatch.titleKey("狂飙"), DanmakuMatch.titleKey("狂飆"));
        List<Danmaku> fifth = items("另一部戲(2024) 第05集");
        DanmakuMatch.Show show = show(fifth, fifth.get(0), "", "第5集");
        List<Danmaku> sixth = items("另一部戏(2024) 第06集");
        assertEquals(sixth.get(0), DanmakuMatch.follow(sixth, show, "第6集"));
        // Shown as it came.
        assertEquals("另一部戲(2024) 第05集", DanmakuName.of(fifth.get(0)).text());
    }

    @Test
    public void aSeasonSaidByTheTitleAndTheFileIsOneSeason() {
        picks("庆余年2", "S01E03.mkv", -1, "庆余年 第二季 第03集");
        picks("庆余年2", "S02E03.mkv", 1, "庆余年2 第02集", "庆余年2 第03集");
        picks("庆余年 第二季", "第03集", 0, "庆余年2 S02E03");
        assertTrue(DanmakuMatch.sameEpisode("庆余年2", "第03集", "庆余年2", "S02E03.mkv"));
        assertFalse(DanmakuMatch.sameEpisode("庆余年2", "第03集", "庆余年2", "S03E03.mkv"));
        assertFalse(DanmakuMatch.sameEpisode("庆余年2", "S01E03.mkv", "庆余年2", "S02E03.mkv"));
        // The end of a longer number is no season.
        picks("超级飞侠12", "S02E03.mkv", -1, "超级飞侠12 第03集");
    }

    @Test
    public void whatAFilmsVersionIsCalledBehindItsTitle() {
        for (String name : new String[]{"流浪地球2国语", "流浪地球2 粤语版", "流浪地球2完整版", "流浪地球2HD中字", "流浪地球2(2023)正片"}) picks("流浪地球2", "正片", 0, name);
        picks("狂飙", "正片", -1, "狂飙时刻");
        picks("流浪地球2", "正片", -1, "流浪地球正片");
        // The end of a word is none.
        picks("Cats", "正片", 1, "Ca", "Cats");
    }

    @Test
    public void anotherNumberOnTheSameDayIsAnotherEpisode() {
        picks("繁花", "第3集 2023-12-27", -1, "繁花 第1集 2023-12-27", "繁花 第2集 2023-12-27");
        // Where one of the two has none, the day decides.
        picks("某综艺", "第3期 20261129", 1, "某综艺 2026-11-22", "某综艺 2026-11-29");
        picks("某综艺", "20261129期", 1, "某综艺 第2期 2026-11-22", "某综艺 第3期 2026-11-29");
    }

    @Test
    public void halvesOfAnEpisodeAreNotEachOther() {
        picks("某综艺", "第3期下半场", 1, "某综艺 第3期上半场", "某综艺 第3期下半场");
        picks("某综艺", "第3期（下）", 1, "某综艺 第3期 上半", "某综艺 第3期 下半");
        picks("某综艺", "第3期", 2, "某综艺 第3期下半场", "某综艺 第3期上半场纯享版", "某综艺 第3期");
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
        picks("某场比赛", "下半场", 1, "某场比赛 上半场", "某场比赛 下半场");
        // A film of that name is no half.
        picks("下半场", "正片", 0, "下半场(2019) - 正片");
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
        assertNull(show(List.of(unnamed), unnamed, "", "第5集"));
        assertEquals(new DanmakuName("", ""), DanmakuName.of(unnamed));
        assertEquals("found count=1 want=5 got=-", DanmakuApi.outcome(List.of(unnamed), unnamed, "第5集"));
    }

    @Test
    public void theNextEpisodeComesFromTheShowThatWasPicked() {
        List<Danmaku> fifth = items("某剧(2025) - 【qq】 第05集", "某剧之后(2024) - 【qq】 第05集", "某剧之后(2024) - 【qiyi】 第05集");
        DanmakuMatch.Show show = show(fifth, fifth.get(2), "", "第5集");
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
        DanmakuMatch.Show show = show(picked, picked.get(0), "", "第5集");
        List<Danmaku> next = items("另一个名字 第二季 番外 第06集", "某剧 第06集");
        assertEquals(next.get(0), DanmakuMatch.follow(next, show, "第6集"));
        // Numbers alone.
        List<Danmaku> bare = items("某剧 01", "某剧 02");
        assertEquals(bare.get(1), DanmakuMatch.follow(bare, show(bare, bare.get(0), "", "第1集"), "第2集"));
    }

    @Test
    public void theListHasTheLikeliestFirstAndLeavesNoneOut() {
        List<Danmaku> items = items("某剧 第4集", "某剧 第5集预告", "狂飙 第5集", "某剧 第5集");
        assertEquals(List.of(items.get(3), items.get(1), items.get(2), items.get(0)), order(items, "某剧", "第5集"));
        // Nothing fits: as the API has them.
        assertEquals(items, order(items, "某剧", "第9集"));
    }

    private static List<Danmaku> order(List<Danmaku> items, String title, String episode) {
        return DanmakuMatch.order(items, DanmakuMatch.pick(items, title, episode), title, episode);
    }

    /** What automatic takes, this episode of the show, this episode of others, the rest. */
    @Test
    public void thisEpisodeOfOtherShowsComesBeforeOtherEpisodesOfThisOne() {
        List<Danmaku> items = items("某剧 第1集", "某剧 第2集", "狂飙 第5集", "某剧 第5集【qq】", "某剧 第6集", "某剧 第二季 第5集", "某剧 第5集【qiyi】", "狂飙 第1集");
        List<Danmaku> wanted = new ArrayList<>();
        for (int i : new int[]{3, 6, 2, 5, 0, 1, 4, 7}) wanted.add(items.get(i));
        assertEquals(wanted, order(items, "某剧", "第5集"));
        // The show followed from the episode before goes first, whatever the title says.
        wanted.remove(items.get(2));
        wanted.add(0, items.get(2));
        assertEquals(wanted, DanmakuMatch.order(items, items.get(2), "某剧", "第5集"));
        // Automatic takes none.
        items = items("某剧 第1集", "某剧 第二季 第5集", "狂飙 第4集", "狂飙 第5集");
        assertEquals(List.of(items.get(1), items.get(3), items.get(0), items.get(2)), order(items, "某剧", "第5集"));
        // By its day, and a film by its title.
        items = items("某综艺 2026-11-22", "别的综艺 2026-11-29", "某综艺 2026-11-29");
        assertEquals(List.of(items.get(2), items.get(1), items.get(0)), order(items, "某综艺", "20261129期"));
        items = items("战狼(2015) - 正片", "战狼2(2017) - 正片", "战狼2 花絮", "战狼2 国语");
        assertEquals(List.of(items.get(1), items.get(3), items.get(0), items.get(2)), order(items, "战狼2", "正片"));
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
        // The first season often goes unnamed.
        assertTrue(DanmakuMatch.sameEpisode("狂飙", "第05集", "狂飙", "S01E05.mkv"));
        assertTrue(DanmakuMatch.sameEpisode("某剧", "第5集", "某剧 第一季", "第5集"));
        assertFalse(DanmakuMatch.sameEpisode("某剧", "第5集", "某剧", "S02E05.mkv"));
        assertFalse(DanmakuMatch.sameEpisode("某综艺", "第3期上半场", "某综艺", "第3期下半场"));
        assertTrue(DanmakuMatch.sameEpisode("某综艺", "第3期上半场", "某综艺", "第3期（上）"));
    }

    @Test
    public void aNumberGuessedFromANameIsNoProofByItself() {
        String[][] others = {{"战狼2", "流浪地球2"}, {"战狼2.mkv", "流浪地球2.1080P.mkv"}, {"战狼2", "第2集"}, {"战狼2", "02.mkv"}, {"01 战狼.mkv", "01 流浪地球.mkv"}, {"007大破量子危机", "007大破天幕杀机"}};
        for (String[] two : others) {
            assertFalse(two[0] + " " + two[1], DanmakuMatch.sameEpisode("电影合集", two[0], "电影合集", two[1]));
            assertFalse(two[1] + " " + two[0], DanmakuMatch.sameEpisode("电影合集", two[1], "电影合集", two[0]));
        }
        String[][] same = {{"战狼2.mkv", "战狼2 国语 4K.mkv"}, {"[1.51GB]02_4K_HDR.mkv", "02.mkv"}, {"某剧 12.mp4", "第12集"}, {"[05]某剧.mkv", "05"}, {"05 大结局.mkv", "第5集"}, {"番外1", "番外篇01"}, {"某剧.Some.Show.12.1080P.mkv", "12.mkv"},
                {"05.1080p.H264.AAC.mkv", "05.2160p.HEVC.DDP5.1.mkv"}, {"05 4K高码率.mkv", "05 内嵌中字.mkv"}, {"05.HDR.DV.mkv", "05.HQ.mkv"}, {"05.简体.mp4", "05.繁體.mp4"}};
        for (String[] two : same) assertTrue(two[0] + " " + two[1], DanmakuMatch.sameEpisode("某剧", two[0], "某剧[4K]", two[1]));
    }

    @Test
    public void anAddressIsNoTitle() {
        for (String said : new String[]{"https://media.example/movie.mp4?token=secret", "看这个 http://a.example/1", "/storage/emulated/0/Movies/某片 第5集.mkv", "D:\\电影\\某片.mkv", "d:/x.mkv",
                "content://media/external/video/5", "content:某片", "file:/sdcard/某片.mkv", "magnet:?xt=urn:btih:00&dn=某片", "ed2k://|file|某片|", "thunder://QUFodHRw", "tvbus://1", "p2p:abc/1",
                "\\\\nas\\某片.mkv", "https%3A%2F%2Fa.example%2F1", "movie.mp4?token=secret", "192.168.1.5:8080/1.mkv"}) assertTrue(said, DanmakuMatch.isAddress(said));
        for (String said : new String[]{"某剧", "Re:从零开始的异世界生活", "CSI: 犯罪现场", "CSI:NY", "Fate/Zero", "Fate:Zero", "9-1-1", "Who? What?", "2001太空漫游", "S.W.A.T.", "第5集 A/B", "[1.51GB]02_4K_HDR.mkv", "某剧.S01E07.2160p.mkv",
                "20:30 某节目", "1/2的魔法", "", "神雕侠侣(2006)"}) assertFalse(said, DanmakuMatch.isAddress(said));
        assertFalse(DanmakuMatch.isAddress(null));
        // Its digits are no episode either.
        assertEquals(-1, DanmakuMatch.wantedNumber("https://media.example/v/05.mp4"));
        assertFalse(DanmakuMatch.sameEpisode("https://a.example/1", "正片", "https://a.example/2", "正片"));
        assertFalse(DanmakuMatch.sameEpisode("推送", "https://a.example/05", "推送", "https://a.example/5"));
        assertTrue(DanmakuMatch.sameEpisode("https://a.example/1", "https://a.example/1", "https://a.example/1", "https://a.example/1"));
    }

    /** Traditional characters are made simplified before anything is read: the patterns must not name one that goes away with it. */
    @Test
    public void thePatternsAreInSimplifiedCharacters() throws Exception {
        for (java.lang.reflect.Field field : DanmakuMatch.class.getDeclaredFields()) {
            if (field.getType() != java.util.regex.Pattern.class) continue;
            field.setAccessible(true);
            String pattern = field.get(null).toString().replace("话話", "话");
            assertEquals(field.getName(), pattern, com.github.catvod.utils.Trans.t2s(false, pattern));
        }
    }

    @Test
    public void oneTitleHoweverItIsDecorated() {
        for (String title : new String[]{"某剧 更新至12集", "某剧 4K", "某剧[4K]", "某剧 国语", "某剧 全40集", "【国产剧】某剧"}) assertEquals(title, DanmakuMatch.titleKey("某剧"), DanmakuMatch.titleKey(title));
        assertNotEquals(DanmakuMatch.titleKey("某剧"), DanmakuMatch.titleKey("某剧 第二季"));
        assertNotEquals(DanmakuMatch.titleKey("某剧"), DanmakuMatch.titleKey("某剧 番外篇"));
        assertNotEquals(DanmakuMatch.titleKey("逆袭（一）"), DanmakuMatch.titleKey("逆袭（二）"));
        assertEquals(DanmakuMatch.titleKey("逆袭 第二季"), DanmakuMatch.titleKey("逆袭（二）"));
        assertNotNull(DanmakuMatch.titleKey(null));
        // The year is told apart when both say one, and platforms disagree by one.
        assertTrue(DanmakuMatch.titleKey("神雕侠侣(2006)").is(DanmakuMatch.titleKey("神雕侠侣")));
        assertTrue(DanmakuMatch.titleKey("某剧(2024)").is(DanmakuMatch.titleKey("某剧(2025)[4K]")));
        assertFalse(DanmakuMatch.titleKey("神雕侠侣(2006)").is(DanmakuMatch.titleKey("神雕侠侣(1995)")));
        assertFalse(DanmakuMatch.titleKey("某剧").is(DanmakuMatch.titleKey("别的")));
    }

    @Test
    public void theListShowsShowEpisodeAndPlatform() {
        assertEquals(new DanmakuName("某剧 第二季(2025) 第05集 甲", "人人"), DanmakuName.of(Danmaku.from("某剧 第二季(2025)【电视剧】from renren - 【renren】 第05集 甲", "u")));
        assertEquals(new DanmakuName("第5集", "腾讯视频"), DanmakuName.of(Danmaku.from("【qq】第5集", "u")));
        assertEquals(new DanmakuName("某综艺 2026-11-29期", ""), DanmakuName.of(Danmaku.from("某综艺 2026-11-29期", "u")));
        assertEquals(new DanmakuName("Escape from New York", ""), DanmakuName.of(Danmaku.from("Escape from New York", "u")));
    }

    /** astra's third review: S02 of a title that ends with a 2 was taken for the number in the title. */
    @Test
    public void aSeasonThatIsToldIsNeverTheNumberOfTheTitle() {
        picks("家有儿女2", "S01E12.mkv", -1, "家有儿女2 S02E12");
        picks("家有儿女2", "S01E12.mkv", 1, "家有儿女2 S02E12", "家有儿女2 第12集");
        picks("大宋少年志2", "S02E03.mkv", -1, "大宋少年志2 S01E03");
        picks("大宋少年志2", "S02E03.mkv", 1, "大宋少年志2 S01E03", "大宋少年志2 S02E03");
        picks("大宋少年志2 第一季", "第3集", -1, "大宋少年志 第二季 第3集");
        picks("大宋少年志 第二季", "第3集", -1, "大宋少年志2 S01E03");
        picks("神雕侠侣2006", "S01E05.mkv", -1, "神雕侠侣(2006) 第二季 第5集");
        assertFalse(DanmakuMatch.sameEpisode("少年派2", "少年派2.S01E03.mkv", "少年派2", "少年派2.S02E03.mkv"));
        assertFalse(DanmakuMatch.sameEpisode("少年派2 第一季", "第3集", "少年派2 第二季", "第3集"));
        // The first or the second: nothing says which.
        picks("家有儿女2", "第12集", -1, "家有儿女2 S01E12", "家有儿女2 S02E12");
        // Where none is told, or the same, they are one.
        picks("大宋少年志2", "S02E03.mkv", 0, "大宋少年志 第二季 第3集");
        picks("大宋少年志2", "S02E03.mkv", 0, "大宋少年志2 第3集");
        picks("大宋少年志2", "第3集", 0, "大宋少年志2 S02E03");
        picks("大宋少年志 第二季", "第3集", 0, "大宋少年志2 第3集");
        picks("超级飞侠12", "S12E03.mkv", 0, "超级飞侠12 第3集");
        assertTrue(DanmakuMatch.sameEpisode("少年派2", "第3集", "少年派2", "少年派2.S02E03.mkv"));
        assertEquals(DanmakuMatch.titleKey("少年派2"), DanmakuMatch.titleKey("少年派2 第二季"));
    }

    @Test
    public void theSeasonThatPlaysGoesBeforeAPickThatNamesNone() {
        follows("西部世界", "S01E05.mkv", "西部世界 第5集", "S02E06.mkv", -1, "西部世界 第一季 第6集");
        follows("西部世界", "S01E05.mkv", "西部世界 第5集", "S02E06.mkv", -1, "西部世界 第6集");
        follows("西部世界", "第5集", "西部世界 第5集", "S02E06.mkv", 1, "西部世界 第一季 第6集", "西部世界 第二季 第6集");
        follows("西部世界", "S01E05.mkv", "西部世界 第5集", "S01E06.mkv", 0, "西部世界 第6集");
        follows("西部世界", "S01E05.mkv", "西部世界 第5集", "第6集", 0, "西部世界 第一季 第6集");
        // Picked for the second one, it is the second as long as nothing says otherwise.
        follows("西部世界", "S02E05.mkv", "西部世界 第5集", "S02E06.mkv", 1, "西部世界 第一季 第6集", "西部世界 第6集");
        follows("西部世界", "S02E05.mkv", "西部世界 第5集", "第6集", 1, "西部世界 第一季 第6集", "西部世界 第6集");
        follows("西部世界", "S02E05.mkv", "西部世界 第5集", "S01E06.mkv", -1, "西部世界 第6集");
        follows("西部世界 第二季", "第5集", "西部世界 第5集", "第6集", -1, "西部世界 第一季 第6集");
        follows("西部世界 第二季", "第5集", "西部世界 第5集", "第6集", 1, "西部世界 第一季 第6集", "西部世界 第6集");
        // A pick that names its season is the user's word for the title's.
        follows("西部世界 第二季", "第5集", "西部世界 第一季 第5集", "第6集", 1, "西部世界 第二季 第6集", "西部世界 第一季 第6集");
        follows("庆余年2", "S02E05.mkv", "庆余年2 第5集", "S02E06.mkv", 0, "庆余年2 第6集");
    }

    /** Files say S01 of whatever they are: the season picked for that one goes for the others of it. */
    @Test
    public void aPickOfAnotherSeasonThanTheFilesSayIsTheUsersWord() {
        String[] sixth = {"唐朝诡事录 第一季 第6集", "唐朝诡事录 第6集", "唐朝诡事录 第二季 第6集"};
        follows("唐朝诡事录之西行", "S01E05.mkv", "唐朝诡事录 第二季 第5集", "S01E06.mkv", 2, sixth);
        follows("唐朝诡事录之西行", "S01E05.mkv", "唐朝诡事录 第二季 第5集", "第6集", 2, sixth);
        follows("唐朝诡事录之西行", "第5集", "唐朝诡事录 第二季 第5集", "S01E06.mkv", 2, sixth);
        follows("唐朝诡事录之西行", "S01E05.mkv", "唐朝诡事录 第二季 第5集", "S01E06.mkv", -1, sixth[0], sixth[1]);
        follows("唐朝诡事录之西行", "S01E05.mkv", "唐朝诡事录 第二季 第5集", "S02E06.mkv", -1, sixth);
        follows("怪奇物语", "第5集", "怪奇物语 第四季 第5集", "S04E06.mkv", 1, "怪奇物语 第一季 第6集", "怪奇物语 第四季 第6集");
    }

    @Test
    public void halfAndNumberAreReadWhereverTheDateStands() {
        picks("声生不息", "第4期下半场 2025-01-18", 1, "声生不息 第4期上半场 2025-01-18", "声生不息 第4期下半场 2025-01-18");
        picks("萌探探探案", "第2期下半场 2024-06-01", -1, "萌探探探案 第2期上半场 2024-06-01");
        picks("声生不息", "2025-01-18 第4期下", 1, "声生不息 2025-01-18 第4期上", "声生不息 2025-01-18 第4期下");
        picks("声生不息", "第4期 2025-01-18 下半场", 1, "声生不息 第4期 2025-01-18 上半场", "声生不息 第4期 2025-01-18 下半场");
        picks("声生不息", "2025-01-18下半场 第4期", 1, "声生不息 2025-01-18上半场 第4期", "声生不息 2025-01-18下半场 第4期");
        picks("声生不息", "下半场 2025-01-18", 1, "声生不息 上半场 2025-01-18", "声生不息 下半场 2025-01-18");
        picks("声生不息", "下半场 2025-01-18", -1, "声生不息 上半场 2025-01-18");
        picks("声生不息", "第4期 谁来了（下） 2025-01-18", 1, "声生不息 第4期 谁来了（上） 2025-01-18", "声生不息 第4期 谁来了（下） 2025-01-18");
        picks("乘风2024", "第3期 2024年05月03日下", 1, "乘风2024 第3期上 20240503", "乘风2024 第3期下 20240503");
        picks("乘风2024", "20240503(第3期)", 1, "乘风2024 20240503(第2期)", "乘风2024 20240503(第3期)");
        // An extra version beside the date is one too.
        picks("声生不息", "第4期 2025-01-18", 1, "声生不息 第4期加更版 2025-01-18", "声生不息 第4期 2025-01-18");
        picks("声生不息", "第4期加更 2025-01-18", 1, "声生不息 第4期 2025-01-18", "声生不息 第4期 加更版 2025-01-18");
        picks("声生不息", "2025-01-18", -1, "声生不息 番外1 2025-01-18");
        // What comes between them is the episode's own title.
        picks("声生不息", "第4期 2025-01-18", 0, "声生不息 第4期 上海站 2025-01-18");
        assertFalse(DanmakuMatch.sameEpisode("声生不息", "第4期上半场 2025-01-18", "声生不息", "第4期下半场 2025-01-18"));
        assertTrue(DanmakuMatch.sameEpisode("声生不息", "第4期下半场 2025-01-18", "声生不息", "2025-01-18 第4期（下）"));
        assertEquals("the day is no episode", -1, DanmakuMatch.wantedNumber("20231227集"));
    }

    @Test
    public void theNumberOfAFilmInACollectionIsNoEpisode() {
        String[] listed = {"电影合集 第1集", "电影合集 第2集", "电影合集 第3集"};
        for (String film : new String[]{"唐人街探案2", "唐人街探案2.mkv", "唐人街探案 2", "【唐人街探案】2.mkv", "Wolf.Warrior.2.2017.1080p.mkv", "Oceans.12.2004.mkv", "速度与激情 10.mkv", "战狼"}) {
            picks("电影合集", film, -1, listed);
            picks("电影合集", film, -1, listed[0]);
        }
        // Its place in the collection is one.
        picks("电影合集", "02.mkv", 1, listed);
        picks("电影合集", "02 战狼2.mkv", 1, listed);
        // A film's own number is not its first or second episode either.
        picks("战狼2", "战狼2.mkv", -1, "战狼2 第2集", "战狼2 第3集");
        picks("战狼2", "战狼2.2017.4K.mkv", 0, "战狼2(2017) - 正片");
        // Files of a series, with the title, another one or none.
        picks("狂飙", "The.Knockout.12.2160p.mkv", 1, "狂飙 第2集", "狂飙 第12集");
        picks("狂飙", "狂飙5.mp4", 1, "狂飙 第4集", "狂飙 第5集");
        picks("海贼王", "航海王1100.mkv", 1, "海贼王 第1099集", "海贼王 第1100集");
        picks("庆余年2", "庆余年2.12.mkv", 1, "庆余年2 第2集", "庆余年2 第12集");
        picks("庆余年2", "庆余年2 5.mkv", 1, "庆余年2 第2集", "庆余年2 第5集");
        picks("24小时", "24小时 5.mkv", 1, "24小时 第24集", "24小时 第5集");
        picks("24小时3", "【24小时】21.mkv", 1, "24小时3 第24集", "24小时3 第21集");
        picks("9-1-1", "9-1-1 14.mkv", 1, "9-1-1 第9集", "9-1-1 第14集");
        picks("葬送的芙莉莲", "[字幕组][12][1080P][简日内嵌].mkv", 1, "葬送的芙莉莲 第1话", "葬送的芙莉莲 第12话");
        picks("葬送的芙莉莲", "[Sub] Sousou no Frieren - 07 [1080p].mkv", 1, "葬送的芙莉莲 第10话", "葬送的芙莉莲 第7话");
    }

    @Test
    public void theOnlyWordsOfANameAreKeptWhereverTheyStand() {
        String[][] others = {{"【战狼】2.mkv", "【流浪地球】2.mkv"}, {"[战狼][2].mkv", "[流浪地球][2].mkv"}, {"(战狼)2.4K.mkv", "(流浪地球)2.4K.mkv"}, {"【战狼】2.mkv", "战狼.mkv"}, {"战狼2 上.mkv", "战狼2 下.mkv"}};
        for (String[] two : others) {
            assertFalse(two[0] + " " + two[1], DanmakuMatch.sameEpisode("电影合集", two[0], "电影合集", two[1]));
            assertFalse(two[1] + " " + two[0], DanmakuMatch.sameEpisode("电影合集", two[1], "电影合集", two[0]));
        }
        String[][] same = {{"【战狼】2.mkv", "战狼2 4K.mkv"}, {"流浪地球2.mkv", "流浪地球2 国配.mkv"}, {"[字幕组][12][1080P].mkv", "第12集"}, {"【电影天堂】05.mkv", "05"}, {"12(完).mkv", "12.mkv"}};
        for (String[] two : same) assertTrue(two[0] + " " + two[1], DanmakuMatch.sameEpisode("电影合集", two[0], "电影合集", two[1]));
        // The file of the film itself, beside a line that only says how it looks.
        assertTrue(DanmakuMatch.sameEpisode("战狼2", "战狼2.2017.2160p.mkv", "战狼2[4K]", "正片"));
        assertFalse(DanmakuMatch.sameEpisode("战狼2", "战狼3.mkv", "战狼2", "正片"));
        assertFalse(DanmakuMatch.sameEpisode("电影合集", "战狼2.mkv", "电影合集", "正片"));
    }

    /** The search answers with the film picked before: its name tells that another one plays, whatever its address is now. */
    @Test
    public void aFilmPickedInACollectionIsForThatFilm() {
        String wolf = "战狼2(2017) - 正片";
        for (String next : new String[]{"流浪地球2", "战狼", "战狼3.mkv", "【流浪地球】2.mkv", "流浪地球2.2023.4K.mkv"}) follows("吴京合集", "战狼2", wolf, next, -1, wolf);
        for (String same : new String[]{"战狼2 4K.mkv", "【战狼】2.mkv", "战狼2 加长版.mkv", "战狼2加长版.mkv", "正片", "国配", "Wolf.Warrior.2.2017.1080p.mkv"}) follows("吴京合集", "战狼2", wolf, same, 0, wolf);
        follows("周星驰合集", "功夫", "功夫(2004) - 正片", "功夫熊猫.mkv", -1, "功夫(2004) - 正片");
        follows("周星驰合集", "功夫", "功夫(2004) - 正片", "功夫 2", -1, "功夫(2004) - 正片");
        // Picked under the film's other name.
        follows("吴京合集", "战狼2", "Wolf Warrior 2(2017)", "流浪地球2", -1, "Wolf Warrior 2(2017)");
        follows("吴京合集", "战狼2", "Wolf Warrior 2(2017)", "战狼2 4K.mkv", 0, "Wolf Warrior 2(2017)");
        // A film listed as its only episode, and an episode that has a title and no number.
        follows("吴京合集", "战狼2", "战狼2 第1集", "战狼2.mkv", 0, "战狼2 第1集");
        follows("开端", "第1集", "开端 第1集", "大结局", -1, "开端 第1集");
        // Files of a series go on, however they are named.
        follows("狂飙", "狂飙 05.mkv", "狂飙(2023) 第5集", "06.mkv", 0, "狂飙(2023) 第6集");
        follows("狂飙", "05 开场.mkv", "狂飙(2023) 第5集", "06 转折.mkv", 0, "狂飙(2023) 第6集");
    }

    @Test
    public void anEpisodeWithoutAReadableNumberMakesNoFilmOfTheTitle() {
        picks("开端", "https://media.example/E05.mp4", -1, "开端 第1集");
        picks("开端", "../开端/05.mp4", -1, "开端 第1集");
        picks("开端", "大结局", -1, "开端 第1集");
        picks("开端", "a8f3e2.mkv", -1, "开端 第1集");
        picks("开端", "https://media.example/E05.mp4", -1, "开端 01", "开端 02");
        // What names no episode at all is the service's own choice still.
        picks("开端", "https://media.example/E05.mp4", 0, "开端(2022)");
        picks("满江红", "正片", 0, "满江红 第1集");
        picks("满江红", "满江红 4K.mkv", 0, "满江红 第1集");
        picks("满江红", "国配", 0, "满江红 第1集");
        picks("盗梦空间", "Inception.2010.1080p.mkv", 0, "盗梦空间 第1集");
    }

    /** Trans writes 餘 as 馀 and 強 as 犟, which nobody types. */
    @Test
    public void charactersThatTransWritesInTwoWaysAreOne() throws Exception {
        picks("慶餘年", "第5集", 0, "庆余年 第5集");
        picks("庆余年", "第5集", 0, "慶餘年 第5集");
        picks("餘罪", "第3集", 0, "余罪 第3集");
        picks("馀罪", "第3集", 0, "余罪 第3集");
        picks("強風吹拂", "第5話", 0, "强风吹拂 第5话");
        assertEquals(DanmakuMatch.titleKey("庆余年"), DanmakuMatch.titleKey("慶餘年"));
        assertEquals(DanmakuMatch.titleKey("强风吹拂"), DanmakuMatch.titleKey("強風吹拂"));
        String[] maps = new String[2];
        for (int i = 0; i < 2; i++) {
            java.lang.reflect.Field field = com.github.catvod.utils.Trans.class.getDeclaredField(i == 0 ? "UTF8T" : "UTF8S");
            field.setAccessible(true);
            maps[i] = (String) field.get(null);
        }
        for (int i = 0; i < maps[0].length(); i++) {
            String traditional = maps[0].substring(i, i + 1), simplified = maps[1].substring(i, i + 1);
            assertEquals(traditional + simplified, DanmakuMatch.text(simplified), DanmakuMatch.text(traditional));
        }
    }

    @Test
    public void whoDubbedItIsNotTheTitle() {
        picks("猫和老鼠", "第5集", 0, "猫和老鼠国配 第5集");
        picks("灌篮高手", "第6集", 0, "灌篮高手粤配 第6集");
        picks("功夫", "正片", 0, "功夫国配");
        picks("无间道", "正片", 0, "无间道粤配版");
        for (String dub : new String[]{"台配", "中配", "日配", "英配", "韩配"}) picks("名侦探柯南", "第5集", 0, "名侦探柯南 " + dub + " 第5集");
        assertTrue(DanmakuMatch.sameEpisode("功夫", "正片", "功夫", "国配 4K"));
        // The exact name goes first.
        picks("猫和老鼠", "第5集", 1, "猫和老鼠国配 第5集", "猫和老鼠 第5集");
        picks("猫和老鼠[4K]", "第5集", 1, "猫和老鼠国配 第5集", "猫和老鼠 第5集");
        picks("猫和老鼠国配", "第5集", 1, "猫和老鼠 第5集", "猫和老鼠国配 第5集");
        picks("无间道", "正片", 1, "无间道粤配", "无间道(2002)");
        // The end of a word is none.
        picks("天生绝配", "第5集", -1, "天生 第5集");
        picks("原配", "第3集", 0, "原配 第3集");
    }

    @Test
    public void aFilmCalledAHalfIsItself() {
        picks("下半场", "正片", 0, "下半场");
        picks("下半场", "正片", 0, "下半场(2019)");
        picks("下半场", "HD中字", 0, "下半场 国语");
        picks("下半场", "下半场", 0, "下半场(2019) - 正片");
        picks("下半场", "正片", -1, "某场比赛 下半场");
        picks("某场比赛", "上半场", -1, "某场比赛 下半场");
        picks("某场比赛", "下半场", 1, "某场比赛 上半场", "某场比赛 下半场");
    }

    @Test
    public void oneOddNameTakesNothingFromTheOthers() {
        picks("逃出大英博物馆", "第2集", 2, "逃出大英博物馆 01", "逃出大英博物馆 第3集", "逃出大英博物馆 02");
        picks("念念无明", "第8集", 1, "念念无明 07", "念念无明 08", "念念无明 08");
        picks("繁城之下", "第6集", -1, "繁城之下 05", "繁城之下 花絮");
        picks("繁城之下", "第6集", 1, "繁城之下(2023)", "繁城之下 06");
        picks("庆余年2", "第5集", 1, "庆余年 第二季 04", "庆余年 第二季 05");
        picks("人生切割术", "第5集", 1, "Severance 04", "Severance 05");
        // The season stands behind the title: nothing of that is the title's own.
        picks("狂飙 第二季", "第7集", 1, "狂飙 第二季 06", "狂飙 第二季 07");
        picks("狂飙", "第7集", -1, "狂飙 第二季 07");
        // One that says it is an episode goes before one that only ends with a number.
        picks("唐人街探案", "第2集", 1, "唐人街探案 2", "唐人街探案 第2集");
        // Behind another title the number says nothing.
        picks("战狼", "第2集", -1, "战狼之后 02", "战狼之后 03");
        picks("流浪地球", "正片", -1, "流浪地球 2");
        follows("繁城之下", "第5集", "繁城之下 05", "第6集", 0, "繁城之下 06");
        follows("繁城之下", "第5集", "繁城之下 05", "第6集", -1, "繁城之下 05");
        follows("别的剧名", "第5集", "繁城之下 05", "第6集", 1, "别的剧名 06", "繁城之下 06");
    }

    /** Titles as they are, in both directions. */
    @Test
    public void namesOfEveryKind() {
        // Seasons.
        picks("权力的游戏 第八季", "S08E03.mkv", 1, "权力的游戏 第七季 第3集", "权力的游戏 第八季 第3集");
        picks("最强大脑 第四季", "第3期 2017-01-20", 1, "最强大脑 第十季 第3期 2023-01-20", "最强大脑 第四季 第3期 2017-01-20");
        picks("鬼吹灯之云南虫谷", "第7集", -1, "鬼吹灯之龙岭迷窟 第7集");
        picks("风骚律师", "Better.Call.Saul.S06E13.1080p.mkv", 1, "风骚律师 第五季 第10集", "风骚律师 第六季 第13集");
        // Variety shows.
        picks("奔跑吧 第十二季", "第5期 20240524", 1, "奔跑吧 第十二季 第4期 20240517", "奔跑吧 第十二季 第5期 20240524");
        picks("十三邀", "2024-05-24期", -1, "十三邀 2023-05-24期");
        picks("令人心动的offer 第五季", "第9期上", 1, "令人心动的offer 第五季 第9期下", "令人心动的offer 第五季 第9期上");
        picks("脱口秀大会 第五季", "第7期下 2022-10-12", -1, "脱口秀大会 第五季 第7期上 2022-10-11");
        // Anime with bare numbers.
        picks("鬼灭之刃", "[VCB-Studio] Kimetsu no Yaiba [19][Ma10p_1080p].mkv", 1, "鬼灭之刃 第1话", "鬼灭之刃 第19话");
        picks("进击的巨人 最终季", "12", 1, "进击的巨人 最终季 11", "进击的巨人 最终季 12");
        picks("一拳超人", "一拳超人 08.mp4", 1, "一拳超人 07", "一拳超人 08");
        picks("排球少年!!", "03", 0, "排球少年!! 第3话");
        // Short plays.
        picks("重生之我在古代当皇帝", "第88集", 1, "重生之我在古代当皇帝 第8集", "重生之我在古代当皇帝 第88集");
        picks("我在八零年代当后妈", "88.mp4", 1, "我在八零年代当后妈 第80集", "我在八零年代当后妈 第88集");
        picks("闪婚老伴是豪门", "第10集", -1, "闪婚老公是豪门 第10集");
        // Films.
        picks("你好，李焕英", "TC国语中字", 0, "你好李焕英(2021) - 正片");
        picks("误杀", "正片", -1, "误杀2(2021) - 正片", "误杀3(2024) - 正片");
        picks("误杀2", "误杀2.2021.2160p.WEB-DL.mkv", 1, "误杀(2019) - 正片", "误杀2(2021) - 正片");
        picks("唐人街探案1900", "正片", 1, "唐人街探案(2015)", "唐人街探案1900(2025)");
        picks("复仇者联盟4", "英配", 1, "复仇者联盟3 - 正片", "复仇者联盟4 - 正片");
        // Titles that look like something else.
        picks("Re:从零开始的异世界生活", "第5集", 1, "Re:从零开始的异世界生活 第4集", "Re:从零开始的异世界生活 第5集");
        picks("Fate/Zero", "05", 1, "Fate/Zero 第4话", "Fate/Zero 第5话");
        picks("9-1-1", "S07E05.mkv", 1, "9-1-1 第六季 第5集", "9-1-1 第七季 第5集");
        picks("1921", "正片", 0, "1921(2021) - 正片");
    }

    /** What is added behind a title names another film, season or show, but for its form, its picture and its name in another language. */
    @Test
    public void wordsBehindATitleMakeAnotherOfIt() {
        String[][] others = {{"蜘蛛侠", "蜘蛛侠：英雄无归"}, {"碟中谍", "碟中谍：全面瓦解"}, {"你好", "你好，李焕英"}, {"Avatar", "Avatar: The Way of Water"}, {"斗罗大陆", "斗罗大陆 绝世唐门"}, {"鬼灭之刃", "鬼灭之刃 柱训练篇"}, {"死神", "死神 千年血战篇"},
                {"奔跑吧", "奔跑吧 黄河篇"}, {"大江大河", "大江大河 岁月如歌"}, {"进击的巨人", "进击的巨人 最终季"}, {"进击的巨人", "进击的巨人 The Final Season"}, {"海贼王", "海贼王 真人版"}, {"名侦探柯南", "名侦探柯南 剧场版"}, {"名侦探柯南", "名侦探柯南 贝克街的亡灵"},
                {"龙珠", "龙珠 Z"}, {"机动战士高达", "机动战士高达 SEED"}, {"西游记", "西游记 续集"}, {"密室大逃脱", "密室大逃脱大神版"}};
        for (String[] two : others) for (int i = 0; i < 2; i++) {
            picks(two[i], "第3集", -1, two[1 - i] + " 第3集");
            picks(two[i], "第3集", 1, two[1 - i] + " 第3集", two[i] + " 第3集");
            picks(two[i], "正片", -1, two[1 - i] + " 正片");
            picks(two[i], "正片", -1, two[1 - i] + " 第1集");
        }
        for (String title : new String[]{"狂飙 The Knockout", "狂飙 电视剧", "狂飙 国产剧", "狂飙 全集", "狂飙 央视版", "狂飙 4K 60帧", "狂飙 4K DV HDR", "狂飙 HEVC", "狂飙 SDR", "狂飙 原画", "狂飙 双语字幕", "狂飙 官方中字", "狂飙 4K 内封简繁", "狂飙 更39集", "狂飙 更新39", "狂飙 1-39集"}) {
            picks(title, "第5集", 1, "狂飙(2023) 第4集", "狂飙(2023) 第5集");
        }
        // Of a series its last word alone is one of its names.
        picks("机动战士高达 水星的魔女", "第3集", 1, "机动战士高达 第3集", "水星的魔女 第3集");
    }

    /** They were read as an episode, and any other title was as good as this one. */
    @Test
    public void aTitleOfDigitsAloneIsATitle() {
        picks("1921", "正片", 1, "建党伟业 正片", "1921(2021) 正片");
        picks("1921", "正片", -1, "建党伟业 正片");
        picks("建党伟业", "正片", -1, "1921 正片");
        picks("1921", "1921", 1, "1920 正片", "1921");
        picks("1921", "1921.2021.1080p.mkv", 0, "1921(2021)【电影】from qq - 【qq】 1921");
        picks("2012", "HD", 1, "流浪地球", "2012(2009)");
        picks("86", "第3集", 1, "狂飙 第3集", "86 第3集");
        picks("86", "03", -1, "狂飙 第3集");
        picks("24", "第3集", 1, "24小时 第3集", "24 第3集");
        picks("24", "24.mkv", 1, "24 第4集", "24 第24集");
        assertFalse(DanmakuMatch.sameEpisode("24", "第5集", "86", "第5集"));
        assertFalse(DanmakuMatch.sameEpisode("1921", "正片", "1917", "正片"));
        assertTrue(DanmakuMatch.sameEpisode("1921", "正片", "1921(2021)", "HD中字"));
        assertEquals(DanmakuMatch.titleKey("1921"), DanmakuMatch.titleKey("1921[4K]"));
    }

    @Test
    public void theHalfOfAFilmIsReadWhereverItStands() {
        String[] halves = {"赤壁(下)(2009)【电影】from qq - 【qq】 正片", "赤壁(上)(2008)【电影】from qq - 【qq】 正片"};
        picks("赤壁(上)", "正片", 1, halves);
        picks("赤壁(下)", "HD", 0, halves);
        picks("赤壁", "赤壁上.mkv", 1, halves);
        picks("赤壁", "赤壁下.mkv", 0, halves);
        picks("赤壁", "赤壁(下).2009.1080p.mkv", 0, halves);
        picks("赤壁", "上.mp4", 1, halves);
        picks("赤壁", "下部.mp4", 0, halves);
        picks("赤壁(上)", "正片", -1, halves[0]);
        picks("赤壁(下)", "正片", -1, halves[1]);
        picks("赤壁 下", "正片", 1, "赤壁 上 国语", "赤壁 下 国语");
        picks("下半场", "下半场.mkv", 0, "下半场 国语");
        assertFalse(DanmakuMatch.sameEpisode("赤壁(上)", "正片", "赤壁(下)", "HD"));
        assertTrue(DanmakuMatch.sameEpisode("赤壁(上)", "正片", "赤壁(上)[4K]", "HD"));
        assertNotEquals(DanmakuMatch.titleKey("赤壁(上)"), DanmakuMatch.titleKey("赤壁(下)"));
        follows("赤壁(下)", "正片", "赤壁(下)(2009) 正片", "HD", 1, "赤壁(上)(2008) 正片", "赤壁(下)(2009) 正片");
        follows("赤壁", "赤壁上.mkv", "赤壁(上) 正片", "赤壁下.mkv", 1, "赤壁(上) 正片", "赤壁(下) 正片");
        follows("赤壁", "赤壁上.mkv", "赤壁(上) 正片", "赤壁下.mkv", -1, "赤壁(上) 正片");
        follows("下半场", "正片", "下半场(2019) 正片", "HD", 0, "下半场(2019) 正片");
    }

    @Test
    public void severalEpisodesInOneAndNoneOfThem() {
        String[] listed = {"狂飙 第1集", "狂飙 第2集", "狂飙 第3集", "狂飙 第4集"};
        // Two in one file: it begins as the first does.
        picks("狂飙", "第3-4集", 2, listed);
        picks("狂飙", "第03-04集.mkv", 2, listed);
        picks("狂飙", "第4集", -1, "狂飙 第1-2集", "狂飙 第3-4集");
        assertFalse(DanmakuMatch.sameEpisode("狂飙", "第1-2集", "狂飙", "第3-4集"));
        // Between two, a day, and how many there are.
        for (String between : new String[]{"第3.5集", "03.5", "3.5.mkv"}) picks("狂飙", between, -1, listed);
        picks("狂飙", "第3.5集", 1, "狂飙 第3集", "狂飙 第3.5集");
        picks("某综艺", "2024-05-24期", 1, "某综艺 第5期 2024-05-17", "某综艺 2024-05-24");
        for (String day : new String[]{"05-24期", "05-24", "5月24日", "05月24日.mp4", "01-05.mkv"}) {
            picks("某综艺", day, -1, "某综艺 第1期", "某综艺 第5期", "某综艺 第24期");
            picks("某综艺", day, -1, "某综艺 第1期");
        }
        picks("某综艺", "第3期 5月24日", 1, "某综艺 第5期", "某综艺 第3期");
        picks("某剧", "S4-03", 1, "某剧 第一季 第3集", "某剧 第四季 第3集");
        picks("某综艺", "第5-6期", 0, "某综艺 第5期", "某综艺 第6期");
        picks("斗罗", "第5集", -1, "斗罗大陆 第5集");
        picks("某短剧", "第5集", 1, "某短剧（80集） 第4集", "某短剧（80集） 第5集");
        picks("某短剧", "第80集", -1, "某短剧（80集） 第4集", "某短剧（1-80集） 第5集");
        picks("某短剧（1-80集）", "05", 1, "某短剧 第1集", "某短剧 第5集");
    }

    @Test
    public void aNumberInChineseAtTheEndOfATitleIsThatNumber() {
        picks("仙剑奇侠传三", "第5集", 1, "仙剑奇侠传 第5集", "仙剑奇侠传3 第5集");
        picks("仙剑奇侠传3", "第5集", 1, "仙剑奇侠传二 第5集", "仙剑奇侠传三 第5集");
        picks("爱情公寓三", "第5集", 1, "爱情公寓 第二季 第5集", "爱情公寓 第三季 第5集");
        picks("仙剑奇侠传", "第5集", -1, "仙剑奇侠传三 第5集");
        assertTrue(DanmakuMatch.sameEpisode("仙剑奇侠传三", "第5集", "仙剑奇侠传3", "05"));
        assertEquals(DanmakuMatch.titleKey("仙剑奇侠传三"), DanmakuMatch.titleKey("仙剑奇侠传3"));
    }

    @Test
    public void moreThatIsNoMainEpisode() {
        String[] listed = {"某综艺 第1期", "某综艺 第2期", "某综艺 第3期"};
        for (String extra : new String[]{"第1期片花", "第1期 片段", "第1期 PV", "PV1", "CM01", "Menu01", "NCOP1", "第3期未播花絮", "第3期超前营业", "超前营业第3期", "陪看第3期", "第3期Plus", "第3期（会员版）"}) picks("某综艺", extra, -1, listed);
        picks("某综艺", "第3期 会员版", 1, "某综艺 第3期", "某综艺 第3期会员版");
        picks("某综艺", "第3期", 1, "某综艺 第3期 会员版", "某综艺 第3期");
        picks("某剧", "第1集", 1, "某剧 第1集 片花", "某剧 第1集");
        // One that may be the same is taken when nothing better is there.
        picks("某剧", "第1集", 1, "某剧 第1集 会员抢先版", "某剧 第1集");
        picks("某剧", "第1集", 0, "某剧 第1集 会员抢先版", "某剧 第2集");
        picks("某剧", "第1集会员", 0, "某剧 第1集", "某剧 第2集");
    }

    /** The first of the list used to be taken when none of the names was understood. */
    @Test
    public void aNumberBehindThePlatformIsReadOrMakesDoubt() {
        String anime = "葬送的芙莉莲(2023)【日番】from bilibili1 - 【bilibili1】 ";
        picks("葬送的芙莉莲", "05", 1, anime + "4 灵魂沉睡之地", anime + "5 死者的幻影");
        picks("葬送的芙莉莲", "05", -1, anime + "4 灵魂沉睡之地");
        follows("葬送的芙莉莲", "05", anime + "5 死者的幻影", "06", 1, anime + "5 死者的幻影", anime + "6 村里的英雄");
        picks("狂飙", "第5集", 1, "狂飙 04(腾讯)", "狂飙 05(腾讯)");
        picks("三体", "第5集", 1, "三体 动画版(2022) - 【bilibili】 04", "三体 动画版(2022) - 【bilibili】 05");
        picks("某综艺", "第3期", -1, "某综艺(2024)【综艺】from qq - 【qq】 团综7");
        picks("无间道", "正片", -1, "无间道(2002)【电影】from qq - 【qq】 无间道2");
        picks("无间道", "正片", 1, "无间道(2002)【电影】from qq - 【qq】 无间道 2", "无间道(2002)【电影】from qq - 【qq】 无间道");
        picks("无间道", "正片", 0, "无间道(2002)【电影】from 360 - 【360】 1080P");
        // Episodes of what cannot be compared say nothing beside the film itself.
        picks("功夫", "正片", 1, "Kung Fu Panda 第2集", "功夫(2004)");
    }

    @Test
    public void whatElseAFilesNameSays() {
        for (String size : new String[]{"[2.1GB] ", "[5.1G]", "[7.1 GB] ", "[3.2GB] "}) picks("狂飙", size + "5.mkv", 1, "狂飙 第1集", "狂飙 第5集");
        // The film's own file is the film, whatever its title looks like.
        picks("唐人街探案1900", "唐人街探案1900.2025.4K.mkv", 0, "唐人街探案1900(2025) 第1集");
        picks("封神第一部：朝歌风云", "封神第一部：朝歌风云.2023.2160p.mkv", 0, "封神第一部：朝歌风云(2023) 第1集");
    }

    /** Each group as the service has it: another title, in whatever language, is no likelier than the next. */
    @Test
    public void insideItsGroupsTheListIsAsTheServiceHasIt() {
        List<Danmaku> items = items("大江大河 第7集", "Friends 第7集", "山海情 第6集", "山海情 第一季 第7集【qq】", "山海情 国语 第7集", "山海情 第7集【qiyi】", "山海情 第一季 第7集【youku】");
        List<Danmaku> wanted = new ArrayList<>();
        for (int i : new int[]{5, 3, 4, 6, 0, 1, 2}) wanted.add(items.get(i));
        assertEquals(wanted, order(items, "山海情", "第7集"));
        items = items("开端 第2集", "开端(2022)", "开端 花絮");
        assertEquals(List.of(items.get(1), items.get(0), items.get(2)), order(items, "开端", "https://media.example/5.mp4"));
    }

    @Test
    public void aPathOrALinkOfAnyKindIsAnAddress() {
        for (String said : new String[]{"../Movies/家庭录像.mp4", "nas.lan/share/私密.mkv", "D:私人\\姓名.mp4", "p2p:token123", "./某片", "~/Movies/某片", "Movies/2024/家庭录像.MP4", "家庭\\录像", "E:私人.mkv",
                "mitv:abc123", "tvbox-xg:abc", "jianpian:pathtype", "tvbus:abc", "magnet:xt.1", "thunder:QUFodHRw", "ed2k:某片", "看这个 magnet:xt.1", "push:abc", "video:abc", "p3p:abc", "rtmp:abc", "smb:nas",
                "..%2FMovies%2F某片", "share%5C某片", "Fate/私人.mkv "}) assertTrue(said, DanmakuMatch.isAddress(said));
        for (String said : new String[]{"Re:从零开始的异世界生活", "Re:Zero", "Re:Zero 第二季", "Fate/Zero", "AC/DC", "9-1-1", "K: Missing Kings", "V/H/S", "Face/Off", "50/50", "22/7", "某剧 上/下", "...ing", "Fate/stay night [UBW]",
                "Thunder: 雷霆", "Video: 某片", "NCIS:LA", "V：星际来客", "第3集 A/B面", "[国/粤] 某片", "某片 1080P/HEVC", "Magnet", "某剧 S01E05.mkv"}) assertFalse(said, DanmakuMatch.isAddress(said));
    }
}
