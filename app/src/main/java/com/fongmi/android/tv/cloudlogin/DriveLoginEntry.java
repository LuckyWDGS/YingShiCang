package com.fongmi.android.tv.cloudlogin;

import android.os.SystemClock;
import android.text.TextUtils;

import com.fongmi.android.tv.App;
import com.fongmi.android.tv.BuildConfig;
import com.fongmi.android.tv.api.SiteApi;
import com.fongmi.android.tv.api.config.VodConfig;
import com.fongmi.android.tv.bean.Class;
import com.fongmi.android.tv.bean.Result;
import com.fongmi.android.tv.bean.Site;
import com.fongmi.android.tv.bean.Vod;
import com.fongmi.android.tv.diagnostics.DiagnosticLog;

import java.util.HashMap;
import java.util.List;
import java.util.function.BooleanSupplier;
import java.util.function.LongSupplier;

/**
 * The way from Settings to the plugin's own drive login window (user 2026-12-12). The plugin lists it in its
 * 我的云盘 source as 登入自己网盘: a window of its own with its four drives, whether each is logged in, and
 * its QR codes. While a title plays the same plugin shows a code for 40s (夸父) or 120s (嘟嘟) and then
 * refuses that drive until the app is started again, so Settings is where there is time to scan. A code
 * scanned while a title plays is not kept either: after the next start the plugin's window says 未登录
 * again (LDPlayer, 2026-12-20).
 *
 * <p>The app builds no login: it asks the source for its own list, finds the item the plugin put there and
 * presses it. A plugin without that item is left alone.</p>
 *
 * <p>Whether the configuration has that source can only be told once it has loaded. Until then its list of
 * sources is empty, and Settings said 当前配置的插件没有自己的登录窗口 for a plugin that has one (issue #69:
 * on LDPlayer the configuration did not load again after Home was left and opened in the same process, a
 * plugin thread holding the lock every native library load waits for). Settings now waits for the
 * configuration, starting the load as a screen brought back alone does, and says so when it does not come.</p>
 */
public final class DriveLoginEntry {

    static final String API = "csp_MyDriveGuard";
    static final String ACTION = "LoginShow";
    private static final int CATEGORIES = 3;
    static final long CONFIG_WAIT_MS = 30_000;

    public enum Outcome {SHOWN, NO_SITE, NO_ENTRY, FAILED, NOT_READY, LEFT, SKIPPED}

    /**
     * What Settings can say before anything is pressed: the source is there, is not, the configuration has not
     * loaded, or the source's class is left out because making it ended the process last time (JarLoader's
     * lethal list, three days or until the package changes: 3.7.5 logs show csp_MyDriveGuard among those).
     */
    public enum State {PRESENT, ABSENT, LOADING, SKIPPED}

    /** The configuration and the plugin, as the entry uses them; tests give their own. */
    interface Host {
        /** A configuration address is set. */
        boolean configured();

        /** The configuration has loaded and no load is running. */
        boolean ready();

        /** Off the main thread: waits for the configuration, starting its load when none runs. */
        void awaitReady(long ms);

        /** The key of the source that holds the plugin's logins, or null. */
        String siteKey();

        /** That source's class is left out for having ended the process when it was made (read only). */
        boolean skipped(String key);

        Result home(String key) throws Exception;

        Result category(String key, String tid) throws Exception;

        void press(String key, String action) throws Exception;
    }

    private static final Host DEVICE = new Host() {
        @Override
        public boolean configured() {
            try {
                return !TextUtils.isEmpty(VodConfig.get().getConfig().getUrl());
            } catch (RuntimeException | LinkageError ignored) {
                return false;
            }
        }

        @Override
        public boolean ready() {
            try {
                return VodConfig.get().isReady();
            } catch (RuntimeException | LinkageError ignored) {
                return false;
            }
        }

        @Override
        public void awaitReady(long ms) {
            VodConfig.get().awaitReady(ms);
        }

        @Override
        public String siteKey() {
            try {
                for (Site site : VodConfig.get().getSites()) if (API.equals(site.getApi())) return site.getKey();
            } catch (RuntimeException | LinkageError ignored) {
                // No configuration yet.
            }
            return null;
        }

        @Override
        public boolean skipped(String key) {
            try {
                Site site = VodConfig.get().getSite(key);
                return com.fongmi.android.tv.api.loader.BaseLoader.get().knownLethal(site.getKey(), site.getApi(), site.getExt(), site.getJar());
            } catch (RuntimeException | LinkageError ignored) {
                return false;
            }
        }

        @Override
        public Result home(String key) throws Exception {
            return SiteApi.homeContent(VodConfig.get().getSite(key));
        }

        @Override
        public Result category(String key, String tid) throws Exception {
            return SiteApi.categoryContent(key, tid, "1", true, new HashMap<>());
        }

        @Override
        public void press(String key, String action) throws Exception {
            SiteApi.action(key, action);
        }
    };

    private DriveLoginEntry() {
    }

    /** Whether this configuration has the source that holds the plugin's logins. */
    public static boolean available() {
        return state() == State.PRESENT;
    }

    public static State state() {
        return state(DEVICE);
    }

    static State state(Host host) {
        String key = host.siteKey();
        if (key != null) return host.skipped(key) ? State.SKIPPED : State.PRESENT;
        return host.ready() || !host.configured() ? State.ABSENT : State.LOADING;
    }

    /**
     * Whether a refused line may point to Settings: on the TV, where the row is, with that source, and not
     * while its class is left out (the row could not open the window then: the same dead end as #69).
     */
    public static boolean offered() {
        return "leanback".equals(BuildConfig.FLAVOR) && available();
    }

    /**
     * Asks the plugin to show its window, once the configuration is there. Blocks on the configuration and
     * the plugin: never on the main thread. Nothing is pressed when {@code wanted} has turned false meanwhile
     * (the user left Settings while it waited).
     */
    public static Outcome open(BooleanSupplier wanted) {
        long start = SystemClock.elapsedRealtime();
        long[] waited = new long[1];
        Outcome outcome = open(DEVICE, wanted, SystemClock::elapsedRealtime, waited);
        DiagnosticLog.write(App.get(), "drive_login_entry", "outcome=" + outcome.name().toLowerCase(java.util.Locale.ROOT) + " ms=" + (SystemClock.elapsedRealtime() - start) + " waited=" + waited[0]);
        return outcome;
    }

    /** {@code waited[0]} gets the milliseconds spent waiting for the configuration. */
    static Outcome open(Host host, BooleanSupplier wanted, LongSupplier clock, long[] waited) {
        if (!host.configured() && host.siteKey() == null) return Outcome.NO_SITE;
        if (!host.ready()) {
            long since = clock.getAsLong();
            host.awaitReady(CONFIG_WAIT_MS);
            waited[0] = clock.getAsLong() - since;
            if (!host.ready()) return Outcome.NOT_READY;
            if (!wanted.getAsBoolean()) return Outcome.LEFT;
        }
        String key = host.siteKey();
        if (key == null) return Outcome.NO_SITE;
        if (host.skipped(key)) return Outcome.SKIPPED;
        try {
            Result home = host.home(key);
            String action = find(home.getList());
            List<Class> types = home.getTypes();
            for (int i = 0; action == null && i < Math.min(CATEGORIES, types.size()); i++) {
                action = find(host.category(key, types.get(i).getTypeId()).getList());
            }
            if (action == null) return Outcome.NO_ENTRY;
            if (!wanted.getAsBoolean()) return Outcome.LEFT;
            host.press(key, action);
            return Outcome.SHOWN;
        } catch (Throwable error) {
            // The first time in a process the class is asked for, the refusal comes as this failure.
            return lethal(error) ? Outcome.SKIPPED : Outcome.FAILED;
        }
    }

    private static boolean lethal(Throwable error) {
        for (int depth = 0; error != null && depth < 8; depth++, error = error.getCause()) {
            if (com.fongmi.android.tv.api.loader.JarLoader.LETHAL_MESSAGE.equals(error.getMessage())) return true;
        }
        return false;
    }

    /** The plugin's own item for its login window, among what it listed. */
    static String find(List<Vod> items) {
        for (Vod item : items) if (ACTION.equals(item.getAction())) return item.getAction();
        return null;
    }
}
