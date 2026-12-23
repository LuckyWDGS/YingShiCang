package com.fongmi.android.tv.discovery;

/**
 * What 短剧漫剧 says when its source gives nothing. The tab has one source, and that waits for servers of its own: on a
 * phone (2026-12-22) it gave no answer, the page stayed blank for three rounds, 47 seconds, and then said
 * 短剧漫剧加载失败, which reads as a fault of the app.
 */
public final class AiDramaNotice {
    public static final String RETRYING = "短剧漫剧片源没有回应，正在重试…";
    public static final String UNANSWERED = "短剧漫剧片源没有回应，可稍后再试";
    public static final String FAILED = "短剧漫剧加载失败";

    private AiDramaNotice() {}

    /** While the source is asked again by itself. Any other failure is quick, and a line shown so briefly only flashed. */
    public static String retrying(boolean unanswered) {
        return unanswered ? RETRYING : "";
    }

    /** Asked for the last time, with nothing on the page. */
    public static String failed(boolean unanswered) {
        return unanswered ? UNANSWERED : FAILED;
    }
}
