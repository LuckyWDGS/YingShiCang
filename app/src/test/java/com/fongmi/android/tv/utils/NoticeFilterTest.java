package com.fongmi.android.tv.utils;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

public class NoticeFilterTest {

    @Test
    public void aSourcesWordForAFailedRequestIsNotShown() {
        assertTrue(NoticeFilter.unwanted("请求异常"));
        assertTrue(NoticeFilter.unwanted(" 请求异常 "));
        assertTrue(NoticeFilter.unwanted("请求异常！"));
        assertTrue(NoticeFilter.unwanted("请求异常，请稍后重试"));
        assertTrue(NoticeFilter.unwanted("请求异常: timeout"));
    }

    @Test
    public void anythingElseStays() {
        assertFalse(NoticeFilter.unwanted(null));
        assertFalse(NoticeFilter.unwanted(""));
        assertFalse(NoticeFilter.unwanted("请求"));
        assertFalse(NoticeFilter.unwanted("网络请求异常"));
        // A sentence that only starts with it is another notice.
        assertFalse(NoticeFilter.unwanted("请求异常次数过多已暂停该片源"));
        // The app's own line with the source's word under it keeps both.
        assertFalse(NoticeFilter.unwanted("加载失败\n请求异常"));
        assertFalse(NoticeFilter.unwanted("请求异常\n请到设置里重新扫码登录"));
    }
}
