package com.fongmi.android.tv.search;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import com.fongmi.android.tv.bean.Site;
import com.google.gson.Gson;

import org.junit.Test;

import java.util.List;
import java.util.stream.Collectors;

public class LastSourcesTest {

    private static Site site(String api, String name) {
        return new Gson().fromJson("{\"key\":\"k\",\"type\":3,\"api\":\"" + api + "\",\"name\":\"" + name + "\"}", Site.class);
    }

    /** The classes of users' configurations (their logs, December 2026), under names that do not say it. */
    @Test
    public void bilibiliIsKnownByItsClassWhateverItIsCalled() {
        for (String api : new String[]{"csp_Bili", "csp_BiliGuard", "csp_WexbiliysGuard", "csp_BiliYS", "csp_BiliveAmns", "csp_BiliAmns", "csp_WexNewBiLiLiveGuard", "csp_BiliYsGuard",
                "csp_BiliCAT", "csp_BiliYsAmns", "csp_HBBiliYSCAT", "csp_BiliPGC", "csp_BiliLive", "csp_BiliJs", "csp_AiBili", "./js/bilibili.js?v=2", "https://example.com/py/bili_live.py", "https://example.com/哔哩.py"})
            assertTrue(api, LastSources.isLast(site(api, "少儿┃动画")));
    }

    @Test
    public void bilibiliIsKnownByItsNameWhateverItsClass() {
        for (String name : new String[]{"🅱哔哔合集┃弹幕", "哔哩┃戏曲", "嗶哩嗶哩", "B站┃合集", "b站", "BiliBili"}) assertTrue(name, LastSources.isLast(site("csp_XBPQ", name)));
    }

    @Test
    public void nothingElseIsTakenForIt() {
        for (String api : new String[]{"csp_AiDj", "csp_WoGG", "csp_Wobg", "https://example.com/bilibili/film.js", "./mobility.js", "possibility.py", "automobili.js", "csp_Stability", ""})
            assertFalse(api, LastSources.isLast(site(api, "玩偶哥哥┃4K弹幕")));
        for (String name : new String[]{"热播┃多线", "哔嘀影视", "AB站内搜", "厂长┃不卡", ""}) assertEquals(name, name.contains("B站"), LastSources.isLast(site("csp_XBPQ", name)));
        assertFalse(LastSources.isLast((Site) null));
    }

    @Test
    public void theyGoBehindAndTheOthersKeepTheirOrder() {
        List<Site> sites = List.of(site("csp_Bili", "1"), site("csp_B", "2"), site("csp_XPath", "哔哩"), site("csp_A", "3"));
        assertEquals("2,3,1,哔哩", LastSources.behind(sites).stream().map(Site::getName).collect(Collectors.joining(",")));
    }
}
