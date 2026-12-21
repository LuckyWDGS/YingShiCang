package com.fongmi.android.tv.cloudlogin;

import com.fongmi.android.tv.bean.Class;
import com.fongmi.android.tv.bean.Result;
import com.fongmi.android.tv.bean.Vod;

import org.junit.Test;

import java.util.ArrayList;
import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

public class DriveLoginEntryTest {

    private static Vod item(String name, String action) {
        return new Vod() {
            @Override public String getName() { return name; }
            @Override public String getAction() { return action; }
        };
    }

    @Test
    public void thePluginsOwnLoginItemIsFoundAmongItsList() {
        // 云盘配置 as the plugin listed it on LDPlayer, 2026-12-12.
        List<Vod> listed = List.of(item("登入自己网盘", "LoginShow"), item("清除优汐Cookie", "ucClean"), item("清除夸父Cookie", "quarkClean"),
                item("清除嘟嘟Cookie", "BdClean"), item("清除阿狸token", "aliClean"), item("自定网盘排序", "panSortShow"));
        assertEquals("LoginShow", DriveLoginEntry.find(listed));
    }

    @Test
    public void nothingElseIsEverPressed() {
        // The 清除 actions throw a login away: only the plugin's login window is asked for.
        assertNull(DriveLoginEntry.find(List.of(item("清除夸父Cookie", "quarkClean"), item("登入", ""), item("电影", "loginshow"))));
        assertNull(DriveLoginEntry.find(List.of()));
    }

    /** A configuration that loads when waited for (or not), and the plugin's 我的云盘 as listed on LDPlayer. */
    private static final class Fake implements DriveLoginEntry.Host {
        boolean configured = true, ready, loadsWhenWaited = true, hasSite = true, skipped;
        Exception homeFails;
        long waitedFor = -1;
        final List<String> calls = new ArrayList<>();

        @Override public boolean configured() { return configured; }
        @Override public boolean ready() { return ready; }
        @Override public void awaitReady(long ms) { waitedFor = ms; calls.add("wait"); if (loadsWhenWaited) ready = true; }
        // Before the configuration has loaded its list of sources is empty.
        @Override public String siteKey() { return ready && hasSite ? "MDrive" : null; }

        @Override public boolean skipped(String key) { return skipped; }

        @Override public Result home(String key) throws Exception {
            calls.add("home");
            if (homeFails != null) throw homeFails;
            Class type = new Class();
            type.setTypeId("peizhi");
            Result result = new Result();
            result.setTypes(List.of(type));
            return result;
        }

        @Override public Result category(String key, String tid) {
            calls.add("category " + tid);
            Result result = new Result();
            result.setList(List.of(item("登入自己网盘", "LoginShow"), item("清除夸父Cookie", "quarkClean")));
            return result;
        }

        @Override public void press(String key, String action) { calls.add("press " + action); }
    }

    private static DriveLoginEntry.Outcome open(Fake host, boolean wanted) {
        return DriveLoginEntry.open(host, () -> wanted, () -> 0L, new long[1]);
    }

    @Test
    public void aConfigurationNotLoadedYetIsNotAPluginWithoutTheWindow() {
        // #69: Settings said 当前配置的插件没有自己的登录窗口 while the sources were not there yet.
        Fake host = new Fake();
        assertEquals(DriveLoginEntry.State.LOADING, DriveLoginEntry.state(host));
        host.ready = true;
        assertEquals(DriveLoginEntry.State.PRESENT, DriveLoginEntry.state(host));
        host.hasSite = false;
        assertEquals(DriveLoginEntry.State.ABSENT, DriveLoginEntry.state(host));
        Fake none = new Fake();
        none.configured = false;
        assertEquals(DriveLoginEntry.State.ABSENT, DriveLoginEntry.state(none));
    }

    @Test
    public void okWaitsForTheConfigurationAndThenPressesThePluginsItem() {
        Fake host = new Fake();
        assertEquals(DriveLoginEntry.Outcome.SHOWN, open(host, true));
        assertEquals(DriveLoginEntry.CONFIG_WAIT_MS, host.waitedFor);
        assertEquals(List.of("wait", "home", "category peizhi", "press LoginShow"), host.calls);
    }

    @Test
    public void aConfigurationThatDoesNotComeIsSaidSoAndThePluginIsNotAsked() {
        Fake host = new Fake();
        host.loadsWhenWaited = false;
        assertEquals(DriveLoginEntry.Outcome.NOT_READY, open(host, true));
        assertEquals(List.of("wait"), host.calls);
    }

    @Test
    public void aLoadedConfigurationIsNotWaitedFor() {
        Fake host = new Fake();
        host.ready = true;
        assertEquals(DriveLoginEntry.Outcome.SHOWN, open(host, true));
        assertTrue(!host.calls.contains("wait"));
        host.hasSite = false;
        assertEquals(DriveLoginEntry.Outcome.NO_SITE, open(host, true));
        Fake none = new Fake();
        none.configured = false;
        assertEquals(DriveLoginEntry.Outcome.NO_SITE, open(none, true));
        assertTrue(none.calls.isEmpty());
    }

    @Test
    public void nothingIsPressedOnceTheUserHasLeftSettings() {
        Fake host = new Fake();
        assertEquals(DriveLoginEntry.Outcome.LEFT, open(host, false));
        assertEquals(List.of("wait"), host.calls);
        Fake loaded = new Fake();
        loaded.ready = true;
        assertEquals(DriveLoginEntry.Outcome.LEFT, open(loaded, false));
        assertTrue(loaded.calls.stream().noneMatch(call -> call.startsWith("press")));
    }

    @Test
    public void aSourceLeftOutForEndingTheProcessIsNotPointedToOrAsked() {
        // 3.7.5 logs: csp_MyDriveGuard ended the process when made, then was skipped for three days.
        Fake host = new Fake();
        host.ready = true;
        host.skipped = true;
        assertEquals(DriveLoginEntry.State.SKIPPED, DriveLoginEntry.state(host));
        assertEquals(DriveLoginEntry.Outcome.SKIPPED, open(host, true));
        assertTrue(host.calls.isEmpty());
    }

    @Test
    public void theFirstRefusalInAProcessIsReadAsTheSkipNotAsATryLater() {
        Fake host = new Fake();
        host.ready = true;
        host.homeFails = new Exception("home", new IllegalStateException("此片源上次加载时让应用退出，已暂时跳过"));
        assertEquals(DriveLoginEntry.Outcome.SKIPPED, open(host, true));
        host.homeFails = new IllegalStateException("源插件初始化失败");
        assertEquals(DriveLoginEntry.Outcome.FAILED, open(host, true));
    }
}
