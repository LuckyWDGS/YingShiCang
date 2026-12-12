package com.fongmi.android.tv.cloudlogin;

import android.os.SystemClock;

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

/**
 * The way from Settings to the plugin's own drive login window (user 2026-12-12). The plugin lists it in its
 * 我的云盘 source as 登入自己网盘: a window of its own with its four drives, whether each is logged in, and
 * its QR codes. While a title plays the same plugin shows a code for 40s (夸父) or 120s (嘟嘟) and then
 * refuses that drive until the app is started again, so Settings is where there is time to scan.
 *
 * <p>The app builds no login: it asks the source for its own list, finds the item the plugin put there and
 * presses it. A plugin without that item is left alone.</p>
 */
public final class DriveLoginEntry {

    static final String API = "csp_MyDriveGuard";
    static final String ACTION = "LoginShow";
    private static final int CATEGORIES = 3;

    public enum Outcome {SHOWN, NO_SITE, NO_ENTRY, FAILED}

    private DriveLoginEntry() {
    }

    /** Whether this configuration has the source that holds the plugin's logins. */
    public static boolean available() {
        return site() != null;
    }

    /** What a refused line adds on the TV, where Settings has the row; nothing elsewhere. */
    public static String hint() {
        return "leanback".equals(BuildConfig.FLAVOR) && available() ? "\n可到 设置 › 片源 › 网盘登录 扫码" : "";
    }

    private static Site site() {
        try {
            for (Site site : VodConfig.get().getSites()) if (API.equals(site.getApi())) return site;
        } catch (RuntimeException | LinkageError ignored) {
            // No configuration yet.
        }
        return null;
    }

    /** Asks the plugin to show its window. Blocks on the plugin: never on the main thread. */
    public static Outcome open() {
        long start = SystemClock.elapsedRealtime();
        Outcome outcome = show();
        DiagnosticLog.write(App.get(), "drive_login_entry", "outcome=" + outcome.name().toLowerCase(java.util.Locale.ROOT) + " ms=" + (SystemClock.elapsedRealtime() - start));
        return outcome;
    }

    private static Outcome show() {
        Site site = site();
        if (site == null) return Outcome.NO_SITE;
        try {
            Result home = SiteApi.homeContent(site);
            String action = find(home.getList());
            List<Class> types = home.getTypes();
            for (int i = 0; action == null && i < Math.min(CATEGORIES, types.size()); i++) {
                action = find(SiteApi.categoryContent(site.getKey(), types.get(i).getTypeId(), "1", true, new HashMap<>()).getList());
            }
            if (action == null) return Outcome.NO_ENTRY;
            SiteApi.action(site.getKey(), action);
            return Outcome.SHOWN;
        } catch (Throwable error) {
            return Outcome.FAILED;
        }
    }

    /** The plugin's own item for its login window, among what it listed. */
    static String find(List<Vod> items) {
        for (Vod item : items) if (ACTION.equals(item.getAction())) return item.getAction();
        return null;
    }
}
