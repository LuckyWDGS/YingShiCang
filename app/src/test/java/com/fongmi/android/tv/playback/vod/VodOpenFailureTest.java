package com.fongmi.android.tv.playback.vod;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;

import org.junit.Test;

public class VodOpenFailureTest {

    @Test
    public void theReasonIsTheSourcesOwnWhereItHasOne() {
        assertEquals("《庆余年》打不开：暂时无法连接此资源，请稍后再试", VodOpenFailure.leaving("庆余年", "暂时无法连接此资源，请稍后再试", false, true));
        assertEquals("《庆余年》打不开：服务异常\n可再按一次重试", VodOpenFailure.leaving("庆余年", " 服务异常。 ", false, false));
        assertEquals("《庆余年》打不开：分享已失效\n已暂时从结果里移除，请选其他片源", VodOpenFailure.leaving("庆余年", "分享已失效", true, true));
        assertEquals("《庆余年》打不开：分享已失效\n可搜索片名，换个片源", VodOpenFailure.leaving("庆余年", "分享已失效", true, false));
    }

    @Test
    public void withoutOneItIsSaidAllTheSame() {
        assertEquals("《庆余年》打不开：这个片源里没有可播放的内容\n已暂时从结果里移除，请选其他片源", VodOpenFailure.leaving("庆余年", "", true, true));
        assertEquals("《庆余年》打不开：暂时没有回应\n可再按一次重试", VodOpenFailure.leaving("庆余年", null, false, true));
        // Words that are not to be shown (user 2026-11-30).
        String text = VodOpenFailure.leaving("庆余年", "请求异常", false, true);
        assertFalse(text, text.contains("请求异常"));
    }

    @Test
    public void aLongReasonAndALongNameAreCut() {
        String text = VodOpenFailure.leaving("很长的片名".repeat(10), "出错了\n".repeat(40), false, false);
        assertEquals("《" + "很长的片名".repeat(4) + "…》打不开：" + "出错了 ".repeat(15) + "…\n可再按一次重试", text);
    }

    @Test
    public void aSourcePickedForTheTitleInHandIsNamed() {
        assertEquals("「甲」打不开：分享已失效\n可在其他来源里改选", VodOpenFailure.staying("甲", "分享已失效", true, true));
        assertEquals("这个片源打不开：这个片源里没有可播放的内容", VodOpenFailure.staying("", "", true, false));
    }
}
