package com.fongmi.android.tv.discovery;

/**
 * What 电影筛选 / 电视筛选, 短剧漫剧 and a search say when there is no source to ask at all. Both tabs browse the configuration's own
 * sources, so without one the round ends at once with nothing: the page stayed blank under 暂无符合条件的站源内容,
 * which reads as "nothing matches" and not as "add a configuration first". New users went from one of these
 * tabs to the other and back (a Skyworth box, 3.7.1, 2026-12-11: seven such rounds in two minutes, each 2-15ms).
 */
public final class SourceEmptyNotice {
    public static final String UNCONFIGURED = "还没有添加片源配置，请先在主页的「配置」里添加";
    public static final String NOT_LOADED = "片源配置还没有加载好，加载完成后这里会自动刷新";

    private SourceEmptyNotice() {}

    /** The log's word for the round, null when there are sources and the round says what it found. */
    public static String outcome(boolean configured, boolean sites) {
        return sites ? null : configured ? "not_loaded" : "unconfigured";
    }

    /** The line shown on the empty page, null when there are sources. */
    public static String text(boolean configured, boolean sites) {
        return text(configured, sites, null);
    }

    /** found: what the page has to say when there are sources, and none of the kind it needs (短剧漫剧, one to search). */
    public static String text(boolean configured, boolean sites, String found) {
        return sites ? found : configured ? NOT_LOADED : UNCONFIGURED;
    }
}
