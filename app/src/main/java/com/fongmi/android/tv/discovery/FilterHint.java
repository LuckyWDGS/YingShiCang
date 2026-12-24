package com.fongmi.android.tv.discovery;

/**
 * The words that tell how the filter panel is opened and used (user 2026-12-23: 不然用户不知道怎么操作). A line that
 * stayed under the tabs was taken out by the user the day it came (2026-10-10), so the one for the closed panel
 * is said in passing at the bottom of the screen: once an app start, three times in all, and never again once
 * the panel has been opened.
 */
public final class FilterHint {
    static final int MAX = 3;

    private FilterHint() {}

    /** shown: how often it has been said so far; used: the panel has been opened before. */
    public static boolean due(boolean used, int shown) {
        return !used && shown < MAX;
    }

    /** Says where to press: OK on a card opens the film. */
    public static String closed(String tab, boolean touch) {
        return touch ? "再点一次「" + tab + "」，打开筛选" : "在「" + tab + "」上按确认键，或按菜单键，打开筛选";
    }

    /** At the right of the open panel's title. */
    public static String open(String tab, boolean touch) {
        return touch ? "点选即生效  ·  再点「" + tab + "」收起" : "左右选择  ·  按确认键看结果";
    }
}
