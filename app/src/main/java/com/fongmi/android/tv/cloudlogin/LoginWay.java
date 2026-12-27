package com.fongmi.android.tv.cloudlogin;

import com.fongmi.android.tv.bean.Site;

import java.util.List;

/**
 * Where a drive can be logged in to that a source has just refused. Of 24 devices so refused in the logs of 2026-12 twelve
 * were told of no place, and nine were sent to Settings, whose logins are those of one plugin package: a source of another
 * one asks for its own (还没有配置夸克 Cookie，请先去配置中心登录夸克) and went on refusing after the scan.
 *
 * @param path  a place the app can name, and verb what to do there
 * @param hint  a sentence where there is none
 * @param label for the diagnostics log
 */
public record LoginWay(String path, String verb, String hint, String label) {

    public static final LoginWay NONE = new LoginWay("", "", "", "none");
    static final LoginWay SETTINGS = new LoginWay("设置 › 片源 › 网盘登录", "扫码", "", "settings");
    static final LoginWay OWN_CENTER = new LoginWay("", "", "请在这个片源自己的配置中心登录", "own");
    static final LoginWay NOWHERE = new LoginWay("", "", "当前配置里没找到登录的地方，请换线路或片源", "nowhere");
    private static final String CENTER = "配置中心";
    private static final int LONGEST_NAME = 16;

    /** Of the configuration in use. */
    public static LoginWay of(DriveLogins.LoginNeeded login, Site refuser, List<Site> sites) {
        return of(login, refuser, sites, DriveLoginEntry.offered(), DriveLoginEntry.state());
    }

    /** offered: Settings has the row for it and the row can be used (DriveLoginEntry). */
    static LoginWay of(DriveLogins.LoginNeeded login, Site refuser, List<Site> sites, boolean offered, DriveLoginEntry.State entry) {
        if (login.asks() == DriveLogins.Asks.CENTER) return center(refuser, sites, OWN_CENTER);
        boolean settings = offered && login.inSettings();
        // The plugin that shows a code of its own while a title plays; where Settings has none that code is the place.
        if (login.asks() == DriveLogins.Asks.SCAN) return settings ? SETTINGS : NONE;
        if (entry == DriveLoginEntry.State.LOADING) return NONE;
        for (Site site : sites) {
            if (!DriveLoginEntry.API.equals(site.getApi())) continue;
            // Left out for a while, or on a phone, which has no such row: the login is there all the same.
            if (samePackage(refuser, site) && login.inSettings()) return settings ? SETTINGS : NONE;
            break;
        }
        return center(refuser, sites, NOWHERE);
    }

    /**
     * Whether the login a source has just refused is the one kept where the app can see it, by the package of 我的云盘. A source
     * of another package speaks of its own: its 请先去配置中心登录 marked a login as expired in Settings that worked.
     */
    public static boolean isKept(DriveLogins.LoginNeeded login, Site refuser, List<Site> sites) {
        return login.asks() != DriveLogins.Asks.CENTER && usesKept(refuser, sites);
    }

    /** Whether a source plays its drives with that login. What it says marks the login, and what it plays clears it: both or neither. */
    static boolean usesKept(Site source, List<Site> sites) {
        // A script or a plain address keeps none there, with 我的云盘 in the configuration or without.
        if (!isPlugin(source)) return false;
        // These keep it in one place, the app's own files, whichever package they come in.
        if (source.getApi().endsWith("Guard")) return true;
        for (Site site : sites) if (DriveLoginEntry.API.equals(site.getApi())) return samePackage(source, site);
        return true;
    }

    private static boolean isPlugin(Site site) {
        return site.getApi().startsWith("csp_");
    }

    /** The same place, for a screen that speaks of several drives: which of them can be logged in to there. */
    LoginWay naming(String drive) {
        return new LoginWay(path, (verb.equals("扫码") ? "扫码登录" : verb) + drive, "", label);
    }

    private static LoginWay center(Site refuser, List<Site> sites, LoginWay without) {
        for (Site site : sites) {
            // A hidden one cannot be picked in the source list.
            if (!site.getName().contains(CENTER) || site.isHide() || !samePackage(refuser, site)) continue;
            String name = site.getName().trim();
            if (name.codePointCount(0, name.length()) > LONGEST_NAME) name = name.substring(0, name.offsetByCodePoints(0, LONGEST_NAME)) + "…";
            return new LoginWay("片源「" + name + "」", "登录", "", "center");
        }
        return without;
    }

    /** Every source is given the configuration's package, also those that are none of its classes (Site.objectFrom). */
    private static boolean samePackage(Site one, Site other) {
        return isPlugin(one) && isPlugin(other) && one.getJar().equals(other.getJar());
    }

    String text() {
        return path.isEmpty() ? hint : "可到 " + path + " " + verb;
    }
}
