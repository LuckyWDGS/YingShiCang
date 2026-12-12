package com.fongmi.android.tv.cloudlogin;

import com.fongmi.android.tv.bean.Vod;

import org.junit.Test;

import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;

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
}
