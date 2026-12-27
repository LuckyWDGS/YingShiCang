package com.fongmi.android.tv.playback.vod;

import com.fongmi.android.tv.utils.NoticeFilter;

import java.util.regex.Pattern;

/**
 * What is said of a title that does not open. Its page used to close first and the reason came after, as a system toast
 * for a moment or, where the source had given none, not at all: to the user the page flashed and was gone (105 such
 * endings on 22 devices in the logs of 2026-12).
 */
final class VodOpenFailure {

    private static final Pattern SPACE = Pattern.compile("[\\s\\u3000]+");
    private static final Pattern END = Pattern.compile("[。.!！,，;；\\s]+$");
    private static final Pattern AGAIN = Pattern.compile("再试|重试");
    private static final int LONGEST_REASON = 60;
    private static final int LONGEST_NAME = 20;

    private VodOpenFailure() {
    }

    /**
     * The page closes; said on the one behind it. gone: the source has said that there is nothing, or that it is gone;
     * otherwise it can answer the next time. listed: the page behind is a search, which has taken a card that is gone away.
     */
    static String leaving(String name, String said, boolean gone, boolean listed) {
        String reason = reason(said, gone);
        String text = "《" + cut(clean(name), LONGEST_NAME) + "》打不开：" + reason;
        if (gone) return text + (listed ? "\n已暂时从结果里移除，请选其他片源" : "\n可搜索片名，换个片源");
        return AGAIN.matcher(reason).find() ? text : text + "\n可再按一次重试";
    }

    /** Another source was picked for the title in hand, and has nothing to play: the page stays. others: there is one to pick. */
    static String staying(String site, String said, boolean gone, boolean others) {
        String name = clean(site);
        String text = (name.isEmpty() ? "这个片源" : "「" + cut(name, LONGEST_NAME) + "」") + "打不开：" + reason(said, gone);
        return others ? text + "\n可在其他来源里改选" : text;
    }

    private static String reason(String said, boolean gone) {
        String text = NoticeFilter.unwanted(said) ? "" : END.matcher(clean(said)).replaceAll("");
        return !text.isEmpty() ? cut(text, LONGEST_REASON) : gone ? "这个片源里没有可播放的内容" : "暂时没有回应";
    }

    private static String clean(String text) {
        return text == null ? "" : SPACE.matcher(text).replaceAll(" ").trim();
    }

    private static String cut(String text, int longest) {
        return text.codePointCount(0, text.length()) <= longest ? text : text.substring(0, text.offsetByCodePoints(0, longest)) + "…";
    }
}
