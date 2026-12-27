package com.fongmi.android.tv.api;

import com.fongmi.android.tv.bean.Danmaku;

import java.text.Normalizer;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.WeakHashMap;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Which of a danmaku search's results belongs to the playing episode, read from the names alone (#103, 2026-12-26:
 * wrong danmaku; only episode numbers used to be compared, so another season, the other half, a trailer or another
 * show of the same number was taken). A result whose title is clearly another show is left out first, then season,
 * date, episode, 上/下 and extra versions are compared. Unsure means none: danmaku of something else is worse than no
 * danmaku, and 换弹幕 lists every result.
 *
 * Patterns run on Android's own regex engine too: a literal } or ] is always escaped here.
 */
public final class DanmakuMatch {

    private static final String HAN = "\\u4e00-\\u9fff";
    private static final Pattern EPISODE = Pattern.compile("第\\s*([0-9]{1,4}|[零〇一二两三四五六七八九十百]{1,6})\\s*[集话話期回]"
            + "|(?i)(?<![a-z])(?:episode|ep?)\\s*0*([0-9]{1,4})(?![0-9])|([0-9]{1,4})\\s*[集话話]");
    private static final Pattern BARE_NUMBER = Pattern.compile("[0-9]{1,4}");
    /** 更新至12集, 全40集: how many there are, not which one this is. */
    private static final Pattern TOTAL = Pattern.compile("(?:更新?至|全|共)\\s*第?\\s*[0-9]{1,4}\\s*[集期话話回]|[0-9]{1,4}\\s*[集期话話回]全");
    private static final Pattern DATE = Pattern.compile("(?<![0-9])(20[0-9]{2})(?:([01][0-9])([0-3][0-9])|\\s*[-./年]\\s*([0-9]{1,2})\\s*[-./月]\\s*([0-9]{1,2}))(?![0-9])");
    private static final Pattern YEAR = Pattern.compile("(?<![0-9])((?:19|20)[0-9]{2})(?![0-9])");
    /** Only a season that is named: the number a title ends with (战狼2, 24小时, 1917) can be anything. */
    private static final Pattern SEASON = Pattern.compile("第\\s*([0-9]{1,2}|[一二三四五六七八九十]{1,3})\\s*(?:季(?!度)|部(?![分队门落]))"
            + "|(?i)(?<![a-z0-9])(?:season\\s*|s)([0-9]{1,2})(?=\\s*e|[^0-9a-z]|$)");
    private static final Pattern ROMAN = Pattern.compile("(?<=[" + HAN + "])\\s?(III|II|IV)(?![A-Za-z])");

    /** Never a main episode: 番外1 is not episode 1. */
    private static final String EXTRAS = "加更|纯享|预告|花絮|彩蛋|特辑|番外|先导|幕后|抢先看|精编|精华|速看|解说|直拍|衍生|特别篇|特别节目|特典|reaction|special|ova|oad|sp";
    private static final String EXTRA_TAIL = "(?:版|片|篇|集|期)?";
    /** Only where a name ends: 第5集 彩蛋大王来了 is an episode's own title. */
    private static final Pattern EXTRA_END = Pattern.compile("(?i)(?<![a-z])(" + EXTRAS + ")" + EXTRA_TAIL + "\\s*[(\\[【]?[上中下]?[)\\]】]?[\\s:·_-]*$");
    private static final Pattern EXTRA_NUMBER = Pattern.compile("(?i)(?<![a-z])(" + EXTRAS + ")" + EXTRA_TAIL + "\\s*0*([0-9]{1,3})(?![0-9])");
    private static final Pattern EXTRA_BEHIND = Pattern.compile("(?i)^\\s*[(\\[【·:_-]?\\s*(?:[上中下]\\s*)?(" + EXTRAS + ")" + EXTRA_TAIL + "\\s*[(\\[【]?[上中下]?[)\\]】]?\\s*$");
    /** 第3期 下一站 is no second half: what follows 上/中/下 must not go on in Chinese. */
    private static final Pattern PART_BEHIND = Pattern.compile("(?i)^\\s*[(\\[【·:_-]?\\s*([上中下])(?:集|部|半|篇)?(?=$|[^" + HAN + "]|" + EXTRAS + ")");
    private static final Pattern PART_END = Pattern.compile("(?i)(?:^|[^" + HAN + "]|" + EXTRAS + ")([上中下])(?:集|部|篇)?\\s*[)\\]】]?\\s*$");

    /** What stands in a drive file's name beside the episode: sizes, resolutions, codecs, sound, years. */
    private static final Pattern NOISE = Pattern.compile("(?i)\\[(?![0-9]{1,3}\\])[^\\]]*\\]|\\((?![0-9]{1,3}\\))[^)]*\\)|【(?![0-9]{1,3}】)[^】]*】"
            + "|\\.(?:mp4|mkv|avi|ts|m2ts|rmvb|flv|mov|wmv|iso)\\s*$|[0-9]{3,4}\\s*[x×]\\s*[0-9]{3,4}|(?:hd|bd|ts|tc|web)?-?[0-9]{3,4}[pi](?![a-z])"
            + "|(?:hd|bd|ts|tc)-?[0-9]{3,4}(?![0-9])|(?<![0-9])[248]k(?![a-z])|[hx]\\.?26[456]|hdr\\s*10\\+?|[0-9]{1,2}\\s*bit|[0-9]{2,3}\\s*(?:fps|帧)"
            + "|(?:ddp?|e?ac|aac|dts|truehd|atmos)\\s*-?\\s*[0-9](?:\\.[0-9])?|(?<![0-9])[257]\\.1(?![0-9])|[0-9]+(?:\\.[0-9]+)?\\s*[tgm]b?(?![a-z])|(?<![0-9])(?:19|20)[0-9]{2}(?![0-9])");
    private static final Pattern DIGIT = Pattern.compile("[0-9]");
    private static final Pattern DIGITS = Pattern.compile("(?<![0-9])[0-9]{1,4}(?![0-9])");
    private static final Pattern NUMBER_END = Pattern.compile("[\\s_.\\-\\[(【]0*([0-9]{1,3})\\s*[)\\]】]?\\s*$");

    private static final Pattern TITLE_MARKS = Pattern.compile("[《》「」『』]");
    private static final Pattern LEADING_NOTE = Pattern.compile("^\\s*(?:\\[[^\\]]*\\]|【[^】]*】|\\([^)]*\\))\\s*");
    private static final Pattern TITLE_END = Pattern.compile("[(\\[【]|\\s[-–—|](?:\\s|$)|(?<=[^a-zA-Z\\s])\\s+from\\s");
    /** Behind a title, and nothing of it: picture, dub, state of release. */
    private static final Pattern DECORATION = Pattern.compile("(?i)[\\s·._-]*(?:[0-9]{3,4}p|(?<![0-9])[248]k|hdr|蓝光|超清|高清|高码率?|臻彩|杜比(?:视界)?|国粤双语|双语|国语|粤语|普通话|中字|中文字幕|连载中?|更新中|完结|未删减|完整)(?:版|配音)*\\s*$");
    /** What the lines of a film call it: how it looks and sounds, and nothing of what it is. */
    private static final Pattern VERSION = Pattern.compile("(?i)(?:正片|全片|完整|电影|原画|蓝光|超清|高清|标清|臻彩|杜比|视界|国粤|双语|国语|粤语|普通话|英语|原声|中英|双字|中字|中文|字幕|无水印|版|配音"
            + "|web-?dl|webrip|web|dvd|hdr|hd|bd|ts|tc|[0-9]{3,4}p|[248]k|[\\s·._+/()\\[\\]-])*");
    /** 腾讯视频 某剧: where it runs, not what it is called. */
    private static final Pattern PLATFORM = Pattern.compile("(?i)^(?:腾讯|爱奇艺|优酷|芒果|哔哩哔哩|b站|搜狐|乐视|咪咕|西瓜|人人|弹弹)(?:视频|影视|tv|play)?(?:[\\s:·_-]+|$)");
    private static final Pattern SEPARATORS = Pattern.compile("[^\\p{L}\\p{N}]+");
    private static final Pattern LATIN_SPACE = Pattern.compile("(?<=[a-z0-9])\\s+(?=[a-z0-9])");

    // How a result's title stands to the one asked for, best first.
    private static final int SAME = 0, RELATED = 1, UNKNOWN = 2, OTHER = -1;
    private static final int TITLE_STEP = 1000;

    /**
     * What a name says. series: all that stands before the episode, normalized; words and head: the title within it,
     * as written and normalized; number -1, season -1, date null, part "" when not said.
     */
    private record Label(String series, String words, String head, Set<Integer> years, int season, int number, String date, String part, Set<String> extras, boolean loose) {

        private static final Label NOTHING = new Label("", "", "", Set.of(), -1, -1, null, "", Set.of(), false);

        boolean listed() {
            return number >= 0 || date != null;
        }

        boolean film() {
            return !listed() && part.isEmpty() && extras.isEmpty();
        }

        Label numbered(int number) {
            return new Label(series, words, head, years, season, number, date, part, extras, loose);
        }
    }

    // Two dozen patterns run over each name, and an answer has up to 128 of them, too much for a slow TV's main thread
    // while a film plays. Read once where the answer arrives (read), and kept as long as the name is.
    private static final Map<String, Label> LABELS = Collections.synchronizedMap(new WeakHashMap<>());

    /** The show a result belongs to, kept so that the next episode's danmaku comes from the same one. extras: what it is and the playing episode is not (a 番外). */
    public record Show(String series, String head, Set<Integer> years, int season, Set<String> extras) {
    }

    private DanmakuMatch() {
    }

    /** The names of an answer, on the thread it came on. */
    static List<Danmaku> read(List<Danmaku> items) {
        for (Danmaku item : items) labelOf(item);
        return items;
    }

    /** Without a name of its own the bean answers its address, which says nothing here. */
    private static Label labelOf(Danmaku item) {
        if (!item.isNamed()) return Label.NOTHING;
        Label label = LABELS.get(item.getName());
        if (label == null) LABELS.put(item.getName(), label = label(item.getName()));
        return label;
    }

    /** The playing episode's danmaku among these, or null when none is surely its. */
    public static Danmaku pick(List<Danmaku> items, String title, String episode) {
        Label wanted = wanted(title, episode);
        return pick(items, labels(items, wanted), wanted);
    }

    /** The one of this episode in the show the user picked before, on the same platform first; null when that show has none. */
    public static Danmaku follow(List<Danmaku> items, Show show, String episode) {
        Label asked = wanted("", episode);
        // The user's word goes for the show: only an episode that names another season than the show does is not in it.
        int season = show.season > 0 && asked.season > 0 ? asked.season : show.season;
        Set<String> extras = new HashSet<>(asked.extras);
        extras.addAll(show.extras);
        Label wanted = new Label("", "", "", Set.of(), season, asked.number, asked.date, asked.part, extras, false);
        List<Label> labels = labels(items, wanted);
        Danmaku found = pickOf(items, labels, wanted, label -> label.series.equals(show.series));
        return found != null ? found : pickOf(items, labels, wanted, label -> !show.head.isEmpty() && label.head.equals(show.head) && label.season == show.season && !otherYears(label.years, show.years));
    }

    /** Null when the name says no show. */
    public static Show show(List<Danmaku> items, Danmaku item, String episode) {
        int index = items.indexOf(item);
        if (index < 0) return null;
        Label playing = wanted("", episode), label = labels(items, playing).get(index);
        Set<String> extras = new HashSet<>(label.extras);
        extras.removeAll(playing.extras);
        return label.series.isEmpty() ? null : new Show(label.series, label.head, label.years, label.season, extras);
    }

    /** For the list the user picks from: this episode's first, the likeliest on top, the others as the API has them. None is left out. */
    public static List<Danmaku> order(List<Danmaku> items, String title, String episode) {
        Label wanted = wanted(title, episode);
        List<Label> labels = labels(items, wanted);
        int[] ranks = ranks(labels, wanted);
        int best = pick(labels, ranks, wanted);
        List<Integer> order = new ArrayList<>();
        for (int i = 0; i < ranks.length; i++) order.add(i);
        order.sort(Comparator.comparingInt(i -> i == best ? -1 : ranks[i] < 0 || !same(wanted, labels.get(i)) ? Integer.MAX_VALUE : ranks[i]));
        List<Danmaku> result = new ArrayList<>();
        for (int i : order) result.add(items.get(i));
        return result;
    }

    /** The same episode of the same title, as other lines and sources name it. */
    public static boolean sameEpisode(String title, String episode, String otherTitle, String otherEpisode) {
        Label one = wanted(title, episode), other = wanted(otherTitle, otherEpisode);
        if (!Objects.equals(title, otherTitle) && (one.head.isEmpty() || !one.head.equals(other.head) || one.season != other.season || otherYears(one.years, other.years))) return false;
        if (Objects.equals(episode, otherEpisode) || VERSION.matcher(text(episode)).matches() && VERSION.matcher(text(otherEpisode)).matches()) return true;
        return one.listed() && one.season == other.season && one.number == other.number && Objects.equals(one.date, other.date) && one.part.equals(other.part) && one.extras.equals(other.extras);
    }

    /** One title however a source decorates it (某剧, 某剧[4K], 某剧 更新至12集); another season is another title. */
    public static String titleKey(String title) {
        Label label = label(title);
        return (label.head.isEmpty() ? plain(text(title)) : label.head) + "#" + Math.max(1, label.season) + (label.extras.isEmpty() ? "" : label.extras);
    }

    private interface Belongs {
        boolean test(Label label);
    }

    private static Danmaku pickOf(List<Danmaku> items, List<Label> labels, Label wanted, Belongs belongs) {
        List<Danmaku> own = new ArrayList<>();
        List<Label> ownLabels = new ArrayList<>();
        for (int i = 0; i < items.size(); i++) {
            if (!belongs.test(labels.get(i))) continue;
            own.add(items.get(i));
            ownLabels.add(labels.get(i));
        }
        return pick(own, ownLabels, wanted);
    }

    private static Danmaku pick(List<Danmaku> items, List<Label> labels, Label wanted) {
        int best = pick(labels, ranks(labels, wanted), wanted);
        return best < 0 ? null : items.get(best);
    }

    private static int[] ranks(List<Label> labels, Label wanted) {
        int[] ranks = new int[labels.size()];
        for (int i = 0; i < ranks.length; i++) ranks[i] = rank(wanted, labels.get(i));
        return ranks;
    }

    private static int pick(List<Label> labels, int[] ranks, Label wanted) {
        List<Integer> fitting = new ArrayList<>();
        for (int i = 0; i < ranks.length; i++) if (ranks[i] >= 0) fitting.add(i);
        List<Integer> episodes = new ArrayList<>();
        for (int i : fitting) if (same(wanted, labels.get(i))) episodes.add(i);
        if (!episodes.isEmpty()) return best(labels, ranks, episodes);
        boolean listed = false, single = true;
        for (int i : fitting) {
            if (!labels.get(i).listed()) continue;
            listed = true;
            single &= labels.get(i).number == 1 && labels.get(i).date == null;
        }
        // Episodes of the show, and none of them is this one: the first, usually episode 1, used to be shown on
        // whatever played (user 2026-11-29). Only a film may be listed as its only episode.
        if (listed && !(wanted.film() && single)) return -1;
        // Results that say nothing about episodes are the API's own choice.
        return best(labels, ranks, fitting);
    }

    private static int best(List<Label> labels, int[] ranks, List<Integer> among) {
        int best = -1;
        for (int i : among) if (best < 0 || ranks[i] < ranks[best]) best = i;
        if (best < 0) return -1;
        // Several shows whose titles only resemble the one asked for, or remakes under one title: nothing says which it is.
        Label taken = labels.get(best);
        int title = ranks[best] / TITLE_STEP;
        for (int i : among) {
            Label other = labels.get(i);
            if (title == UNKNOWN || ranks[i] / TITLE_STEP != title) continue;
            if (title == RELATED && !other.head.equals(taken.head) || otherYears(other.years, taken.years)) return -1;
        }
        return best;
    }

    private static boolean same(Label wanted, Label it) {
        if (wanted.date != null && wanted.date.equals(it.date)) return true;
        if (wanted.number >= 0 && wanted.number == it.number) return true;
        return !wanted.listed() && !it.listed() && !wanted.film() && wanted.part.equals(it.part) && wanted.extras.equals(it.extras);
    }

    /** -1 when the two contradict each other, else the lower the likelier. */
    private static int rank(Label wanted, Label it) {
        if (wanted.date != null && it.date != null && !wanted.date.equals(it.date)) return -1;
        if (!wanted.extras.equals(it.extras)) return -1;
        boolean sequel = sequel(wanted, it) || sequel(it, wanted);
        int title = sequel ? SAME : title(wanted, it);
        int season = sequel ? 0 : season(wanted, it);
        int part = part(wanted.part, it.part);
        if (title == OTHER || season < 0 || part < 0) return -1;
        return title * TITLE_STEP + season * 100 + part * 10 + (it.loose ? 1 : 0);
    }

    /** 庆余年2 is 庆余年 第二季, 神雕侠侣2006 is 神雕侠侣(2006). The number alone never says so: the other name has to. */
    private static boolean sequel(Label bare, Label told) {
        if (told.head.isEmpty()) return false;
        if (told.season > 0 && bare.season <= 0 && bare.head.equals(told.head + told.season)) return true;
        for (int year : told.years) if (bare.head.equals(told.head + year)) return true;
        return false;
    }

    private static int title(Label wanted, Label it) {
        if (wanted.head.isEmpty() || it.head.isEmpty()) return UNKNOWN;
        if (otherYears(wanted.years, it.years) && Math.max(wanted.season, it.season) < 2) return OTHER;
        if (wanted.head.equals(it.head)) return SAME;
        // A title in another language: the names cannot be compared.
        if (chinese(wanted.head) != chinese(it.head)) return UNKNOWN;
        return within(wanted, it) || within(it, wanted) ? RELATED : OTHER;
    }

    /**
     * The whole of one title stands in the other as words of their own (三体 in 三体 动画版). Run on into more words
     * (狂飙时刻), or with a number beside it (战狼 2, 航海王 剧场版9), it is another title. Spaces between Latin words part
     * nothing: House of Cards is not House.
     */
    private static boolean within(Label inner, Label outer) {
        String[] words = SEPARATORS.split(LATIN_SPACE.matcher(text(outer.words).toLowerCase(Locale.ROOT)).replaceAll(""));
        for (int from = 0; from < words.length; from++) {
            StringBuilder run = new StringBuilder();
            for (int to = from; to < words.length && run.length() < inner.head.length(); to++) {
                run.append(words[to]);
                if (inner.head.contentEquals(run)) return !DIGIT.matcher(String.join("", words).replaceFirst(Pattern.quote(inner.head), "")).find();
            }
        }
        return outer.head.startsWith(inner.head) && outer.head.endsWith("版");
    }

    /** A season only one of them names: the first often goes unnamed, a later one missing on one side is doubt. */
    private static int season(Label wanted, Label it) {
        if (wanted.season > 0 && it.season > 0) return wanted.season == it.season ? 0 : -1;
        int named = Math.max(wanted.season, it.season);
        if (named <= 0) return 0;
        return named == 1 ? 1 : wanted.date != null && wanted.date.equals(it.date) ? 2 : -1;
    }

    /** 上 begins where the whole does; the time of a later half says nothing about the whole. */
    private static int part(String wanted, String it) {
        if (wanted.equals(it)) return 0;
        return wanted.isEmpty() && it.equals("上") || it.isEmpty() && wanted.equals("上") ? 1 : -1;
    }

    /** A remake years apart. Platforms disagree by one. */
    private static boolean otherYears(Set<Integer> some, Set<Integer> others) {
        for (int one : some) for (int other : others) if (Math.abs(one - other) <= 1) return false;
        return !some.isEmpty() && !others.isEmpty();
    }

    private static Label wanted(String title, String episode) {
        Label it = label(episode), show = label(title);
        Set<String> extras = new HashSet<>(it.extras);
        extras.addAll(show.extras);
        int number = wantedNumber(episode);
        String part = it.part.isEmpty() && number < 0 && it.date == null ? show.part : it.part;
        return new Label("", show.words, show.head, show.years, it.season > 0 ? it.season : show.season, number, it.date, part, extras, false);
    }

    /**
     * Names that are only told apart by a number at their end (某剧 01, 某剧 02) are episodes too, read so when an
     * episode is asked for and no name says 集 or a date. A single one must be the title asked for and a number.
     */
    private static List<Label> labels(List<Danmaku> items, Label wanted) {
        List<Label> labels = new ArrayList<>();
        boolean listed = false;
        for (Danmaku item : items) {
            Label label = labelOf(item);
            listed |= label.listed();
            labels.add(label);
        }
        if (wanted.number < 0 || listed) return labels;
        List<Label> numbered = new ArrayList<>();
        Set<String> seen = new HashSet<>();
        for (Danmaku item : items) {
            Matcher matcher = NUMBER_END.matcher(item.isNamed() ? text(item.getName()) : "");
            if (!matcher.find()) return labels;
            Label label = label(matcher.replaceFirst(""));
            int number = Integer.parseInt(matcher.group(1));
            if (!seen.add(label.series + "\n" + number)) return labels;
            numbered.add(label.numbered(number));
        }
        if (numbered.size() == 1 && (wanted.head.isEmpty() || !wanted.head.equals(numbered.get(0).head))) return labels;
        return numbered;
    }

    private static Label label(String name) {
        String text = TOTAL.matcher(text(name)).replaceAll(" ").trim();
        if (text.isEmpty()) return Label.NOTHING;
        if (BARE_NUMBER.matcher(text).matches()) return Label.NOTHING.numbered(Integer.parseInt(text));
        Set<String> extras = new HashSet<>();
        Matcher episode = EPISODE.matcher(text), dated = DATE.matcher(text), extra = EXTRA_NUMBER.matcher(text);
        String date = date(text);
        int number = -1, start = text.length(), end = 0;
        if (episode.find()) {
            number = value(episode);
            start = episode.start();
            end = episode.end();
        }
        if (date != null && dated.find()) {
            start = Math.min(start, dated.start());
            end = Math.max(end, dated.end());
        }
        if (end == 0 && extra.find()) {
            extras.add(extra(extra));
            number = Integer.parseInt(extra.group(2));
            start = extra.start();
            end = extra.end();
        }
        String before = text.substring(0, start).trim();
        String behind = end == 0 ? "" : text.substring(end).replaceFirst("^[日号期集]+", "");
        Matcher last = EXTRA_END.matcher(before);
        if (last.find()) extras.add(extra(last));
        Matcher next = EXTRA_BEHIND.matcher(behind);
        if (next.find()) extras.add(extra(next));
        // 第5集 剧情解说 may be the episode's title or a version of it: taken only when nothing better is there.
        boolean loose = end > 0 && extras.isEmpty() && EXTRA_END.matcher(behind).find();
        int season = season(before);
        if (season == 0) {
            // S00E05: specials, in the numbering drives use.
            extras.add("sp");
            season = -1;
        }
        Matcher half = PART_BEHIND.matcher(behind);
        String part = half.find() ? half.group(1) : "";
        if (part.isEmpty() && (half = PART_END.matcher(text)).find()) part = half.group(1);
        Set<Integer> years = new HashSet<>();
        for (Matcher year = YEAR.matcher(before); year.find(); ) years.add(Integer.parseInt(year.group(1)));
        String words = title(before, extras);
        return new Label(plain(before), words, plain(words), years, season, number, date, part, extras, loose);
    }

    /** The title in what stands before the episode: without notes in brackets, season, picture and dub. */
    private static String title(String before, Set<String> extras) {
        String title = TITLE_MARKS.matcher(before).replaceAll(" ");
        for (String rest; !(rest = LEADING_NOTE.matcher(title).replaceFirst("")).equals(title); ) title = rest;
        title = PLATFORM.matcher(TITLE_END.split(title + " ", 2)[0].trim()).replaceFirst("");
        Matcher season = SEASON.matcher(title);
        if (season.find()) title = (plain(title.substring(0, season.start())).isEmpty() ? title.substring(season.end()) : title.substring(0, season.start())).trim();
        title = withoutEnd(DECORATION, title);
        Matcher extra = EXTRA_END.matcher(title);
        if (extra.find() && !plain(title.substring(0, extra.start())).isEmpty()) {
            extras.add(extra(extra));
            title = withoutEnd(DECORATION, title.substring(0, extra.start()).trim());
        }
        return title;
    }

    private static String withoutEnd(Pattern pattern, String title) {
        for (String rest; !(rest = pattern.matcher(title).replaceFirst("").trim()).equals(title) && !plain(rest).isEmpty(); ) title = rest;
        return title;
    }

    private static String extra(Matcher matcher) {
        String word = matcher.group(1).toLowerCase(Locale.ROOT);
        return switch (word) {
            case "特别篇", "特别节目", "special" -> "sp";
            case "oad" -> "ova";
            default -> word;
        };
    }

    /**
     * The playing episode's number: a label (第3集, EP03, 03) first, else the number a drive file's name keeps once
     * sizes, resolutions, codecs and years are out of it. -1 for a date and when there is none.
     */
    static int wantedNumber(String episode) {
        int number = episodeNumber(episode);
        if (number >= 0 || date(episode) != null) return number;
        String text = SEASON.matcher(NOISE.matcher(text(episode)).replaceAll(" ")).replaceAll(" ").trim();
        List<String> found = new ArrayList<>();
        for (Matcher matcher = DIGITS.matcher(text); matcher.find(); ) found.add(matcher.group());
        if (found.isEmpty()) return -1;
        // 05 is written so to be sorted as an episode; else the one the name begins with, else the last.
        for (String digits : found) if (digits.length() > 1 && digits.startsWith("0")) return Integer.parseInt(digits);
        return Integer.parseInt(text.startsWith(found.get(0)) ? found.get(0) : found.get(found.size() - 1));
    }

    /** Episode number in 第3集, 第三集, 3集, EP03 or a bare "03"; -1 when there is none. */
    static int episodeNumber(String name) {
        String text = text(name);
        if (BARE_NUMBER.matcher(text).matches()) return Integer.parseInt(text);
        Matcher matcher = EPISODE.matcher(text);
        return matcher.find() ? value(matcher) : -1;
    }

    /** 20261129, 2026-11-29 or 2026年11月29日 as 20261129; null when the text carries no date. */
    static String date(String name) {
        Matcher matcher = DATE.matcher(text(name));
        if (!matcher.find()) return null;
        boolean compact = matcher.group(2) != null;
        int month = Integer.parseInt(matcher.group(compact ? 2 : 4)), day = Integer.parseInt(matcher.group(compact ? 3 : 5));
        if (month < 1 || month > 12 || day < 1 || day > 31) return null;
        return String.format(Locale.ROOT, "%s%02d%02d", matcher.group(1), month, day);
    }

    private static int season(String text) {
        Matcher matcher = SEASON.matcher(text);
        return matcher.find() ? value(matcher) : -1;
    }

    private static int value(Matcher matcher) {
        for (int group = 1; group <= matcher.groupCount(); group++) {
            String number = matcher.group(group);
            if (number != null) return BARE_NUMBER.matcher(number).matches() ? Integer.parseInt(number) : count(number);
        }
        return -1;
    }

    /** 一 … 九百九十九 (with 〇/零 and 两) to an int; -1 when unparsable. */
    private static int count(String text) {
        String digits = "零一二三四五六七八九";
        int total = 0, current = 0;
        for (char c : text.replace('〇', '零').replace('两', '二').toCharArray()) {
            int digit = digits.indexOf(c);
            if (digit >= 0) current = digit;
            else if (c == '十') { total += (current == 0 ? 1 : current) * 10; current = 0; }
            else if (c == '百') { total += (current == 0 ? 1 : current) * 100; current = 0; }
            else return -1;
        }
        return total + current;
    }

    /** Full-width forms made plain and Roman numerals made numbers (Ⅱ … Ⅹ, and II, III, IV behind a Chinese title). */
    static String text(String name) {
        if (name == null) return "";
        StringBuilder text = new StringBuilder();
        for (char c : name.toCharArray()) {
            if (c >= '\u2161' && c <= '\u2169') text.append(c - '\u2160' + 1);
            else text.append(c);
        }
        Matcher roman = ROMAN.matcher(Normalizer.normalize(text, Normalizer.Form.NFKC).trim());
        StringBuffer result = new StringBuffer();
        while (roman.find()) roman.appendReplacement(result, "II".equals(roman.group(1)) ? "2" : "III".equals(roman.group(1)) ? "3" : "4");
        return roman.appendTail(result).toString();
    }

    private static String plain(String text) {
        return SEPARATORS.matcher(text).replaceAll("").toLowerCase(Locale.ROOT);
    }

    private static boolean chinese(String text) {
        for (char c : text.toCharArray()) if (c >= '\u4e00' && c <= '\u9fff') return true;
        return false;
    }
}
