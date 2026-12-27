package com.fongmi.android.tv.cloudlogin;

import android.content.Context;
import android.content.SharedPreferences;

import androidx.annotation.VisibleForTesting;

import com.fongmi.android.tv.App;
import com.fongmi.android.tv.bean.Flag;
import com.fongmi.android.tv.bean.Site;
import com.github.catvod.utils.Prefers;

import java.io.File;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.function.Predicate;

/**
 * Which lines of a title are cloud drives the user has scanned in. The source plugin owns the logins
 * and keeps them encrypted, so the app only checks that a drive's stored login exists.
 *
 * <p>Where the plugin keeps them (LDPlayer, 2026-12-12, key and file names only): 夸父 quark_ck and 优汐 uc_ck
 * in the spUtils preferences, 嘟嘟 files/mybd_cookie, 阿狸 files/ali_user. Its own 清除 actions leave an
 * empty quark_ck/uc_ck, no mybd_cookie and a 52-byte ali_user.</p>
 */
public final class DriveLogins {

    private static final String QUARK = "quark";
    private static final String UC = "uc";
    private static final String BAIDU = "baidu";
    private static final String ALI = "ali";
    private static final List<String> FAMILIES = List.of(QUARK, UC, BAIDU, ALI);
    // The plugin's empty ali_user is 52 bytes; one holding tokens is several times that. Not seen with a real login.
    static final long ALI_EMPTY = 120;
    private static final String SEEN = "drive_logins_seen";
    private static final java.util.regex.Pattern ALI_WORD = java.util.regex.Pattern.compile("(^|[^a-z])ali($|[^a-z])");
    private static final int FAILING_PLAYS = 3;

    private static final Predicate<String> LOGIN_CHECK = DriveLogins::hasLogin;
    private static Predicate<String> scanned = LOGIN_CHECK;

    /** A stored login the source then refused, in words about the login, may have expired. */
    public record Status(String name, boolean scanned, boolean failing) {
        String text() {
            return name + " " + (!scanned ? "未登录" : failing ? "可能已失效" : "已登录");
        }
    }

    /** The plugin's own storage, by name: a preference of spUtils and the size of a file under files/. */
    interface Store {
        String pref(String key);

        long file(String name);

        String content(String name);
    }

    /** The stored logins at one moment. Held in memory to tell whether they were changed, and never written down. */
    public static final class Stored {
        private final java.util.Map<String, String> values = new java.util.HashMap<>();

        private Stored(Store store) {
            for (String family : FAMILIES) values.put(family, switch (family) {
                case QUARK -> store.pref("quark_ck");
                case UC -> store.pref("uc_ck");
                case BAIDU -> store.content("mybd_cookie");
                default -> store.content("ali_user");
            });
        }
    }

    /** Reads the plugin's files: off the main thread. */
    public static Stored stored() {
        return stored(DEVICE);
    }

    static Stored stored(Store store) {
        return new Stored(store);
    }

    /**
     * The drives logged in to anew since: what was held against their old login (可能已失效) is over. Until now it stayed in
     * Settings after the scan, until a line of that drive had played. Returns whether there are any.
     */
    public static synchronized boolean renewed(Stored before, Stored now) {
        List<String> families = changed(before, now);
        for (String family : families) {
            REFUSED.remove(family);
            if (Prefers.getInt(failedKey(family)) != 0) Prefers.put(failedKey(family), 0);
        }
        return !families.isEmpty();
    }

    /** Logged in now, and not with what was stored before. */
    static List<String> changed(Stored before, Stored now) {
        List<String> families = new ArrayList<>();
        for (String family : FAMILIES) if (!Objects.equals(before.values.get(family), now.values.get(family)) && scanned.test(family)) families.add(family);
        return families;
    }

    private static final Store DEVICE = new Store() {
        @Override
        public String pref(String key) {
            return prefs(App.get()).getString(key, "");
        }

        @Override
        public long file(String name) {
            File file = new File(App.get().getFilesDir(), name);
            return file.isFile() ? file.length() : 0;
        }

        @Override
        public String content(String name) {
            File file = new File(App.get().getFilesDir(), name);
            return file.isFile() ? com.github.catvod.utils.Path.read(file) : "";
        }
    };

    private DriveLogins() {
    }

    /** The cloud-drive family a line (flag) name refers to; anything else is "other". */
    public static String family(String flag) {
        String value = flag == null ? "" : flag.toLowerCase(Locale.ROOT);
        if (value.contains("夸克") || value.contains("夸父") || value.contains("quark")) return QUARK;
        if (value.contains("uc") || value.contains("优汐")) return UC;
        if (value.contains("百度") || value.contains("嘟嘟") || value.contains("baidu")) return BAIDU;
        // 阿狸 is the plugin's name for it. "ali" only as a word of its own: a line named Alist or Italia is no drive.
        if (value.contains("阿里") || value.contains("阿狸") || value.contains("aliyun") || value.contains("alipan") || ALI_WORD.matcher(value).find()) return ALI;
        if (value.contains("115")) return "115";
        if (value.contains("123")) return "123";
        if (value.contains("迅雷") || value.contains("xunlei")) return "xunlei";
        if (value.contains("天翼") || value.contains("189")) return "tianyi";
        if (value.contains("移动") || value.contains("139")) return "yidong";
        return "other";
    }

    private static boolean needsScan(String family) {
        return FAMILIES.contains(family);
    }

    static boolean hasQuark(Context context) {
        return !prefs(context).getString("quark_ck", "").isEmpty();
    }

    static boolean hasBaidu(Context context) {
        File file = new File(context.getFilesDir(), "mybd_cookie");
        return file.isFile() && file.length() > 0;
    }

    private static SharedPreferences prefs(Context context) {
        return context.getSharedPreferences("spUtils", Context.MODE_PRIVATE);
    }

    private static boolean hasLogin(String family) {
        return hasLogin(family, DEVICE);
    }

    static boolean hasLogin(String family, Store store) {
        return switch (family) {
            case QUARK -> !store.pref("quark_ck").isEmpty();
            case UC -> !store.pref("uc_ck").isEmpty();
            case BAIDU -> store.file("mybd_cookie") > 0;
            case ALI -> store.file("ali_user") > ALI_EMPTY;
            default -> false;
        };
    }

    /** Scanned-in drives first, the source's order otherwise, so automatic line changes reach them first. */
    public static void prefer(List<Flag> flags) {
        prefer(flags, scanned);
    }

    static void prefer(List<Flag> flags, Predicate<String> scanned) {
        flags.sort(Comparator.comparing(flag -> !scanned.test(family(flag.getFlag()))));
    }

    /** The line to open: the saved one, unless it is a drive not scanned in and another drive is. */
    public static Flag entry(List<Flag> flags, Flag saved) {
        return entry(flags, saved, scanned);
    }

    static Flag entry(List<Flag> flags, Flag saved, Predicate<String> scanned) {
        Flag first = flags.get(0);
        if (saved == null) return first;
        String family = family(saved.getFlag());
        return needsScan(family) && !scanned.test(family) && scanned.test(family(first.getFlag())) ? first : saved;
    }

    /** For the diagnostics log: drive families only, never line or title names. */
    public static String describe(List<Flag> flags) {
        List<String> lines = new ArrayList<>();
        for (Flag flag : flags) {
            String family = family(flag.getFlag());
            lines.add(scanned.test(family) ? family + "*" : family);
        }
        return String.join(",", lines);
    }

    /** The drive families among these lines that are scanned in, looked up once for a whole row of lines. */
    public static Set<String> scannedAmong(List<Flag> flags) {
        Set<String> families = new HashSet<>();
        for (Flag flag : flags) families.add(family(flag.getFlag()));
        families.removeIf(family -> !needsScan(family) || !scanned.test(family));
        return families;
    }

    /** A line of a scanned-in drive got an address or failed to. */
    public static void played(String flag, boolean ok, Site site, List<Site> sites) {
        if (!ok) return;
        REFUSED.remove(family(flag));
        // Played with a login of its own it does not make good the one the other package has just been refused with.
        if (LoginWay.usesKept(site, sites)) record(flag, true);
    }

    public static void failed(String flag, Throwable error, Site site, List<Site> sites) {
        LoginNeeded login = loginNeeded(flag, error);
        if (login == null) return;
        REFUSED.add(login.family());
        // Another package's own login says nothing of the one Settings shows.
        if (!LoginWay.isKept(login, site, sites)) return;
        // The source says there is no login while one is stored: that one is no use to it.
        if (login.missing()) refused(login.family());
        else record(flag, false);
    }

    private static synchronized void refused(String family) {
        if (!needsScan(family) || !scanned.test(family)) return;
        if (Prefers.getInt(failedKey(family)) != FAILING_PLAYS) Prefers.put(failedKey(family), FAILING_PLAYS);
    }

    // Drives a source has just refused for want of a login, until one of their lines plays: the stored
    // login the mark stands for may be another plugin's, or expired.
    private static final Set<String> REFUSED = java.util.concurrent.ConcurrentHashMap.newKeySet();

    /** Whether a line's chip may carry the scanned-in mark. */
    public static boolean marked(Set<String> scanned, String flag) {
        String family = family(flag);
        return scanned.contains(family) && !REFUSED.contains(family);
    }

    /**
     * The drive of a title's only line, with the mark its chip would carry: 夸克✓. That line has no chip on the
     * TV's page (user 2026-12-23). Empty for a line of none of the four drives and for several lines.
     */
    public static String onlyDrive(List<Flag> flags) {
        if (flags.size() != 1) return "";
        String flag = flags.get(0).getFlag();
        String drive = switch (family(flag)) {
            case QUARK -> "夸克";
            case UC -> "UC";
            case BAIDU -> "百度";
            case ALI -> "阿里";
            default -> "";
        };
        return !drive.isEmpty() && marked(scannedAmong(flags), flag) ? drive + "✓" : drive;
    }

    // A generic 401/403 or a broken share says nothing about the drive login.
    private static boolean expired(String text) {
        return text.contains("登录已过期") || text.contains("登录失效") || text.contains("登录过期")
                || text.contains("cookie已失效") || text.contains("cookie过期")
                || text.contains("请重新扫码") || text.contains("请先登录");
    }

    /**
     * Never logged in, as the AiNew… plugins put it: 还没有配置夸克 Cookie，请先去配置中心登录夸克 (TCL log 2026-11-10).
     * The …Guard plugins show their code and, when it is not scanned in time, answer 未扫码登录无法观看,
     * 未扫码授权无法播放，刚已扫码的请刷新, 扫码超时请退出重进 or 超时扫码请点刷新 (user logs and LDPlayer, 2026-12-12).
     */
    private static boolean missing(String text) {
        return (text.contains("还没有配置") && (text.contains("cookie") || text.contains("登录")))
                || text.contains("请先去配置中心登录") || text.contains("未登录") || text.contains("尚未登录")
                || text.contains("未扫码") || text.contains("扫码超时") || text.contains("超时扫码");
    }

    private static String said(Throwable error, Predicate<String> match) {
        if (com.fongmi.android.tv.resource.ResourceHealth.isCancellation(error)) return null;
        // The outermost one: it can say where to log in, where the one inside only says that nobody is.
        for (int depth = 0; error != null && depth < 8; depth++, error = error.getCause()) {
            String message = error.getMessage();
            if (message != null && match.test(message.toLowerCase(Locale.ROOT).replace(" ", ""))) return message;
        }
        return null;
    }

    /** What the source tells the user to do: go to its 配置中心, scan the code it has shown, or only to log in. */
    enum Asks {CENTER, SCAN, LOGIN}

    private static Asks asks(String said) {
        if (said.contains("配置中心")) return Asks.CENTER;
        return said.contains("未扫码") || said.contains("扫码超时") || said.contains("超时扫码") ? Asks.SCAN : Asks.LOGIN;
    }

    /** A line that cannot play until the user logs in to its drive, with the source's own words. */
    public record LoginNeeded(String family, boolean missing, String said, Asks asks) {
        /** Settings opens the login window of a plugin that has these four; of a line that names no drive it may be one. */
        boolean inSettings() {
            return needsScan(family) || "other".equals(family);
        }

        /** In short, for the line that says where the app goes on. */
        public String reason() {
            return drive() + (missing ? "还没有登录" : "的登录可能已失效");
        }

        public String drive() {
            return switch (family) {
                case QUARK -> "夸克网盘";
                case BAIDU -> "百度网盘";
                case UC -> "UC 网盘";
                case ALI -> "阿里云盘";
                case "115" -> "115 网盘";
                case "123" -> "123 云盘";
                case "xunlei" -> "迅雷云盘";
                case "tianyi" -> "天翼云盘";
                case "yidong" -> "移动云盘";
                default -> "网盘";
            };
        }
    }

    /** Null unless the source refused the line for want of a login. */
    public static LoginNeeded loginNeeded(String flag, Throwable error) {
        String never = said(error, DriveLogins::missing);
        String said = never != null ? never : said(error, DriveLogins::expired);
        if (said == null) return null;
        String family = family(flag);
        // The line's name need not name the drive; the source's message usually does.
        if (!needsScan(family) && needsScan(family(said))) family = family(said);
        return new LoginNeeded(family, never != null, readable(said), asks(said.replaceAll("\\s+", "")));
    }

    // 夸克盘容量不足,请购买会员扩容或清理空间, UC盘容量不足,… (csp_WoGGGuard and others of its package, 7 devices, 2026-12).
    private static boolean full(String text) {
        return text.contains("盘容量不足");
    }

    /**
     * The drive of the user has no room left for the film the source copies there first; null for any other failure. In the
     * source's words it was never seen: the screen said 此线路暂时无法连接, which no waiting mends.
     */
    public static String full(String flag, Throwable error) {
        String said = said(error, DriveLogins::full);
        if (said == null) return null;
        String family = needsScan(family(said)) ? family(said) : family(flag);
        return new LoginNeeded(family, false, "", Asks.LOGIN).drive() + "容量不足";
    }

    /** The source's sentence without its tags ([quark](auth)), addresses or line breaks, nor where in its script it was thrown. */
    static String readable(String said) {
        String text = said.replaceFirst("(?s)\\n\\s*at\\s.*", "").replaceAll("https?://\\S+", "…").replaceAll("\\s+", " ").trim();
        // What wraps an error puts the name of its class before the words, and so does a script's own Error. Not \w: on
        // Android that is a Chinese character too, and the words before an Error: went with it.
        text = text.replaceFirst("^(?:(?:Uncaught )?[A-Za-z0-9_.$]{0,80}(?:Error|Exception): ?)+", "");
        text = text.replaceFirst("^(\\[[^\\]]*\\]|\\([^)]*\\)|\\s)+", "");
        return text.length() > 60 ? text.substring(0, 60) + "…" : text;
    }

    /**
     * What the screen says once lines were refused for want of a login, in parts for a screen that lays
     * them out: which drives, the source's own words, where to log in, and what else there is to say (the
     * line the user picked was kept).
     */
    public record Notice(String headline, String said, LoginWay way, String note) {

        /** What is not laid out by itself: no place to log in, and the note. */
        public String notes() {
            return way.hint().isEmpty() || note.isEmpty() ? way.hint() + note : way.hint() + "\n" + note;
        }

        /** The same in plain lines, for a screen that shows one text. */
        public String text() {
            List<String> lines = new ArrayList<>();
            if (!headline.isEmpty()) lines.add(headline);
            if (!said.isEmpty()) lines.add(said);
            if (!way.text().isEmpty()) lines.add(way.text());
            if (!note.isEmpty()) lines.add(note);
            return String.join("\n", lines);
        }
    }

    /** What the screen says once lines were refused for want of a login; empty if none was. */
    public static String loginText(java.util.Collection<LoginNeeded> needed) {
        return loginNotice(needed, LoginWay.NONE, "").text();
    }

    /**
     * Where to log in, of all that were refused, the last one last. The place told is that one's; when the app knows none for
     * it, that of the drive refused before it. The headline names them all: a place that is not all of theirs is told with
     * the name of its drive.
     */
    public static LoginWay loginWay(java.util.Collection<LoginNeeded> needed, java.util.Map<String, LoginWay> ways) {
        List<LoginNeeded> all = new ArrayList<>(needed);
        if (all.isEmpty()) return LoginWay.NONE;
        LoginWay last = ways.getOrDefault(all.get(all.size() - 1).family(), LoginWay.NONE);
        if (last != LoginWay.NONE && last != LoginWay.NOWHERE) {
            boolean shared = last.path().isEmpty() || all.stream().allMatch(login -> ways.getOrDefault(login.family(), LoginWay.NONE).path().equals(last.path()));
            return shared ? last : last.naming(all.get(all.size() - 1).drive());
        }
        for (int i = all.size() - 2; i >= 0; i--) {
            LoginWay way = ways.getOrDefault(all.get(i).family(), LoginWay.NONE);
            if (!way.path().isEmpty()) return way.naming(all.get(i).drive());
        }
        return last;
    }

    public static Notice loginNotice(java.util.Collection<LoginNeeded> needed, LoginWay way, String note) {
        if (needed.isEmpty()) return new Notice("", "", LoginWay.NONE, note);
        List<String> never = new ArrayList<>();
        List<String> lost = new ArrayList<>();
        String said = "";
        for (LoginNeeded item : needed) {
            List<String> names = item.missing() ? never : lost;
            if (!names.contains(item.drive())) names.add(item.drive());
            said = item.said();
        }
        List<String> lines = new ArrayList<>();
        if (!never.isEmpty()) lines.add(String.join("、", never) + "还没有登录");
        if (!lost.isEmpty()) lines.add(String.join("、", lost) + "的登录可能已失效");
        return new Notice(String.join("\n", lines), said.isEmpty() ? "" : "源提示：" + said, way, note);
    }

    private static synchronized void record(String flag, boolean ok) {
        String family = family(flag);
        if (!needsScan(family) || !scanned.test(family)) return;
        int failed = Prefers.getInt(failedKey(family));
        int now = ok ? 0 : Math.min(failed + 1, FAILING_PLAYS);
        if (now != failed) Prefers.put(failedKey(family), now);
    }

    /** The plugin's four drives, under the names it gives their lines. */
    public static List<Status> statuses() {
        return List.of(status("夸克（夸父）", QUARK), status("UC（优汐）", UC), status("百度（嘟嘟）", BAIDU), status("阿里（阿狸）", ALI));
    }

    private static Status status(String name, String family) {
        return new Status(name, scanned.test(family), Prefers.getInt(failedKey(family)) >= FAILING_PLAYS);
    }

    /**
     * For the diagnostics log, when the stored logins are not the ones seen last: a login that went between
     * two looks, with the time of the second (families only). Null when nothing changed.
     */
    static String change(String was, Predicate<String> stored) {
        List<String> in = new ArrayList<>();
        for (String family : FAMILIES) if (stored.test(family)) in.add(family);
        String now = in.isEmpty() ? "none" : String.join(",", in);
        return now.equals(was) ? null : now;
    }

    /** Called after a play-address call and when Settings shows the drives; cheap, any thread. */
    public static synchronized void note() {
        try {
            String was = Prefers.getString(SEEN, "");
            String now = change(was, scanned);
            if (now == null) return;
            Prefers.put(SEEN, now);
            com.fongmi.android.tv.diagnostics.DiagnosticLog.write(App.get(), "drive_logins", "in=" + now + " was=" + (was.isEmpty() ? "unseen" : was));
        } catch (RuntimeException ignored) {
            // A look for the log never gets in the way of playback.
        }
    }

    private static String failedKey(String family) {
        return "drive_auth_failed_" + family;
    }

    public static String summary(List<Status> statuses) {
        List<String> parts = new ArrayList<>();
        for (Status status : statuses) parts.add(status.text());
        return String.join(" · ", parts);
    }

    @VisibleForTesting
    public static void setScanned(Predicate<String> value) {
        scanned = value == null ? LOGIN_CHECK : value;
    }
}
