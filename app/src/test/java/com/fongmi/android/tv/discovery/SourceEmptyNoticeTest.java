package com.fongmi.android.tv.discovery;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;

import org.junit.Test;

public class SourceEmptyNoticeTest {

    @Test
    public void sourcesAnswerForThemselves() {
        assertNull(SourceEmptyNotice.text(true, true));
        assertNull(SourceEmptyNotice.outcome(true, true));
        // A list of sites with no address behind it (a pushed or local configuration) is still a list of sites.
        assertNull(SourceEmptyNotice.text(false, true));
        assertNull(SourceEmptyNotice.outcome(false, true));
    }

    @Test
    public void noConfigurationPointsAtTheShortcut() {
        assertEquals(SourceEmptyNotice.UNCONFIGURED, SourceEmptyNotice.text(false, false));
        assertEquals("unconfigured", SourceEmptyNotice.outcome(false, false));
    }

    @Test
    public void aKindOfSourceIsMissedOnlyWhereThereAreSources() {
        assertEquals("当前配置没有短剧漫剧片源", SourceEmptyNotice.text(true, true, "当前配置没有短剧漫剧片源"));
        assertEquals(SourceEmptyNotice.NOT_LOADED, SourceEmptyNotice.text(true, false, "当前配置没有短剧漫剧片源"));
        assertEquals(SourceEmptyNotice.UNCONFIGURED, SourceEmptyNotice.text(false, false, "没有启用的搜索源，请先选择搜索源"));
    }

    @Test
    public void aConfigurationStillLoadingSaysSo() {
        assertEquals(SourceEmptyNotice.NOT_LOADED, SourceEmptyNotice.text(true, false));
        assertEquals("not_loaded", SourceEmptyNotice.outcome(true, false));
    }
}
