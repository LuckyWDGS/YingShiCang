package com.fongmi.android.tv.api.loader;

import android.text.TextUtils;

import com.fongmi.android.tv.api.config.LiveConfig;
import com.fongmi.android.tv.api.config.VodConfig;
import com.fongmi.android.tv.bean.Live;
import com.fongmi.android.tv.bean.Site;
import com.fongmi.android.tv.utils.Task;
import com.github.catvod.crawler.Spider;
import com.github.catvod.crawler.SpiderNull;
import com.github.catvod.utils.Crypto;

import org.json.JSONObject;

import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.function.BooleanSupplier;

import dalvik.system.DexClassLoader;

public class BaseLoader {

    private final JarLoader jarLoader;
    private final PyLoader pyLoader;
    private final JsLoader jsLoader;

    private BaseLoader() {
        jarLoader = new JarLoader();
        pyLoader = new PyLoader();
        jsLoader = new JsLoader();
    }

    public static BaseLoader get() {
        return Loader.INSTANCE;
    }

    /**
     * From here on every plugin is made anew, and those there are end at once. They are not kept for a load that may
     * fail: an old plugin would then be ended while the new one of the same packed package, which shares its classes,
     * is already in use.
     */
    public static synchronized void renew() {
        BaseLoader before = Loader.INSTANCE;
        Loader.INSTANCE = new BaseLoader();
        before.clear();
    }

    private static boolean isJs(String api) {
        return api.contains(".js");
    }

    private static boolean isPy(String api) {
        return api.contains(".py");
    }

    private static boolean isCsp(String api) {
        return api.startsWith("csp_");
    }

    public void clear() {
        Task.execute(() -> {
            jarLoader.clear();
            pyLoader.clear();
            jsLoader.clear();
        });
    }

    public Spider getSpider(String key, String api, String ext, String jar) {
        if (isPy(api)) return pyLoader.getSpider(key, api, ext);
        else if (isJs(api)) return jsLoader.getSpider(key, api, ext, jar);
        else if (isCsp(api)) return jarLoader.getSpider(key, api, ext, jar);
        else return new SpiderNull();
    }

    /** A load the user asked for: the JavaScript sources' scripts are fetched again. */
    public void expireScripts() {
        jsLoader.expire();
    }

    /**
     * A plugin source that cannot answer: its package is known not to hold its class (until the package changes), or
     * the address of its script said the script is gone (JsLoader.knownGone).
     */
    public boolean knownMissing(String key, String api, String ext, String jar) {
        if (api == null || isPy(api)) return false;
        if (isJs(api)) return jsLoader.knownGone(api);
        return isCsp(api) && jarLoader.knownMissing(key, api, ext, jar);
    }

    /** A plugin source left out because making its class ended the process last time (JarLoader.knownLethal). */
    public boolean knownLethal(String key, String api, String ext, String jar) {
        return api != null && !isPy(api) && !isJs(api) && isCsp(api) && jarLoader.knownLethal(key, api, ext, jar);
    }

    /** An already initialized spider for this site, or null when it still has to be loaded. */
    public Spider cachedSpider(String key, String api, String ext, String jar) {
        if (isPy(api)) return pyLoader.cachedSpider(key, api, ext);
        else if (isJs(api)) return jsLoader.cachedSpider(key, api, ext, jar);
        else if (isCsp(api)) return jarLoader.cachedSpider(key, api, ext, jar);
        return null;
    }

    /** How many plugins this process has running, those of live sources included. */
    public int started() {
        return jarLoader.started() + pyLoader.started() + jsLoader.started();
    }

    public Spider getSpider(String key) {
        Site site = VodConfig.get().getSite(key);
        Live live = LiveConfig.get().getLive(key);
        if (!site.isEmpty()) return site.spider();
        if (!live.isEmpty()) return live.spider();
        return new SpiderNull();
    }

    public void setRecent(String key, String api, String jar) {
        if (isJs(api)) jsLoader.setRecent(key);
        else if (isPy(api)) pyLoader.setRecent(key);
        else if (isCsp(api)) jarLoader.setRecent(Crypto.md5(jar));
    }

    public Object[] proxy(Map<String, String> params) throws Exception {
        if (params.containsKey("siteKey")) return getSpider(params.get("siteKey")).proxy(params);
        if ("js".equals(params.get("do"))) return jsLoader.proxy(params);
        if ("py".equals(params.get("do"))) return pyLoader.proxy(params);
        return jarLoader.proxy(params);
    }

    /** The package of the configuration in use, when it is one whose package was loaded before. */
    public void setMain(String jar) {
        String key = Crypto.md5(jar);
        jarLoader.setMain(key);
        jarLoader.setRecent(key);
    }

    public void parseJar(String jar, boolean recent) {
        parseJar(jar, () -> recent, false);
    }

    /**
     * recent: whether it is the package of the configuration in use, asked again after the load, which can take longer
     * than the user stays with that configuration.
     * preferCached: a start from the saved configuration may load the verified copy before asking the network.
     */
    public void parseJar(String jar, BooleanSupplier recent, boolean preferCached) {
        if (TextUtils.isEmpty(jar)) return;
        String key = Crypto.md5(jar);
        if (recent.getAsBoolean()) jarLoader.setMain(key);
        jarLoader.parseJar(key, jar, preferCached);
        if (recent.getAsBoolean()) jarLoader.setRecent(key);
    }

    /** The SHA-256 of the plugin package in use for this address (JarLoader.loadedHash). */
    public String loadedHash(String jar) {
        return jarLoader.loadedHash(jar);
    }

    public DexClassLoader dex(String jar) {
        return jarLoader.dex(jar);
    }

    public JSONObject jsonExt(String key, LinkedHashMap<String, String> jxs, String url) throws Throwable {
        return jarLoader.jsonExt(key, jxs, url);
    }

    public JSONObject jsonExtMix(String flag, String key, String name, LinkedHashMap<String, HashMap<String, String>> jxs, String url) throws Throwable {
        return jarLoader.jsonExtMix(flag, key, name, jxs, url);
    }

    private static class Loader {
        static volatile BaseLoader INSTANCE = new BaseLoader();
    }
}
