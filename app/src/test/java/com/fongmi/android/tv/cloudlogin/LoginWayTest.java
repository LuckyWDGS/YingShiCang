package com.fongmi.android.tv.cloudlogin;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import com.fongmi.android.tv.bean.Site;

import org.junit.Test;

import java.util.List;

public class LoginWayTest {

    private static final Site DRIVE = site("我的云盘", "csp_MyDriveGuard", "a.jar");
    private static final Site GUARD = site("玩偶", "csp_WoGGGuard", "a.jar");
    private static final Site OTHER = site("新玩偶", "csp_AiNewWoGG", "b.jar");
    private static final Site CENTER = site("🔑配置中心", "csp_AiNewConfig", "b.jar");

    private static Site site(String name, String api, String jar) {
        Site site = Site.get(name, name);
        site.setApi(api);
        site.setJar(jar);
        return site;
    }

    private static String way(String line, String said, Site refuser, DriveLoginEntry.State entry, Site... sites) {
        DriveLogins.LoginNeeded login = DriveLogins.loginNeeded(line, new Exception(said));
        return LoginWay.of(login, refuser, List.of(sites), entry == DriveLoginEntry.State.PRESENT, entry).text();
    }

    @Test
    public void aSourceThatSpeaksOfItsCenterIsNeverSentToSettings() {
        String said = "还没有配置夸克 Cookie，请先去配置中心登录夸克";
        assertEquals("可到 片源「🔑配置中心」 登录", way("夸克1", said, OTHER, DriveLoginEntry.State.PRESENT, DRIVE, OTHER, CENTER));
        // One of another package holds other logins, and a hidden one cannot be opened.
        assertEquals("请在这个片源自己的配置中心登录", way("夸克1", said, GUARD, DriveLoginEntry.State.PRESENT, DRIVE, GUARD, CENTER));
        Site hidden = Site.objectFrom(com.google.gson.JsonParser.parseString("{\"key\":\"c\",\"name\":\"配置中心\",\"api\":\"csp_AiNewConfig\",\"hide\":1}"), "b.jar");
        assertEquals("请在这个片源自己的配置中心登录", way("夸克1", said, OTHER, DriveLoginEntry.State.PRESENT, hidden, OTHER));
    }

    @Test
    public void aCodeNotScannedInTimeIsScannedInSettings() {
        for (String said : List.of("未扫码登录无法观看", "扫码超时请退出重进", "超时扫码请点刷新")) {
            assertEquals("可到 设置 › 片源 › 网盘登录 扫码", way("夸父原1", said, GUARD, DriveLoginEntry.State.PRESENT, DRIVE, GUARD));
            // The code itself is the place then: it is shown again when the line is asked again.
            assertEquals("", way("夸父原1", said, GUARD, DriveLoginEntry.State.SKIPPED, DRIVE, GUARD));
            assertEquals("", way("夸父原1", said, GUARD, DriveLoginEntry.State.ABSENT, GUARD));
        }
        assertEquals("Settings has no 115", "", way("115原画", "未扫码登录无法观看", GUARD, DriveLoginEntry.State.PRESENT, DRIVE, GUARD));
    }

    @Test
    public void otherWordsLeadToSettingsOnlyFromTheSamePackage() {
        assertEquals("可到 设置 › 片源 › 网盘登录 扫码", way("夸父原1", "登录已过期", GUARD, DriveLoginEntry.State.PRESENT, DRIVE, GUARD));
        assertEquals("", way("夸父原1", "登录已过期", GUARD, DriveLoginEntry.State.SKIPPED, DRIVE, GUARD));
        assertEquals("可到 片源「🔑配置中心」 登录", way("夸克1", "登录已过期", OTHER, DriveLoginEntry.State.PRESENT, DRIVE, OTHER, CENTER));
        assertEquals("当前配置里没找到登录的地方，请换线路或片源", way("夸克1", "请先登录", OTHER, DriveLoginEntry.State.PRESENT, DRIVE, OTHER));
        // Every source is given the configuration's package, a script's too: it is no class of it.
        Site script = site("脚本", "https://example.com/a.js", "a.jar");
        assertEquals("当前配置里没找到登录的地方，请换线路或片源", way("夸克1", "请先登录", script, DriveLoginEntry.State.PRESENT, DRIVE, script));
        assertEquals("nothing is known yet", "", way("夸克1", "请先登录", GUARD, DriveLoginEntry.State.LOADING));
    }

    /** Its 请先去配置中心登录 had a login that works shown as expired in Settings. */
    @Test
    public void aSourceOfAnotherPackageSaysNothingOfTheLoginInSettings() {
        List<Site> sites = List.of(DRIVE, GUARD, OTHER);
        DriveLogins.LoginNeeded center = DriveLogins.loginNeeded("夸克1", new Exception("还没有配置夸克 Cookie，请先去配置中心登录夸克"));
        DriveLogins.LoginNeeded code = DriveLogins.loginNeeded("夸父原1", new Exception("未扫码登录无法观看"));
        DriveLogins.LoginNeeded expired = DriveLogins.loginNeeded("夸父原1", new Exception("登录已过期"));
        assertFalse(LoginWay.isKept(center, OTHER, sites));
        assertFalse(LoginWay.isKept(expired, OTHER, sites));
        assertTrue(LoginWay.isKept(expired, GUARD, sites));
        assertTrue(LoginWay.isKept(code, GUARD, sites));
        Site script = site("脚本", "https://example.com/a.js", "a.jar");
        assertFalse("a script keeps none there", LoginWay.isKept(expired, script, List.of(OTHER)));
        assertFalse(LoginWay.isKept(code, script, sites));
        // Nor does one that plays with a login of its own say that the other is good again.
        assertTrue(LoginWay.usesKept(GUARD, sites));
        Site guard = site("玩偶二", "csp_WoGGGuard", "c.jar");
        assertTrue("another package, the same place", LoginWay.usesKept(guard, sites) && LoginWay.isKept(code, guard, sites));
        assertFalse("marked by none that could not clear it", LoginWay.isKept(code, OTHER, sites));
        assertFalse(LoginWay.usesKept(OTHER, sites));
        assertFalse(LoginWay.usesKept(script, sites));
        assertTrue("without 我的云盘 nothing speaks against it", LoginWay.isKept(expired, OTHER, List.of(OTHER)));
    }

    @Test
    public void aLongNameIsCut() {
        Site center = site("很长的配置中心名字很长的配置中心名字", "csp_AiNewConfig", "b.jar");
        assertEquals("可到 片源「很长的配置中心名字很长的配置中心…」 登录", way("夸克1", "请先登录", OTHER, DriveLoginEntry.State.ABSENT, OTHER, center));
    }
}
