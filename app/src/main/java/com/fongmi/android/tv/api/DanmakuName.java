package com.fongmi.android.tv.api;

import com.fongmi.android.tv.bean.Danmaku;

import java.util.Locale;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * A result's name as the list to pick from shows it: show and episode, with the platform apart. Search services send
 * both in one line, some twice (某剧(2025)【电视剧】from qq - 【qq】 第05集). Empty for one without a name of its own.
 */
public record DanmakuName(String text, String platform) {

    private static final Pattern FROM = Pattern.compile("(?i)(?<![a-z])\\s*from\\s+([a-z0-9_&.]+)(?=\\s*(?:-|$))");
    private static final Pattern NOTE = Pattern.compile("【([^】]*)】");
    private static final Pattern KIND = Pattern.compile("电视剧|电影|综艺|动漫|动画|纪录片|短剧|剧集|少儿|其他");
    private static final Pattern DASH = Pattern.compile("\\s+-(?:\\s+-)*(?:\\s+|$)");
    private static final Map<String, String> PLATFORMS = Map.ofEntries(
            Map.entry("qq", "腾讯视频"), Map.entry("tencent", "腾讯视频"), Map.entry("qiyi", "爱奇艺"), Map.entry("iqiyi", "爱奇艺"),
            Map.entry("youku", "优酷"), Map.entry("mgtv", "芒果TV"), Map.entry("imgo", "芒果TV"), Map.entry("bilibili", "哔哩哔哩"),
            Map.entry("bilibili1", "哔哩哔哩"), Map.entry("renren", "人人"), Map.entry("hanjutv", "韩剧TV"), Map.entry("bahamut", "巴哈姆特"),
            Map.entry("dandan", "弹弹"), Map.entry("sohu", "搜狐"), Map.entry("leshi", "乐视"), Map.entry("migu", "咪咕"), Map.entry("xigua", "西瓜"));

    /** Read once for each name (DanmakuMatch): the list is drawn anew at every change. */
    public static DanmakuName of(Danmaku item) {
        return DanmakuMatch.nameOf(item);
    }

    static DanmakuName of(String said) {
        String name = said.trim(), platform = "";
        Matcher from = FROM.matcher(name);
        if (from.find()) {
            platform = platform(from.group(1));
            name = from.replaceFirst(" ");
        }
        StringBuilder text = new StringBuilder();
        int end = 0;
        for (Matcher note = NOTE.matcher(name); note.find(); end = note.end()) {
            String mark = note.group(1).trim(), known = PLATFORMS.get(mark.toLowerCase(Locale.ROOT));
            text.append(name, end, note.start());
            if (known != null) platform = known;
            else if (!KIND.matcher(mark).matches() && !mark.equalsIgnoreCase(platform)) text.append(note.group());
            else text.append(' ');
        }
        String shown = DASH.matcher(text.append(name.substring(end))).replaceAll(" ").replaceAll("\\s+", " ").trim();
        // A copy: kept under the name itself, which has to be let go with its danmaku.
        return new DanmakuName(shown.isEmpty() ? new String(said.trim()) : shown, platform);
    }

    /** qq&qiyi: one found on several. */
    private static String platform(String names) {
        StringBuilder result = new StringBuilder();
        for (String name : names.split("&")) {
            if (name.isEmpty()) continue;
            if (result.length() > 0) result.append('、');
            result.append(PLATFORMS.getOrDefault(name.toLowerCase(Locale.ROOT), name));
        }
        return result.toString();
    }
}
