package com.fongmi.android.tv.utils;

import java.util.regex.Pattern;

/**
 * Notices that come from a source or its plugin in their own words and that the user does not want on
 * screen. 请求异常 (user 2026-11-30: it no longer needs to pop up) is what a source says when one of its
 * requests failed; the text is not the app's (a plugin's strings are encrypted and no log holds it), so
 * it is dropped on both roads it can take: a plugin's own toast and a source's message the app shows.
 * A failure that matters to what the user is doing is still shown where it happens (the player's error,
 * an empty list); only the passing line is gone. The text alone, with at most a short tail after a
 * punctuation mark: a longer sentence that merely starts with it is another notice and stays.
 */
public final class NoticeFilter {

    private static final Pattern REQUEST_ERROR = Pattern.compile("^[\\s\\u3000]*请求异常(?:[\\s\\u3000]*[:：,，!！。.][^\\n]{0,40})?[\\s\\u3000]*$");

    private NoticeFilter() {
    }

    public static boolean unwanted(CharSequence text) {
        return text != null && REQUEST_ERROR.matcher(text).matches();
    }
}
