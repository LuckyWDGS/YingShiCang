package com.fongmi.android.tv.cloudlogin;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.util.List;

public class DriveLoginWindowTest {

    // The window as LDPlayer showed it on 2026-12-12.
    private static final List<String> SEEN = List.of("我的夸父- 未登录", "停用中", "我的优汐- 未登录", "停用中", "我的嘟嘟- 已登录", "启用中", "我的阿狸- 未登录", "停用中");

    @Test
    public void theAuditedWindowIsRecognisedByItsRows() {
        assertTrue(DriveLoginWindow.rows(SEEN));
        assertTrue(DriveLoginWindow.rows(List.of("我的夸父 - 已登录", "启用中")));
    }

    @Test
    public void aWindowOfAnotherMakeIsLeftAlone() {
        assertFalse(DriveLoginWindow.rows(List.of()));
        assertFalse(DriveLoginWindow.rows(List.of("我的夸父- 未登录")));
        assertFalse(DriveLoginWindow.rows(List.of("我的夸父- 未登录", "停用中", "确定")));
        assertFalse(DriveLoginWindow.rows(List.of("停用中", "我的夸父- 未登录")));
        assertFalse(DriveLoginWindow.rows(List.of("夸克扫码登录", "百度扫码登录")));
        assertFalse(DriveLoginWindow.rows(List.of("我的夸父- 登录中", "停用中")));
        assertFalse(DriveLoginWindow.rows(List.of("我的夸父- 未登录", "清除")));
    }

    @Test
    public void whatIsOnIsShownLight() {
        assertTrue(DriveLoginWindow.lit("我的嘟嘟- 已登录"));
        assertTrue(DriveLoginWindow.lit("启用中"));
        assertFalse(DriveLoginWindow.lit("我的嘟嘟- 未登录"));
        assertFalse(DriveLoginWindow.lit("停用中"));
    }

    @Test
    public void theCodeSaysWhichAppScansIt() {
        assertEquals("用夸克 App 扫码", DriveLoginWindow.scanWith("我的夸父- 未登录"));
        assertEquals("用 UC 浏览器 App 扫码", DriveLoginWindow.scanWith("我的优汐- 未登录"));
        assertEquals("用百度网盘 App 扫码", DriveLoginWindow.scanWith("我的嘟嘟- 未登录"));
        assertEquals("用阿里云盘 App 扫码", DriveLoginWindow.scanWith("我的阿狸- 未登录"));
        assertEquals("用手机扫码登录", DriveLoginWindow.scanWith("我的新盘- 未登录"));
        assertEquals("我的嘟嘟", DriveLoginWindow.name("我的嘟嘟- 未登录"));
    }
}
