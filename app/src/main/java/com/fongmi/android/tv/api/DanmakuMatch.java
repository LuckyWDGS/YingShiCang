package com.fongmi.android.tv.api;

import com.fongmi.android.tv.bean.Danmaku;
import com.github.catvod.utils.Trans;

import java.text.Normalizer;
import java.util.ArrayList;
import java.util.Collections;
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
 * danmaku, and 换弹幕 lists every result. Everything is compared in simplified characters, whatever the device's own are.
 *
 * Patterns run on Android's own regex engine too: a literal } or ] is always escaped here.
 */
public final class DanmakuMatch {

    private static final String HAN = "\\u4e00-\\u9fff";
    private static final Pattern EPISODE = Pattern.compile("第\\s*([0-9]{1,4}|[零〇一二两三四五六七八九十百]{1,6})\\s*[集话話期回]"
            + "|(?i)(?<![a-z])(?:episode|ep?)\\s*0*([0-9]{1,4})(?![0-9])|([0-9]{1,4})\\s*[集话話]");
    private static final Pattern BARE_NUMBER = Pattern.compile("[0-9]{1,4}");
    /** 更新至12集, 全40集, (80集) 第5集: how many there are, not which one this is. */
    private static final Pattern TOTAL = Pattern.compile("(?:更新?至|全|共)\\s*第?\\s*[0-9]{1,4}\\s*[集期话話回]|(?<!加)更新?\\s*[0-9]{1,4}(?:\\s*[集期话回]|$)|[0-9]{1,4}\\s*[集期话話回]全"
            + "|[(\\[【]\\s*(?:[0-9]{1,4}\\s*[-~至到]\\s*)?[0-9]{1,4}\\s*集\\s*[)\\]】](?=.*第)");
    /** Between two episodes, and neither of them. */
    private static final Pattern FRACTION = Pattern.compile("第\\s*0*([0-9]{1,3}\\.[0-9])\\s*[集期话回]|^[(\\[【\\s]*0*([0-9]{1,3}\\.5)[)\\]】\\s]*$");
    /** 第3-4集: two in one file, which begins as the first of them does. 05-24期 is a day. */
    private static final Pattern RANGE = Pattern.compile("(?<![0-9a-zA-Z./-])(?:第\\s*|(?=[0-9\\s~—–至到-]+[集话]))([0-9]{1,4})\\s*集?\\s*[-~—–至到]\\s*第?\\s*([0-9]{1,4})\\s*[集期话回]");
    private static final Pattern DATE = Pattern.compile("(?<![0-9])(20[0-9]{2})(?:([01][0-9])([0-3][0-9])|\\s*[-./年]\\s*([0-9]{1,2})\\s*[-./月]\\s*([0-9]{1,2}))(?![0-9])");
    /** 5月24日, 05-24期: neither episode 5 nor 24, and without its year no day to compare. */
    private static final Pattern DAY = Pattern.compile("(?<![0-9])(?:[0-9]|1[0-2]|0[1-9])\\s*月\\s*[0-9]{1,2}|(?<![0-9a-zA-Z.-])(?:0[1-9]|1[0-2])[-.](?:0[1-9]|[12][0-9]|3[01])\\s*(?:期|$)");
    private static final Pattern YEAR = Pattern.compile("(?<![0-9])((?:19|20)[0-9]{2})(?![0-9])");
    /** Only a season that is named: the number a title ends with (战狼2, 24小时, 1917) can be anything. */
    private static final Pattern SEASON = Pattern.compile("第\\s*([0-9]{1,2}|[一二三四五六七八九十]{1,3})\\s*(?:季(?!度)|部(?![分队门落]))"
            + "|(?i)(?<![a-z0-9])(?:season\\s*|s)([0-9]{1,2})(?=\\s*e|[^0-9a-z]|$)");
    private static final Pattern NOTED_SEASON = Pattern.compile("(?<=[" + HAN + "])(?<![局集章回篇外话期])\\s*[(（【\\[]\\s*([一二三四五六七八九十]{1,3})\\s*[)）】\\]]");
    private static final Pattern ROMAN = Pattern.compile("(?<=[" + HAN + "])\\s?(III|II|IV)(?![A-Za-z])");

    /** Never a main episode: 番外1 is not episode 1. */
    private static final String EXTRAS = "加更|纯享|预告|花絮|彩蛋|特辑|番外|先导|幕后|抢先看|精编|精华|速看|解说|直拍|衍生|特别篇|特别节目|特典|片花|片段|未播|陪看|超前营业|会员(?=版)|总集|reaction|special|ova|oad|sp|pv|cm|menu|nc(?:op|ed)|plus";
    private static final String EXTRA_TAIL = "(?:版|片|篇|集|期)?";
    /** 上, 上集, 上半场. */
    private static final String PART_TAIL = "(?:集|部|篇|半[场部]?)?", PART = "[上中下]" + PART_TAIL;
    /** Only where a name ends: 第5集 彩蛋大王来了 is an episode's own title. */
    private static final Pattern EXTRA_END = Pattern.compile("(?i)(?<![a-z])(" + EXTRAS + ")" + EXTRA_TAIL + "\\s*[(\\[【]?(?:" + PART + ")?[)\\]】]?[\\s:·_-]*$");
    private static final Pattern EXTRA_NUMBER = Pattern.compile("(?i)(?<![a-z])(" + EXTRAS + ")" + EXTRA_TAIL + "\\s*0*([0-9]{1,3})(?![0-9])");
    private static final Pattern EXTRA_BEHIND = Pattern.compile("(?i)^\\s*[(\\[【·:_-]?\\s*(?:" + PART + "[)\\]】]?\\s*)?(" + EXTRAS + ")" + EXTRA_TAIL + "(?:(?:" + EXTRAS + ")" + EXTRA_TAIL + ")?\\s*[(\\[【]?(?:" + PART + ")?[)\\]】]?\\s*$");
    /** 第3期 下一站 is no second half: what follows 上/中/下 must not go on in Chinese. */
    private static final Pattern PART_BEHIND = Pattern.compile("(?i)^\\s*[(\\[【·:_-]?\\s*([上中下])" + PART_TAIL + "(?=$|[^" + HAN + "]|" + EXTRAS + ")");
    /** A title that is nothing else is no half: there is a film called 下半场. */
    private static final Pattern PART_ALONE = Pattern.compile(PART);
    /** 赤壁(下)(2009). */
    private static final Pattern PART_NOTE = Pattern.compile("[(\\[【]\\s*([上中下])" + PART_TAIL + "\\s*[)\\]】]");
    private static final Pattern PART_END = Pattern.compile("(?i)(?:^|[^" + HAN + "]|" + EXTRAS + ")([上中下])" + PART_TAIL + "\\s*[)\\]】]?\\s*$");

    private static final String MEDIA = "\\.(?:mp4|mkv|avi|ts|m2ts|rmvb|rm|flv|mov|wmv|iso|m4v|mpe?g|webm|3gp|vob|m3u8|mpd|strm|mp3|m4a|flac)\\s*$";
    private static final Pattern MEDIA_END = Pattern.compile("(?i)" + MEDIA);
    /** What stands in a drive file's name beside the episode: sizes, resolutions, codecs, sound, years. */
    private static final Pattern NOISE = Pattern.compile("(?i)\\[(?![0-9]{1,3}\\])[^\\]]*\\]|\\((?![0-9]{1,3}\\))[^)]*\\)|【(?![0-9]{1,3}】)[^】]*】"
            + "|" + MEDIA + "|[0-9]{3,4}\\s*[x×]\\s*[0-9]{3,4}|(?:hd|bd|ts|tc|web)?-?[0-9]{3,4}[pi](?![a-z])"
            + "|(?:hd|bd|ts|tc)-?[0-9]{3,4}(?![0-9])|(?<![0-9])[248]k(?![a-z])|[hx]\\.?26[456]|hdr\\s*10\\+?|[0-9]{1,2}\\s*bit|[0-9]{2,3}\\s*(?:fps|帧)"
            + "|(?:ddp?|e?ac|aac|dts|truehd|atmos)\\s*-?\\s*[0-9](?:\\.[0-9])?|(?<![0-9])[257]\\.1(?![0-9]|\\s*[tgm]b?(?![a-z]))|[0-9]+(?:\\.[0-9]+)?\\s*[tgm]b?(?![a-z])|(?<![0-9])(?:19|20)[0-9]{2}(?![0-9])");
    private static final Pattern NOTE = Pattern.compile("[\\[(【](?![0-9]{1,3}[\\])】])([^\\])】]*)[\\])】]");
    private static final Pattern LETTER = Pattern.compile("\\p{L}");
    private static final Pattern DIGIT = Pattern.compile("[0-9]");
    private static final Pattern DIGITS = Pattern.compile("(?<![0-9])[0-9]{1,4}(?![0-9])");
    /** 某剧 05(腾讯), or behind the platform and before its own title: 某剧 - 【bilibili】 5 死者的幻影. */
    private static final Pattern NUMBER_END = Pattern.compile("[\\s_.\\-\\[(【]0*([0-9]{1,3})\\s*[)\\]】]?\\s*(?:[(\\[【][^)\\]】0-9]*[)\\]】]\\s*)?$|(?<=】)\\s*0*([0-9]{1,3})[\\s_.、-]+[^0-9\\s].*$");

    private static final Pattern TITLE_MARKS = Pattern.compile("[《》「」『』]");
    private static final Pattern LEADING_NOTE = Pattern.compile("^\\s*(?:\\[[^\\]]*\\]|【[^】]*】|\\([^)]*\\))\\s*");
    private static final Pattern TITLE_END = Pattern.compile("[(\\[【]|\\s[-–—|](?:\\s|$)|(?<=[^a-zA-Z\\s])\\s+from\\s");
    private static final String DUB = "[国粤台中日英韩泰]配";
    /** Behind a title, and nothing of it: picture, dub, state of release. */
    private static final Pattern DECORATION = Pattern.compile("(?i)[\\s·._-]*(?:[0-9]{3,4}p|(?<![0-9])[248]k|[0-9]{2,3}\\s*(?:fps|帧)|hdr|蓝光|原画|超清|高清|高码率?|臻彩|杜比(?:视界)?|" + DUB + "|国粤双语|双语|国语|粤语|普通话|中英双字|双字|中字|内嵌|内封|简繁|简中|繁中|官方|中文|字幕|无水印|连载中?|更新中|完结|未删减|完整|正片|全片"
            + "|(?<![a-z])(?:hd|bd|ts|tc|dvd|sdr|dv|hq|hevc|web-?dl|webrip))(?:版|配音)*\\s*$");
    /** What the lines of a film call it: how it looks and sounds, and nothing of what it is. */
    private static final Pattern VERSION_WORD = Pattern.compile("(?i)(?:正片|全片|全集|完整|抢先版|(?:在线|立即|点击)?播放|电影|" + DUB + "|原画|蓝光|超清|高清|标清|高码率?|臻彩|杜比|视界|国粤|双语|国语|粤语|普通话|英语|原声|中英|双字|中字|中文|简体|繁体|简繁|简中|繁中|字幕|内嵌|内封|无水印|版|配音"
            + "|blu-?ray|remux|web-?dl|webrip|web|dvd|hevc|avc|aac|ac3|dts|ddp|flac|sdr|hdr|hq|dv|hd|bd|ts|tc|[0-9]{3,4}p|[248]k|[\\s·._+/()\\[\\]-])");
    private static final Pattern VERSION = Pattern.compile(VERSION_WORD.pattern() + "*");
    /** The same film, cut or restored. */
    private static final Pattern CUT = Pattern.compile("(?:加长|导演剪辑|剪辑|终极|未删减|修复|重制|重映|纪念|典藏)版");
    /** A title that holds films of other names. */
    private static final Pattern COLLECTION = Pattern.compile("合集|合辑|系列|专场|影单|片单|部曲|collection");
    /** 腾讯视频 某剧: where it runs, not what it is called. */
    private static final Pattern PLATFORM = Pattern.compile("(?i)^(?:腾讯|爱奇艺|优酷|芒果|哔哩哔哩|b站|搜狐|乐视|咪咕|西瓜|人人|弹弹)(?:视频|影视|tv|play)?(?:[\\s:·_-]+|$)");
    private static final Pattern PLATFORM_NOTE = Pattern.compile("(?i)from\\s+[a-z0-9_&.]+|【[^】]*】");
    private static final Pattern SEPARATORS = Pattern.compile("[^\\p{L}\\p{N}]+");
    /** What a title says of itself behind its name. Any other word there makes it another show, film or season: 蜘蛛侠：英雄无归, 鬼灭之刃 柱训练篇, 海贼王 真人版. */
    private static final Pattern FORM = Pattern.compile("(?:" + PART + "|全集|大陆|(?:电视|连续|短|网|国产?|日|韩|美)剧|国漫|动画片?|动漫|综艺|.*(?<!剧场|电影|舞台|真人|大神)版)?");
    /** The same behind a Chinese title, where Latin letters are its name in another language; not Z, GT and SEED. */
    private static final Pattern FORM_LATIN = Pattern.compile("(?:(?!.*(?:final|season|movie)).{5,})?");
    /** 仙剑奇侠传三 is 仙剑奇侠传3. */
    private static final Pattern HAN_NUMBER = Pattern.compile("(?<=[" + HAN + "][" + HAN + "])(?<![零一二三四五六七八九十百第])[二三四五六七八九]$");
    /** The number a title ends with. */
    private static final Pattern TITLE_NUMBER = Pattern.compile("(?<![0-9])[0-9]{1,2}$");
    /**
     * A link or a path, which may carry a token or a name of the user's own: with a scheme (CSI:NY and Re:Zero have none),
     * or one the app plays without its //, on a drive, rooted or relative, a file in a folder, with a query or a port.
     */
    private static final Pattern ADDRESS = Pattern.compile("(?is)^\\s*(?:/|\\.{1,2}/|~/|[a-z]:\\S|(?:content|file|https?|ftp|smb|rtmp|rtsp|push|video):\\S"
            + "|[a-z][a-z0-9+.-]+:(?=\\S*[/?=&%|])[!-~]+$)|\\\\|%5c|%2f|://"
            + "|(?<![a-z0-9+.-])(?:magnet|ed2k|thunder|p[2-9]p|mitv|tvbus|tvbox-xg|jianpian):\\S|/.*" + MEDIA
            + "|\\?[a-z0-9_.-]+=\\S|(?:[a-z0-9-]+\\.)+[a-z0-9-]+:[0-9]{2,5}(?:/|$)");
    private static final Pattern LATIN_SPACE = Pattern.compile("(?<=[a-z0-9])\\s+(?=[a-z0-9])");

    // What Trans writes in two ways (餘 as 馀, 強 as 犟, which nobody types), and the one it is compared in. What is sent and shown stays.
    private static final String TWICE = "馀犟嚯垅埝磙漤缐鲶谘镟", ONCE = "余强谑垄垫滚滥线鲇咨碹";

    // How a result's title stands to the one asked for, best first.
    private static final int SAME = 0, RELATED = 1, UNKNOWN = 2, OTHER = -1;
    private static final int TITLE_STEP = 1000;

    /**
     * What a name says. series: all that stands before the episode, normalized; head and words: the title within it,
     * normalized, whole and in words; name: with what it says of picture and dub; number -1, season -1, date null, part ""
     * when not said; loose: read from a word or a number that need not mean it; unread: it is called something that tells
     * neither which episode it is nor that it is a film.
     */
    private record Label(String series, List<String> words, String head, String name, Set<Integer> years, int season, int number, String date, String part, Set<String> extras, boolean loose, boolean unread) {

        private static final Label NOTHING = new Label("", List.of(), "", "", Set.of(), -1, -1, null, "", Set.of(), false, false);

        boolean listed() {
            return number >= 0 || date != null;
        }

        boolean plain() {
            return !listed() && part.isEmpty() && extras.isEmpty();
        }

        boolean film() {
            return plain() && !unread;
        }

        /** 庆余年2 S02E03 says its season twice: as if only the title did. */
        int seasonBesideTitle() {
            return endsWith(head, season) ? -1 : season;
        }

        private Label with(int season, int number, String part, boolean loose) {
            return new Label(series, words, head, name, years, season, number, date, part, extras, loose, unread);
        }

        private Label unreadable() {
            return new Label(series, words, head, name, years, season, number, date, part, extras, loose, true);
        }
    }

    /** All there is to read in a result's name. numbered: with the number at its end as the episode, null when it has none or says its episode; shown: for the list. */
    private record Reading(Label label, Label numbered, DanmakuName shown) {
        private static final Reading NOTHING = new Reading(Label.NOTHING, null, new DanmakuName("", ""));
    }

    // Two dozen patterns run over each name, and an answer has up to 128 of them, too much for a slow TV's main thread
    // while a film plays. Read once where the answer arrives (read), and kept as long as the name is.
    private static final Map<String, Reading> READINGS = Collections.synchronizedMap(new WeakHashMap<>());

    /**
     * The show a result belongs to, kept so that the next episode's danmaku comes from the same one. season: the one its
     * name says; extras: what it is and the playing episode is not (a 番外); title, episode, playing: what it was picked for,
     * and the season of that; part: 下 of 赤壁(下).
     */
    public record Show(String series, String head, Set<Integer> years, int season, Set<String> extras, String title, String part, String episode, int playing) {
    }

    /** One title however a source decorates it (某剧, 某剧[4K], 某剧 更新至12集); another season is another title, and so is one of another year. */
    public record TitleKey(String name, Set<Integer> years) {

        /** Also when only one of them says its year. */
        public boolean is(TitleKey other) {
            return name.equals(other.name) && !otherYears(years, other.years);
        }
    }

    private DanmakuMatch() {
    }

    /** What is pushed or opened as a file has its address for a title: that names nothing, and does not go to a search service. */
    public static boolean isAddress(String name) {
        return name != null && ADDRESS.matcher(name).find();
    }

    /** The names of an answer, on the thread it came on. */
    static List<Danmaku> read(List<Danmaku> items) {
        for (Danmaku item : items) readingOf(item);
        return items;
    }

    /** Without a name of its own the bean answers its address, which says nothing here. */
    private static Reading readingOf(Danmaku item) {
        if (!item.isNamed()) return Reading.NOTHING;
        Reading reading = READINGS.get(item.getName());
        if (reading == null) READINGS.put(item.getName(), reading = reading(item.getName()));
        return reading;
    }

    private static Reading reading(String name) {
        String text = noted(text(name));
        Label label = isAddress(name) ? Label.NOTHING : read(text, false);
        Matcher end = NUMBER_END.matcher(text);
        Label numbered = !label.listed() && end.find() ? numbered(read(end.replaceFirst(""), true), Integer.parseInt(end.group(end.group(1) == null ? 2 : 1))) : null;
        // The title has ended with its season: 某剧 第二季 07.
        if (numbered != null && numbered.season > 0) label = numbered;
        else if (!label.listed() && (numbered == null || numbered.number != 1) && hasNumber(text, label.head)) label = label.unreadable();
        return new Reading(label, numbered, DanmakuName.of(name));
    }

    /** Behind its title a result has one that nobody can read: 某综艺(2024) - 【qq】 团综7, 无间道(2002) - 【qq】 无间道2. */
    private static boolean hasNumber(String text, String head) {
        Matcher title = TITLE_END.matcher(TITLE_MARKS.matcher(text).replaceAll(" "));
        String rest = title.find() ? text.substring(title.start()) : "";
        return DIGIT.matcher(SEASON.matcher(NOISE.matcher(withoutTitle(PLATFORM_NOTE.matcher(rest).replaceAll(" "), head)).replaceAll(" ")).replaceAll(" ")).find();
    }

    private static Label numbered(Label label, int number) {
        return label.with(label.season, number, label.part, true);
    }

    static DanmakuName nameOf(Danmaku item) {
        return readingOf(item).shown;
    }

    /** The playing episode's danmaku among these, or null when none is surely its. */
    public static Danmaku pick(List<Danmaku> items, String title, String episode) {
        Label wanted = wanted(title, episode);
        return pick(items, labels(items, wanted), wanted);
    }

    /** The one of this episode in the show the user picked before, on the same platform first; null when that show has none. */
    public static Danmaku follow(List<Danmaku> items, Show show, String episode) {
        Label asked = label(episode);
        // The user's word goes for the show, and for the season it was picked for when its name says none: only an episode
        // that names another season than the one it was picked for is not in it.
        int said = show.season > 0 ? show.season : show.playing;
        boolean another = asked.season > 0 && !sameSeason(asked.season, show.playing) && !endsWith(show.title, asked.season);
        // 唐朝诡事录 第二季 picked for S01 of a title of its own: which one S02 is nobody knows.
        if (another && show.season > 0 && otherSeason(show.season, show.playing)) return null;
        Set<String> extras = new HashSet<>(asked.extras);
        extras.addAll(show.extras);
        List<String> picked = film(show.episode), playing = film(episode);
        int number = number(show.title, episode);
        String part = part(asked, number, episode, show.title, show.part);
        boolean other = otherFilm(show.head, picked, playing, number >= 0);
        boolean unread = isAddress(episode) || isDay(episode) || !playing.isEmpty() && (picked.isEmpty() || other);
        Label wanted = new Label("", List.of(), show.head, show.head, Set.of(), another ? asked.season : said, number, asked.date, part, extras, false, unread);
        List<Label> labels = labels(items, wanted);
        if (show.season <= 0) labels.replaceAll(it -> it.season > 0 ? it : it.with(said, it.number, it.part, it.loose));
        Danmaku found = pickOf(items, labels, wanted, label -> label.series.equals(show.series));
        if (found == null) found = pickOf(items, labels, wanted, label -> !show.head.isEmpty() && label.head.equals(show.head) && !otherYears(label.years, show.years));
        // A film has no next episode: 战狼2, picked in a collection, is not for the 流浪地球2 after it, whatever address it has by now.
        return found != null && other && !same(wanted, labels.get(items.indexOf(found))) ? null : found;
    }

    /**
     * Both names say a film, in one language, and not the same: the title picked is in the one it was picked for and not in
     * the playing one (功夫 is neither 功夫 2 nor 功夫熊猫), or they have nothing in common and neither is an episode.
     */
    private static boolean otherFilm(String head, List<String> picked, List<String> playing, boolean numbered) {
        String one = String.join("", picked), other = String.join("", playing);
        if (picked.isEmpty() || playing.isEmpty() || one.equals(other) || chinese(one) != chinese(other)) return false;
        if (behind(picked, head) >= 0) return !names(playing, head);
        return !numbered && !names(playing, one) && !names(picked, other);
    }

    /** The words a file calls its film, up to where it tells year, picture and sound; none when it tells nothing else, and for an episode. */
    private static List<String> film(String episode) {
        if (isAddress(episode) || label(episode).listed()) return List.of();
        for (String part : NOISE.split(opened(text(episode)))) {
            String name = VERSION_WORD.matcher(CUT.matcher(part).replaceAll(" ")).replaceAll(" ");
            if (LETTER.matcher(name).find()) return words(name);
        }
        return List.of();
    }

    /** The title stands in these words, with no number behind it. */
    private static boolean names(List<String> words, String title) {
        int end = behind(words, title);
        return end >= 0 && (end == words.size() || !Character.isDigit(words.get(end).charAt(0)));
    }

    /** The place behind the whole words that make up the title, -1 when there are none. */
    private static int behind(List<String> words, String title) {
        for (int from = 0; from < words.size(); from++) {
            StringBuilder run = new StringBuilder();
            for (int to = from; to < words.size() && run.length() < title.length(); to++) {
                run.append(words.get(to));
                if (title.contentEquals(run)) return to + 1;
            }
        }
        return -1;
    }

    /** What the user picked for this episode; null when its name says no show. */
    public static Show show(List<Danmaku> items, Danmaku item, String title, String episode) {
        int index = items.indexOf(item);
        if (index < 0) return null;
        Label playing = wanted(title, episode);
        Reading reading = readingOf(items.get(index));
        Label label = playing.number >= 0 && isEpisode(reading.numbered, playing, items) ? reading.numbered : reading.label;
        Set<String> extras = new HashSet<>(label.extras);
        extras.removeAll(label(episode).extras);
        return label.series.isEmpty() ? null : new Show(label.series, label.head, label.years, label.season, extras, playing.head, titled(labelOfTitle(title), playing.head).part, episode, playing.season);
    }

    /** The number a picked name ends with is an episode's: the playing one's, behind the show's own title, or one of several. */
    private static boolean isEpisode(Label numbered, Label playing, List<Danmaku> items) {
        if (numbered == null) return false;
        if (numbered.number == playing.number || numbered.head.equals(playing.head)) return true;
        for (Danmaku item : items) {
            Label other = readingOf(item).numbered;
            if (other != null && other.number != numbered.number && other.series.equals(numbered.series)) return true;
        }
        return false;
    }

    /**
     * For the list the user picks from: first, the one automatic takes (null for none), then this episode of the show
     * asked for, then this episode of other shows, seasons and versions, then the others, each as the API has them. None
     * is left out.
     */
    public static List<Danmaku> order(List<Danmaku> items, Danmaku first, String title, String episode) {
        Label wanted = wanted(title, episode);
        List<Label> labels = labels(items, wanted);
        int[] groups = ranks(labels, wanted);
        for (int i = 0; i < groups.length; i++) {
            Label it = labels.get(i);
            boolean own = groups[i] >= 0 && groups[i] / TITLE_STEP == SAME;
            groups[i] = items.get(i).equals(first) ? 0 : !same(wanted, it) && !(wanted.plain() && it.plain()) ? 3 : own ? 1 : 2;
        }
        List<Danmaku> result = new ArrayList<>();
        for (int group = 0; group <= 3; group++) for (int i = 0; i < groups.length; i++) if (groups[i] == group) result.add(items.get(i));
        return result;
    }

    /** The same episode of the same title, as other lines and sources name it. */
    public static boolean sameEpisode(String title, String episode, String otherTitle, String otherEpisode) {
        Label one = wanted(title, episode), other = wanted(otherTitle, otherEpisode);
        boolean season = !otherSeason(one.season, other.season) && sameSeason(one.seasonBesideTitle(), other.seasonBesideTitle());
        if (!Objects.equals(title, otherTitle) && (one.head.isEmpty() || !one.head.equals(other.head) || !one.part.equals(other.part) || !season || otherYears(one.years, other.years))) return false;
        if (Objects.equals(episode, otherEpisode) || isVersion(episode) && isVersion(otherEpisode)) return true;
        if (!season || one.number != other.number || !Objects.equals(one.date, other.date) || !one.part.equals(other.part) || !one.extras.equals(other.extras)) return false;
        if (one.listed()) return guess(episode, one.head).agrees(guess(otherEpisode, other.head));
        // Without a number it is the name that tells: 战狼2 of a collection on two lines.
        String film = filmName(episode, one.head);
        return !film.isEmpty() && film.equals(filmName(otherEpisode, other.head));
    }

    /** What a name says without a number and without what it says of the picture; a name that says nothing else is the title's (正片). */
    private static String filmName(String episode, String head) {
        return isAddress(episode) ? "" : isVersion(episode) ? head : said(clean(episode));
    }

    /** Both names say one. */
    private static boolean otherSeason(int one, int other) {
        return one > 0 && other > 0 && one != other;
    }

    /** The first season often goes unnamed. */
    private static boolean sameSeason(int one, int other) {
        return Math.max(1, one) == Math.max(1, other);
    }

    private static boolean isVersion(String episode) {
        return !isAddress(episode) && VERSION.matcher(text(episode)).matches();
    }

    public static TitleKey titleKey(String title) {
        Label label = labelOfTitle(title);
        return new TitleKey((label.head.isEmpty() ? plain(text(title)) : label.head) + "#" + Math.max(1, label.seasonBesideTitle()) + label.part + (label.extras.isEmpty() ? "" : label.extras), label.years);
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
        boolean listed = false, single = true, known = false;
        for (int i : fitting) known |= ranks[i] / TITLE_STEP == SAME;
        for (int i : fitting) {
            // The film itself is there: episodes of what cannot be compared with it say nothing.
            if (!labels.get(i).listed() || known && wanted.film() && ranks[i] / TITLE_STEP == UNKNOWN) continue;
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
            // 家有儿女2 S01 and 家有儿女2 S02, where neither the title nor the episode says which.
            if (ranks[i] == ranks[best] && otherSeason(other.season, taken.season)) return -1;
            if (title == UNKNOWN || ranks[i] / TITLE_STEP != title) continue;
            if (title == RELATED && !other.head.equals(taken.head) || otherYears(other.years, taken.years)) return -1;
        }
        return best;
    }

    /** Several episodes come out on one day: the date decides only where a number is missing. */
    private static boolean same(Label wanted, Label it) {
        if (wanted.number >= 0 && it.number >= 0) return wanted.number == it.number;
        if (wanted.date != null && wanted.date.equals(it.date)) return true;
        return !wanted.listed() && !it.listed() && !wanted.plain() && wanted.part.equals(it.part) && wanted.extras.equals(it.extras);
    }

    /** -1 when the two contradict each other, else the lower the likelier. */
    private static int rank(Label wanted, Label it) {
        if (wanted.date != null && it.date != null && !wanted.date.equals(it.date)) return -1;
        if (it.unread || !wanted.extras.equals(it.extras)) return -1;
        int title = title(wanted, it);
        int season = season(wanted, it);
        int part = part(wanted.part, it.part);
        if (title == OTHER || season < 0 || part < 0) return -1;
        // The exact name goes before 猫和老鼠国配, and the bare title before that when the one asked for is decorated otherwise.
        int name = it.name.equals(wanted.name) ? 0 : it.name.equals(it.head) ? 2 : 4;
        return title * TITLE_STEP + season * 100 + part * 10 + name + (it.loose ? 1 : 0);
    }

    /** 庆余年2 is 庆余年 第二季, unless it names another season itself. The number alone never says so: the other name has to. */
    private static boolean sequel(Label bare, Label told) {
        return told.season > 0 && !told.head.isEmpty() && bare.head.equals(told.head + told.season) && !otherSeason(bare.season, told.season);
    }

    /** 神雕侠侣2006 is 神雕侠侣(2006). */
    private static boolean remake(Label bare, Label told) {
        for (int year : told.years) if (!told.head.isEmpty() && bare.head.equals(told.head + year)) return true;
        return false;
    }

    private static int title(Label wanted, Label it) {
        if (wanted.head.isEmpty() || it.head.isEmpty()) return UNKNOWN;
        if (sequel(wanted, it) || sequel(it, wanted)) return SAME;
        if (otherYears(wanted.years, it.years) && Math.max(wanted.season, it.season) < 2) return OTHER;
        if (wanted.head.equals(it.head) || remake(wanted, it) || remake(it, wanted)) return SAME;
        // A title in another language: the names cannot be compared. One of digits alone (1921, 86) is in none.
        if (chinese(wanted.head) != chinese(it.head) && LETTER.matcher(wanted.head).find() && LETTER.matcher(it.head).find()) return UNKNOWN;
        return within(wanted, it) || within(it, wanted) ? RELATED : OTHER;
    }

    /**
     * The whole of one title stands in the other as words of their own (三体 in 三体 动画版), and behind it only its form
     * or its name in another language. Run on into more words (狂飙时刻), or with a number beside it (战狼 2, 航海王 剧场版9),
     * it is another title. Spaces between Latin words part nothing: House of Cards is not House.
     */
    private static boolean within(Label inner, Label outer) {
        int end = behind(outer.words, inner.head);
        if (end < 0) return outer.head.startsWith(inner.head) && outer.head.endsWith("版") && FORM.matcher(outer.head.substring(inner.head.length())).matches();
        String rest = String.join("", outer.words.subList(end, outer.words.size()));
        return !DIGIT.matcher(outer.head.replaceFirst(Pattern.quote(inner.head), "")).find() && (chinese(rest) == chinese(inner.head) ? FORM : FORM_LATIN).matcher(rest).matches();
    }

    /** A season only one of them names: the first often goes unnamed, one the title ends with is said already, any other missing on one side is doubt. */
    private static int season(Label wanted, Label it) {
        if (sequel(wanted, it) || sequel(it, wanted)) return 0;
        if (wanted.season > 0 && it.season > 0) return wanted.season == it.season ? 0 : -1;
        int named = Math.max(wanted.season, it.season);
        if (named <= 0) return 0;
        if (named == 1 || endsWith(wanted.head, named) || endsWith(it.head, named)) return 1;
        return wanted.date != null && wanted.date.equals(it.date) ? 2 : -1;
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
        Label show = labelOfTitle(title);
        // The film 1921, in a line that calls it so; 24 can be the last episode of 24.
        boolean itself = show.head.length() > 2 && BARE_NUMBER.matcher(show.head).matches() && plain(MEDIA_END.matcher(text(episode)).replaceFirst("")).equals(show.head);
        Label it = itself ? show : label(episode);
        Set<String> extras = new HashSet<>(it.extras);
        extras.addAll(show.extras);
        int number = itself ? -1 : number(show.head, episode);
        String part = part(titled(it, show.head), number, episode, show.head, titled(show, show.head).part);
        return new Label("", show.words, show.head, show.name, show.years, it.season > 0 ? it.season : show.season, number, it.date, part, extras, false, isAddress(episode) || isDay(episode) || isOther(episode, show.head));
    }

    /** Of the playing episode: its own, 赤壁下.mkv too, else for a film what the title says, 赤壁(下). */
    private static String part(Label it, int number, String episode, String title, String said) {
        if (!it.part.isEmpty() || number >= 0 || it.date != null) return it.part;
        String half = half(withoutTitle(text(episode), title));
        return half.isEmpty() ? said : half;
    }

    /** 大结局 of a series and 唐人街探案2 of a collection are no films of that title. A name in another language can be the film's, unless it is numbered. */
    private static boolean isOther(String episode, String title) {
        List<String> film = film(episode);
        if (film.isEmpty() || names(film, title) || label(episode).head.equals(title) || film(without(text(episode), title)).isEmpty()) return false;
        return chinese(String.join("", film)) == chinese(title) || COLLECTION.matcher(title).find() || Guess.of(episode, title).number >= 0;
    }

    /** A title that is nothing but a half is a film's name (下半场), and no half where that film is asked for. */
    private static Label titled(Label it, String head) {
        return it.head.equals(head) && PART_ALONE.matcher(head).matches() ? it.with(it.season, it.number, "", it.loose) : it;
    }

    private static boolean endsWith(String head, int season) {
        Matcher number = TITLE_NUMBER.matcher(head);
        return number.find() && Integer.parseInt(number.group()) == season;
    }

    /**
     * Names that are only told apart by a number at their end (某剧 01, 某剧 02) are episodes too, read so unless a film
     * is asked for, each for itself: behind the title asked for, or one that cannot be compared with it. Behind another
     * the number may be the title's own.
     */
    private static List<Label> labels(List<Danmaku> items, Label wanted) {
        List<Label> labels = new ArrayList<>();
        // The film 1921 is not its 1921st episode.
        boolean digits = wanted.film() && BARE_NUMBER.matcher(wanted.head).matches();
        for (Danmaku item : items) {
            Reading reading = readingOf(item);
            if (digits && plain(text(item.getName())).equals(wanted.head)) {
                labels.add(labelOfTitle(wanted.head));
                continue;
            }
            int title = wanted.film() || reading.numbered == null ? OTHER : title(wanted, reading.numbered);
            labels.add(title == OTHER ? titled(reading.label, wanted.head) : reading.numbered);
        }
        return labels;
    }

    private static Label label(String name) {
        return isAddress(name) ? Label.NOTHING : read(text(name), false);
    }

    /** One of digits alone (1921, 86) is no episode. */
    private static Label labelOfTitle(String title) {
        return isAddress(title) ? Label.NOTHING : read(noted(text(title)), true);
    }

    /** 逆袭（二） is a second season; 大结局（二） is a part of the last episode. */
    private static String noted(String text) {
        return NOTED_SEASON.matcher(text).replaceAll(" 第$1季 ");
    }

    private static Label read(String text, boolean title) {
        text = TOTAL.matcher(text).replaceAll(" ").trim();
        if (text.isEmpty()) return Label.NOTHING;
        if (!title && BARE_NUMBER.matcher(text).matches()) return numbered(Label.NOTHING, Integer.parseInt(text));
        text = MEDIA_END.matcher(text).replaceFirst("");
        Matcher range = RANGE.matcher(text);
        if (range.find() && Integer.parseInt(range.group(1)) < Integer.parseInt(range.group(2))) text = range.replaceFirst("第$1集");
        Set<String> extras = new HashSet<>();
        Matcher fraction = FRACTION.matcher(text);
        if (fraction.find()) {
            extras.add(fraction.group(1) == null ? fraction.group(2) : fraction.group(1));
            text = fraction.replaceFirst(" ");
        }
        // The day is taken out first: it stands behind the episode, before it or between it and the half.
        String date = date(text);
        int day = text.length();
        if (date != null) {
            Matcher dated = DATE.matcher(text);
            if (dated.find()) day = dated.start();
            text = withoutDate(text);
        }
        Matcher episode = EPISODE.matcher(text), extra = EXTRA_NUMBER.matcher(text);
        int number = -1, start = day, end = day;
        if (episode.find()) {
            number = value(episode);
            start = episode.start();
            end = episode.end();
        } else if (extra.find()) {
            extras.add(extra(extra));
            number = Integer.parseInt(extra.group(2));
            start = extra.start();
            end = extra.end();
        }
        String before = text.substring(0, Math.min(day, start)).trim();
        String between = text.substring(Math.min(day, start), start);
        String behind = text.substring(end).replaceFirst("^[日号期集]+", "");
        Matcher last = EXTRA_END.matcher(before);
        if (last.find()) extras.add(extra(last));
        String part = "";
        for (String place : new String[]{behind, between}) {
            Matcher next = EXTRA_BEHIND.matcher(place), half = PART_BEHIND.matcher(place);
            if (next.find()) extras.add(extra(next));
            if (part.isEmpty() && half.find()) part = half.group(1);
        }
        // 第5集 剧情解说 may be the episode's title or a version of it, 第5集 抢先版 is one: taken only when nothing better is there.
        boolean loose = extras.isEmpty() && (EXTRA_END.matcher(behind).find() || plain(behind).endsWith("版"));
        // A drive file called by its show: 逆袭（二） 第1集.mkv.
        if (number >= 0) before = noted(before).trim();
        int season = season(before);
        if (season == 0) {
            // S00E05: specials, in the numbering drives use.
            extras.add("sp");
            season = -1;
        }
        if (part.isEmpty()) part = half(text);
        Matcher half = PART_END.matcher(before), note = PART_NOTE.matcher(before);
        if (part.isEmpty() && number < 0 && date == null && note.find()) part = note.group(1);
        if (part.isEmpty() && date != null && half.find()) {
            // 某综艺 下半场 2025-01-18: before the day it is no word of the title.
            part = half.group(1);
            if (!plain(before.substring(0, half.start())).isEmpty()) before = before.substring(0, half.start());
        }
        Set<Integer> years = new HashSet<>();
        for (Matcher year = YEAR.matcher(before); year.find(); ) years.add(Integer.parseInt(year.group(1)));
        String name = title(before), head = withHanNumber(undecorated(name, extras));
        return new Label(plain(before), words(head), plain(head), plain(name), years, season, number, date, part, extras, loose, false);
    }

    private static String withHanNumber(String title) {
        Matcher number = HAN_NUMBER.matcher(title);
        return number.find() ? number.replaceFirst(String.valueOf(count(number.group()))) : title;
    }

    /** 上, 中 or 下 where a name ends, but for picture, dub and the kind of file; empty when it does not. */
    private static String half(String text) {
        if (text.indexOf('上') < 0 && text.indexOf('中') < 0 && text.indexOf('下') < 0) return "";
        Matcher half = PART_END.matcher(withoutEnd(DECORATION, MEDIA_END.matcher(text).replaceFirst("")));
        return half.find() ? half.group(1) : "";
    }

    /** The title in what stands before the episode: without notes in brackets, platform and season. */
    private static String title(String before) {
        String title = TITLE_MARKS.matcher(before).replaceAll(" ");
        for (String rest; !(rest = LEADING_NOTE.matcher(title).replaceFirst("")).equals(title); ) title = rest;
        title = PLATFORM.matcher(TITLE_END.split(title + " ", 2)[0].trim()).replaceFirst("");
        Matcher season = SEASON.matcher(title);
        if (season.find()) title = (plain(title.substring(0, season.start())).isEmpty() ? title.substring(season.end()) : title.substring(0, season.start())).trim();
        return title;
    }

    /** Without picture and dub, nor the 番外篇 it says it is. */
    private static String undecorated(String title, Set<String> extras) {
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
        return number("", episode);
    }

    /**
     * The same, in a show of this title. The 2 of 某剧 2 and of 02 is an episode, that of 唐人街探案2 in a collection is not.
     * Two digits standing apart are one too, in a file that calls the show otherwise (The.Knockout.12.mkv).
     */
    private static int number(String head, String episode) {
        if (isAddress(episode)) return -1;
        Label it = label(episode);
        if (it.listed()) return it.number;
        if (isDay(episode)) return -1;
        Guess guess = Guess.of(episode, head);
        return head.isEmpty() || guess.leads || guess.rest.isEmpty() || guess.apart && !COLLECTION.matcher(head).find() ? guess.number : -1;
    }

    private static boolean isDay(String episode) {
        return DAY.matcher(MEDIA_END.matcher(text(episode)).replaceFirst("")).find();
    }

    /** None for a name that calls its number an episode or gives a date. */
    private static Guess guess(String episode, String head) {
        return label(episode).listed() ? Guess.NONE : Guess.of(episode, head);
    }

    /** The brackets that hold the only words of a name are opened (【战狼】2.mkv); beside others they hold notes. */
    private static String opened(String text) {
        return LETTER.matcher(said(NOISE.matcher(text).replaceAll(" "))).find() ? text : NOTE.matcher(text).replaceAll(" $1 ");
    }

    private static String clean(String episode) {
        return NOISE.matcher(opened(text(episode))).replaceAll(" ");
    }

    /** What is left of a clean name beside the words on the picture. */
    private static String said(String clean) {
        return plain(VERSION_WORD.matcher(clean).replaceAll(" "));
    }

    /** Without the show's title, whose own digits are no episode (24小时 5.mkv), also when only the title says its season (24小时3). */
    private static String withoutTitle(String text, String head) {
        String without = without(text, head);
        return without.equals(text) ? without(text, TITLE_NUMBER.matcher(head).replaceFirst("")) : without;
    }

    /** The same when it is not in it. Nothing but digits, it is a title only where others are left: 24 05.mkv. */
    private static String without(String text, String head) {
        StringBuilder plain = new StringBuilder();
        int[] places = new int[text.length()];
        for (int i = 0; i < text.length(); i++) {
            if (!Character.isLetterOrDigit(text.charAt(i))) continue;
            places[plain.length()] = i;
            plain.append(Character.toLowerCase(text.charAt(i)));
        }
        int from = head.isEmpty() ? -1 : plain.indexOf(head);
        if (from < 0) return text;
        int start = places[from], end = places[from + head.length() - 1] + 1;
        boolean cut = start > 0 && isNumber(text, start - 1, start) || end < text.length() && isNumber(text, end - 1, end);
        String rest = text.substring(0, start) + " " + text.substring(end);
        return cut || !LETTER.matcher(head).find() && !DIGIT.matcher(rest).find() ? text : rest;
    }

    private static boolean isNumber(String text, int one, int next) {
        return Character.isDigit(text.charAt(one)) && Character.isDigit(text.charAt(next));
    }

    /**
     * The number a name keeps without calling it an episode, -1 for none. leads: it stands where files are numbered, or
     * in a name with the show's title, not at the end of another; apart: two digits of their own, or more; rest: what the
     * name says beside it, the show's title and the words on the picture left out.
     */
    private record Guess(int number, boolean leads, boolean apart, String rest) {

        private static final Guess NONE = new Guess(-1, true, false, "");

        private static Guess of(String episode, String head) {
            String clean = clean(episode), bare = withoutTitle(clean, head);
            String text = SEASON.matcher(bare).replaceAll(" ").trim();
            int start = -1, end = 0;
            boolean leads = false;
            // 05 is written so to be sorted as an episode; else the one the name begins with, else the last.
            for (Matcher digits = DIGITS.matcher(text); !leads && digits.find(); ) {
                start = digits.start();
                end = digits.end();
                leads = end - start > 1 && text.charAt(start) == '0';
            }
            if (!leads && start >= 0) {
                Matcher first = DIGITS.matcher(text);
                if (leads = first.lookingAt()) {
                    start = 0;
                    end = first.end();
                }
            }
            if (start < 0) return NONE;
            int size = end - start;
            char before = start == 0 ? ' ' : text.charAt(start - 1), behind = end == text.length() ? ' ' : text.charAt(end);
            // [字幕组][12][1080P]
            boolean alone = size > 1 && "[(【".indexOf(before) >= 0 && "])】".indexOf(behind) >= 0;
            return new Guess(Integer.parseInt(text.substring(start, end)), leads || alone || !bare.equals(clean), size > 2 || size == 2 && !Character.isLetterOrDigit(before),
                    said(text.substring(0, start) + " " + text.substring(end)));
        }

        /** 战狼2 and 流浪地球2 in one collection have the same number, and are not the same: what stands beside it has to agree, or be missing on one side. */
        private boolean agrees(Guess other) {
            return rest.equals(other.rest) || (rest.isEmpty() ? other.leads : other.rest.isEmpty() && leads);
        }
    }

    /** Episode number in 第3集, 第三集, 3集, EP03 or a bare "03"; -1 when there is none. */
    static int episodeNumber(String name) {
        String text = text(name);
        if (BARE_NUMBER.matcher(text).matches()) return Integer.parseInt(text);
        Matcher matcher = EPISODE.matcher(date(text) == null ? text : withoutDate(text));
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

    private static String withoutDate(String text) {
        Matcher date = DATE.matcher(text);
        return date.find() ? text.substring(0, date.start()) + " " + text.substring(date.end()).replaceFirst("^[日号期集]+", "") : text;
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

    /** Simplified characters, full-width forms made plain and Roman numerals made numbers (Ⅱ … Ⅹ, and II, III, IV behind a Chinese title). */
    static String text(String name) {
        if (name == null) return "";
        StringBuilder text = new StringBuilder();
        for (char c : Trans.t2s(false, name).toCharArray()) {
            if (c >= '\u2161' && c <= '\u2169') text.append(c - '\u2160' + 1);
            else text.append(TWICE.indexOf(c) < 0 ? c : ONCE.charAt(TWICE.indexOf(c)));
        }
        Matcher roman = ROMAN.matcher(Normalizer.normalize(text, Normalizer.Form.NFKC).trim());
        StringBuffer result = new StringBuffer();
        while (roman.find()) roman.appendReplacement(result, "II".equals(roman.group(1)) ? "2" : "III".equals(roman.group(1)) ? "3" : "4");
        return roman.appendTail(result).toString();
    }

    private static String plain(String text) {
        return SEPARATORS.matcher(text).replaceAll("").toLowerCase(Locale.ROOT);
    }

    private static List<String> words(String title) {
        List<String> words = new ArrayList<>();
        for (String word : SEPARATORS.split(LATIN_SPACE.matcher(title.toLowerCase(Locale.ROOT)).replaceAll(""))) if (!word.isEmpty()) words.add(word);
        return words;
    }

    private static boolean chinese(String text) {
        for (char c : text.toCharArray()) if (c >= '\u4e00' && c <= '\u9fff') return true;
        return false;
    }
}
