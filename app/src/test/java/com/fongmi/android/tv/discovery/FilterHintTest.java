package com.fongmi.android.tv.discovery;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

public class FilterHintTest {

    @Test
    public void itIsSaidThreeTimesAndNotAfterTheFirstUse() {
        assertTrue(FilterHint.due(false, 0));
        assertTrue(FilterHint.due(false, 2));
        assertFalse(FilterHint.due(false, 3));
        assertFalse(FilterHint.due(true, 0));
    }

    @Test
    public void itSaysWhereToPressWithTheNameOfTheTab() {
        assertEquals("在「电视筛选」上按确认键，或按菜单键，打开筛选", FilterHint.closed("电视筛选", false));
        assertEquals("再点一次「热播综艺」，打开筛选", FilterHint.closed("热播综艺", true));
    }

    @Test
    public void theOpenPanelSpeaksToTheRemoteOrToTheFinger() {
        assertEquals("左右选择  ·  按确认键看结果", FilterHint.open("电影筛选", false));
        assertEquals("点选即生效  ·  再点「电影筛选」收起", FilterHint.open("电影筛选", true));
    }
}
