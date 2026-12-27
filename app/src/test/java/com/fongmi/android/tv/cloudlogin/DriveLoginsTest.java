package com.fongmi.android.tv.cloudlogin;

import com.fongmi.android.tv.bean.Flag;

import org.junit.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.function.Predicate;

import static org.junit.Assert.assertEquals;

public class DriveLoginsTest {

    private static final Predicate<String> ONLY_BAIDU = Set.of("baidu")::contains;
    private static final Predicate<String> NONE = family -> false;

    private static Flag line(String name) {
        return new Flag() { @Override public String getFlag() { return name; } };
    }

    private static List<Flag> lines(String... names) {
        List<Flag> flags = new ArrayList<>();
        for (String name : names) flags.add(line(name));
        return flags;
    }

    /** As if the source were of the package whose logins the app sees. */
    private static void refused(String line, Throwable error) {
        DriveLogins.failed(line, error, plugin(), List.of());
    }

    private static com.fongmi.android.tv.bean.Site plugin() {
        com.fongmi.android.tv.bean.Site site = new com.fongmi.android.tv.bean.Site();
        site.setApi("csp_WoGGGuard");
        return site;
    }

    private static boolean expired(Throwable error) {
        DriveLogins.LoginNeeded login = DriveLogins.loginNeeded("夸克1", error);
        return login != null && !login.missing();
    }

    private static List<String> names(List<Flag> flags) {
        return flags.stream().map(Flag::getFlag).toList();
    }

    @Test
    public void linesNameTheirDrive() {
        assertEquals("quark", DriveLogins.family("夸父"));
        assertEquals("quark", DriveLogins.family("夸克2"));
        assertEquals("baidu", DriveLogins.family("嘟嘟"));
        assertEquals("uc", DriveLogins.family("UC"));
        assertEquals("other", DriveLogins.family("线路一"));
        // The plugin's own names for its lines (LDPlayer 2026-12-12: 夸父原1, 优汐智1, 嘟嘟无限2).
        assertEquals("quark", DriveLogins.family("夸父原1"));
        assertEquals("uc", DriveLogins.family("优汐智1"));
        assertEquals("baidu", DriveLogins.family("嘟嘟无限2"));
        assertEquals("ali", DriveLogins.family("阿狸原画"));
        assertEquals("ali", DriveLogins.family("阿里云盘"));
        assertEquals("ali", DriveLogins.family("Ali 4K"));
        // A line that only has the letters in its name is no drive: it would give way to a scanned one.
        assertEquals("other", DriveLogins.family("Alist"));
        assertEquals("other", DriveLogins.family("Italia"));
    }

    private static DriveLogins.Store store(java.util.Map<String, String> prefs, java.util.Map<String, Long> files) {
        return new DriveLogins.Store() {
            @Override public String pref(String key) { return prefs.getOrDefault(key, ""); }
            @Override public long file(String name) { return files.getOrDefault(name, 0L); }
            @Override public String content(String name) { return prefs.getOrDefault(name, ""); }
        };
    }

    @Test
    public void eachDriveIsLookedUpWhereThePluginKeepsIt() {
        DriveLogins.Store in = store(java.util.Map.of("quark_ck", "x", "uc_ck", "y"), java.util.Map.of("mybd_cookie", 452L, "ali_user", 900L));
        for (String family : List.of("quark", "uc", "baidu", "ali")) org.junit.Assert.assertTrue(family, DriveLogins.hasLogin(family, in));
        // What the plugin's own 清除 actions leave: empty keys, no mybd_cookie, a 52-byte ali_user.
        DriveLogins.Store cleared = store(java.util.Map.of("quark_ck", "", "uc_ck", ""), java.util.Map.of("mybd_oauth", 108L, "ali_user", 52L, "ali_oauth", 100L));
        for (String family : List.of("quark", "uc", "baidu", "ali", "115", "other")) org.junit.Assert.assertFalse(family, DriveLogins.hasLogin(family, cleared));
    }

    @Test
    public void theLogSaysWhenAStoredLoginCameOrWent() {
        assertEquals("quark,baidu", DriveLogins.change("", Set.of("quark", "baidu")::contains));
        org.junit.Assert.assertNull(DriveLogins.change("quark,baidu", Set.of("quark", "baidu")::contains));
        assertEquals("quark", DriveLogins.change("quark,baidu", Set.of("quark")::contains));
        assertEquals("none", DriveLogins.change("quark", NONE));
        org.junit.Assert.assertNull(DriveLogins.change("none", NONE));
    }

    @Test
    public void aCodeNotScannedInTimeIsAWantOfALogin() {
        // The …Guard plugin's answers once its QR code has gone (user logs and LDPlayer, 2026-12-12).
        for (String said : List.of("未扫码登录无法观看", "未扫码授权无法播放，刚已扫码的请刷新", "扫码超时请退出重进", "超时扫码请点刷新,未扫码授权无法观看")) {
            DriveLogins.LoginNeeded login = DriveLogins.loginNeeded("嘟嘟无限2", new java.io.IOException("Source response unavailable", new Exception(said)));
            assertEquals(said, "baidu", login.family());
            assertEquals(said, true, login.missing());
            org.junit.Assert.assertFalse(said, expired(new Exception(said)));
        }
        assertEquals("夸克网盘还没有登录\n源提示：未扫码登录无法观看", DriveLogins.loginText(List.of(DriveLogins.loginNeeded("夸父原1", new Exception("未扫码登录无法观看")))));
        assertEquals("uc", DriveLogins.loginNeeded("优汐智1", new Exception("未扫码登录无法观看")).family());
        // Cancelling the plugin's window is not an answer about the login.
        org.junit.Assert.assertNull(DriveLogins.loginNeeded("夸父原1", new java.util.concurrent.CancellationException("扫码超时请退出重进")));
    }

    @Test
    public void aScannedDriveComesFirstAndTheRestKeepTheirOrder() {
        List<Flag> flags = lines("夸父", "UC", "线路一", "嘟嘟", "嘟嘟2");
        DriveLogins.prefer(flags, ONLY_BAIDU);
        assertEquals(List.of("嘟嘟", "嘟嘟2", "夸父", "UC", "线路一"), names(flags));
    }

    @Test
    public void nothingScannedLeavesTheSourcesOrder() {
        List<Flag> flags = lines("夸父", "UC", "嘟嘟");
        DriveLogins.prefer(flags, NONE);
        assertEquals(List.of("夸父", "UC", "嘟嘟"), names(flags));
    }

    @Test
    public void aSavedDriveNotScannedGivesWayToAScannedOne() {
        List<Flag> flags = lines("嘟嘟", "夸父", "UC");
        assertEquals("嘟嘟", DriveLogins.entry(flags, line("UC"), ONLY_BAIDU).getFlag());
    }

    @Test
    public void aSavedLineThatNeedsNoScanStays() {
        List<Flag> flags = lines("嘟嘟", "线路一");
        assertEquals("线路一", DriveLogins.entry(flags, flags.get(1), ONLY_BAIDU).getFlag());
    }

    @Test
    public void aSavedDriveStaysWhenNoDriveIsScanned() {
        List<Flag> flags = lines("夸父", "UC");
        assertEquals("UC", DriveLogins.entry(flags, flags.get(1), NONE).getFlag());
    }

    @Test
    public void aMissingSavedLineOpensTheFirst() {
        List<Flag> flags = lines("嘟嘟", "夸父");
        assertEquals("嘟嘟", DriveLogins.entry(flags, null, ONLY_BAIDU).getFlag());
    }

    @Test public void ordinaryFailuresAreNotExpiredLogins() {
        org.junit.Assert.assertFalse(expired(new java.net.SocketTimeoutException("timeout")));
        org.junit.Assert.assertFalse(expired(new java.io.IOException("HTTP 403")));
        org.junit.Assert.assertFalse(expired(new Exception("分享已失效")));
        org.junit.Assert.assertFalse(expired(new java.util.concurrent.CancellationException("请重新扫码")));
        org.junit.Assert.assertTrue(expired(new Exception("provider", new Exception("登录已过期，请重新扫码"))));
    }

    @Test public void aRefusalForWantOfALoginNamesTheDriveInTheSourcesWords() {
        Exception refused = new java.io.IOException("Source response unavailable", new java.io.IOException("[uc](auth) 还没有配置 UC Cookie，请先去配置中心登录 UC 网盘"));
        DriveLogins.LoginNeeded login = DriveLogins.loginNeeded("UC原画", refused);
        assertEquals("uc", login.family());
        assertEquals(true, login.missing());
        assertEquals("还没有配置 UC Cookie，请先去配置中心登录 UC 网盘", login.said());
        // The line's name need not name the drive.
        assertEquals("quark", DriveLogins.loginNeeded("线路3", new Exception("还没有配置夸克 Cookie，请先去配置中心登录夸克")).family());
        assertEquals("other", DriveLogins.loginNeeded("线路3", new Exception("账号未登录")).family());
        DriveLogins.LoginNeeded lost = DriveLogins.loginNeeded("百度1", new Exception("登录已过期，请重新扫码"));
        assertEquals(false, lost.missing());
        assertEquals("百度网盘的登录可能已失效\n源提示：登录已过期，请重新扫码", DriveLogins.loginText(List.of(lost)));
        org.junit.Assert.assertNull(DriveLogins.loginNeeded("夸克1", new java.io.IOException("HTTP 403")));
        org.junit.Assert.assertNull(DriveLogins.loginNeeded("夸克1", new Exception("分享已失效")));
        org.junit.Assert.assertNull(DriveLogins.loginNeeded("夸克1", new java.util.concurrent.CancellationException("请先登录")));
        // Never logged in is not an expired login of a scanned drive.
        org.junit.Assert.assertFalse(expired(new Exception("还没有配置夸克 Cookie，请先去配置中心登录夸克")));
    }

    @Test public void aRefusedDriveLosesItsMarkUntilALineOfItPlays() {
        java.util.Set<String> scanned = java.util.Set.of("quark", "baidu");
        DriveLogins.setScanned(family -> false);
        org.junit.Assert.assertTrue(DriveLogins.marked(scanned, "夸克1"));
        refused("夸克1", new Exception("还没有配置夸克 Cookie，请先去配置中心登录夸克"));
        org.junit.Assert.assertFalse(DriveLogins.marked(scanned, "夸克2"));
        org.junit.Assert.assertTrue(DriveLogins.marked(scanned, "百度1"));
        refused("夸克1", new java.io.IOException("timeout"));
        org.junit.Assert.assertFalse(DriveLogins.marked(scanned, "夸克2"));
        DriveLogins.played("夸克2", true, plugin(), List.of());
        org.junit.Assert.assertTrue(DriveLogins.marked(scanned, "夸克1"));
        org.junit.Assert.assertFalse(DriveLogins.marked(scanned, "线路一"));
        DriveLogins.setScanned(null);
    }

    @Test public void anOnlyLineSaysItsDriveInShort() {
        DriveLogins.setScanned(Set.of("quark")::contains);
        assertEquals("夸克✓", DriveLogins.onlyDrive(lines("夸父原1")));
        // Not scanned in: the drive without the mark.
        assertEquals("UC", DriveLogins.onlyDrive(lines("优汐智1")));
        assertEquals("百度", DriveLogins.onlyDrive(lines("嘟嘟无限2")));
        assertEquals("阿里", DriveLogins.onlyDrive(lines("阿狸原画")));
        // Only the four drives that can carry the mark; family() takes 线路123 for 123 云盘.
        for (String name : List.of("线路一", "线路123", "115网盘", "天翼云盘", "Alist")) assertEquals(name, "", DriveLogins.onlyDrive(lines(name)));
        assertEquals("", DriveLogins.onlyDrive(lines()));
        assertEquals("several lines have their row", "", DriveLogins.onlyDrive(lines("夸父原1", "夸父原2")));
        DriveLogins.setScanned(null);
    }

    @Test public void theOnlyLinesMarkGoesAndComesAsItsChipsWould() {
        // Refused and playing again are told while nothing counts as scanned: the tally of failures is not kept then.
        DriveLogins.setScanned(NONE);
        refused("夸父原1", new Exception("还没有配置夸克 Cookie，请先去配置中心登录夸克"));
        DriveLogins.setScanned(Set.of("quark")::contains);
        assertEquals("夸克", DriveLogins.onlyDrive(lines("夸父原1")));
        DriveLogins.setScanned(NONE);
        DriveLogins.played("夸父原1", true, plugin(), List.of());
        DriveLogins.setScanned(Set.of("quark")::contains);
        assertEquals("夸克✓", DriveLogins.onlyDrive(lines("夸父原1")));
        DriveLogins.setScanned(null);
    }

    @Test public void theSourcesWordsLoseTagsAndAddresses() {
        assertEquals("请先登录 …", DriveLogins.readable("[quark] (auth)\n请先登录   https://example.com/login?x=1"));
        Throwable script = new Exception("登录已过期，请先登录\n    at play (http://127.0.0.1/a.js:12)\n");
        Throwable wrapped = new java.util.concurrent.ExecutionException(script);
        assertEquals("a script's own words, without the class they were thrown in", "登录已过期，请先登录", DriveLogins.loginNeeded("夸克1", wrapped).said());
        for (String said : List.of("Error: 登录已过期，请先登录", "UnhandledPromiseRejectionException: 登录已过期，请先登录\n    at play (a.js:1)", "Uncaught TypeError: 登录已过期，请先登录", "java.lang.Exception: Error: 登录已过期，请先登录"))
            assertEquals(said, "登录已过期，请先登录", DriveLogins.loginNeeded("夸克1", new java.util.concurrent.ExecutionException(new Exception(said))).said());
        assertEquals(61, DriveLogins.readable("请先登录" + "啊".repeat(80)).length());
    }

    @Test public void aSavedUcLineGivesWayLikeAnyOtherDrive() {
        // UC's storage is known since 2026-12-12 (uc_ck), so it no longer stays put for want of knowing.
        var flags = lines("夸克", "UC");
        DriveLogins.setScanned(Set.of("quark")::contains);
        assertEquals("夸克", DriveLogins.entry(flags, flags.get(1)).getFlag());
        DriveLogins.setScanned(NONE);
        assertEquals("UC", DriveLogins.entry(flags, flags.get(1)).getFlag());
        DriveLogins.setScanned(null);
    }

    @Test
    public void theSummaryNamesEachDrive() {
        assertEquals("夸克 已登录 · 百度 可能已失效 · UC 未登录", DriveLogins.summary(List.of(
                new DriveLogins.Status("夸克", true, false),
                new DriveLogins.Status("百度", true, true),
                new DriveLogins.Status("UC", false, true))));
    }

    @Test
    public void theRefusalComesInPartsForAScreenThatLaysThemOut() {
        DriveLogins.LoginNeeded quark = DriveLogins.loginNeeded("夸父原1", new Exception("未扫码登录无法观看"));
        DriveLogins.Notice notice = DriveLogins.loginNotice(List.of(quark), LoginWay.SETTINGS, "已停在你选的线路，可重试或改选其他线路");
        assertEquals("夸克网盘还没有登录", notice.headline());
        assertEquals("源提示：未扫码登录无法观看", notice.said());
        assertEquals("设置 › 片源 › 网盘登录", notice.way().path());
        assertEquals("已停在你选的线路，可重试或改选其他线路", notice.notes());
        // A screen with one text shows the same lines as before the parts were split.
        assertEquals("夸克网盘还没有登录\n源提示：未扫码登录无法观看\n可到 设置 › 片源 › 网盘登录 扫码\n已停在你选的线路，可重试或改选其他线路", notice.text());
        assertEquals("夸克网盘还没有登录\n源提示：未扫码登录无法观看", DriveLogins.loginNotice(List.of(quark), LoginWay.NONE, "").text());
        assertEquals("", DriveLogins.loginNotice(List.of(), LoginWay.SETTINGS, "").headline());
        // No place to name: a sentence, above the note.
        notice = DriveLogins.loginNotice(List.of(quark), LoginWay.NOWHERE, "已停在你选的线路");
        assertEquals("当前配置里没找到登录的地方，请换线路或片源\n已停在你选的线路", notice.notes());
        assertEquals("夸克网盘还没有登录\n源提示：未扫码登录无法观看\n当前配置里没找到登录的地方，请换线路或片源\n已停在你选的线路", notice.text());
    }

    /** The words of csp_WoGGGuard and the others of its package, 44 times on 7 devices: the screen said 暂时无法连接. */
    @Test
    public void aDriveWithoutRoomIsSaidSoAndIsNoWantOfALogin() {
        Exception quark = new java.io.IOException("Source response unavailable", new Exception("夸克盘容量不足,请购买会员扩容或清理空间"));
        assertEquals("夸克网盘容量不足", DriveLogins.full("线路一", quark));
        org.junit.Assert.assertNull(DriveLogins.loginNeeded("夸父原1", quark));
        assertEquals("UC 网盘容量不足", DriveLogins.full("优汐1", new Exception("UC盘容量不足,请购买会员扩容或清理空间")));
        org.junit.Assert.assertNull(DriveLogins.full("夸父原1", new Exception("分享已失效")));
        org.junit.Assert.assertNull(DriveLogins.full("夸父原1", null));
    }

    @Test
    public void onlyADriveWhoseStoredLoginIsAnotherOneCountsAsLoggedInAnew() {
        DriveLogins.setScanned(Set.of("quark", "baidu", "ali")::contains);
        DriveLogins.Stored before = DriveLogins.stored(store(java.util.Map.of("quark_ck", "old", "uc_ck", "x", "mybd_cookie", "b"), java.util.Map.of()));
        assertEquals(List.of(), DriveLogins.changed(before, DriveLogins.stored(store(java.util.Map.of("quark_ck", "old", "uc_ck", "x", "mybd_cookie", "b"), java.util.Map.of()))));
        // UC was logged out of meanwhile: changed, and no login.
        assertEquals(List.of("quark"), DriveLogins.changed(before, DriveLogins.stored(store(java.util.Map.of("quark_ck", "new", "mybd_cookie", "b"), java.util.Map.of()))));
        assertEquals(List.of("ali"), DriveLogins.changed(before, DriveLogins.stored(store(java.util.Map.of("quark_ck", "old", "uc_ck", "x", "mybd_cookie", "b", "ali_user", "a"), java.util.Map.of()))));
        DriveLogins.setScanned(null);
    }

    /** The outer words say where to go, the ones inside only that nobody is logged in. */
    @Test
    public void theWordsThatSayWhereToLogInGoBefore() {
        DriveLogins.LoginNeeded login = DriveLogins.loginNeeded("夸克1", new Exception("还没有配置夸克 Cookie，请先去配置中心登录夸克", new Exception("账号未登录")));
        assertEquals("还没有配置夸克 Cookie，请先去配置中心登录夸克", login.said());
        assertEquals(DriveLogins.Asks.CENTER, login.asks());
    }

    /** 夸克 refused by a source Settings has the login of, then 百度 by one that has none anywhere. */
    @Test
    public void thePlaceToldIsOneOfTheDrivesNamed() {
        DriveLogins.LoginNeeded quark = DriveLogins.loginNeeded("夸父1", new Exception("未扫码登录无法观看"));
        DriveLogins.LoginNeeded baidu = DriveLogins.loginNeeded("百度1", new Exception("请先登录"));
        DriveLogins.LoginNeeded other = DriveLogins.loginNeeded("115原画", new Exception("未扫码登录无法观看"));
        java.util.Map<String, LoginWay> ways = new java.util.HashMap<>(java.util.Map.of("quark", LoginWay.SETTINGS, "baidu", LoginWay.NOWHERE, "115", LoginWay.NONE));
        assertEquals("可到 设置 › 片源 › 网盘登录 扫码", DriveLogins.loginWay(List.of(quark), ways).text());
        assertEquals("可到 设置 › 片源 › 网盘登录 扫码登录夸克网盘", DriveLogins.loginWay(List.of(quark, baidu), ways).text());
        assertEquals("可到 设置 › 片源 › 网盘登录 扫码登录夸克网盘", DriveLogins.loginWay(List.of(quark, other), ways).text());
        assertEquals("the last one's own place goes before, and says whose it is", "可到 设置 › 片源 › 网盘登录 扫码登录夸克网盘", DriveLogins.loginWay(List.of(baidu, quark), ways).text());
        ways.put("baidu", LoginWay.SETTINGS);
        assertEquals("the place of both", "可到 设置 › 片源 › 网盘登录 扫码", DriveLogins.loginWay(List.of(baidu, quark), ways).text());
        ways.put("baidu", LoginWay.NOWHERE);
        assertEquals("当前配置里没找到登录的地方，请换线路或片源", DriveLogins.loginWay(List.of(baidu), ways).text());
        ways.put("baidu", LoginWay.OWN_CENTER);
        assertEquals("请在这个片源自己的配置中心登录", DriveLogins.loginWay(List.of(quark, baidu), ways).text());
        assertEquals("", DriveLogins.loginWay(List.of(), ways).text());
    }
}
