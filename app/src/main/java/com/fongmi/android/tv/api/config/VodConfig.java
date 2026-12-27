package com.fongmi.android.tv.api.config;

import android.os.SystemClock;
import android.text.TextUtils;

import com.fongmi.android.tv.App;
import com.fongmi.android.tv.diagnostics.ConfigFacts;
import com.fongmi.android.tv.diagnostics.ConfigTrace;
import com.fongmi.android.tv.diagnostics.DiagnosticLog;
import com.fongmi.android.tv.diagnostics.StartupGuard;
import com.fongmi.android.tv.utils.Task;
import com.fongmi.android.tv.api.Decoder;
import com.fongmi.android.tv.api.loader.BaseLoader;
import com.fongmi.android.tv.bean.Config;
import com.fongmi.android.tv.bean.Parse;
import com.fongmi.android.tv.bean.Rule;
import com.fongmi.android.tv.bean.Site;
import com.fongmi.android.tv.event.ConfigEvent;
import com.fongmi.android.tv.event.RefreshEvent;
import com.fongmi.android.tv.impl.Callback;
import com.fongmi.android.tv.source.Catalog;
import com.fongmi.android.tv.source.CatalogBook;
import com.fongmi.android.tv.source.CatalogFetch;
import com.fongmi.android.tv.source.CatalogStore;
import com.fongmi.android.tv.utils.UrlUtil;
import com.github.catvod.bean.Doh;
import com.github.catvod.bean.Header;
import com.github.catvod.bean.Proxy;
import com.github.catvod.utils.Json;
import com.google.gson.JsonObject;

import java.util.ArrayList;
import java.io.IOException;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Function;
import java.util.stream.Collectors;

public class VodConfig extends BaseConfig {

    private static final String TAG = VodConfig.class.getSimpleName();
    private static final java.util.concurrent.atomic.AtomicLong DISCOVERY_REVISION = new java.util.concurrent.atomic.AtomicLong();

    public static long getDiscoveryRevision() { return DISCOVERY_REVISION.get(); }

    private static void discoveryChanging() {
        DISCOVERY_REVISION.incrementAndGet();
        ConfigEvent.vodLoading();
    }

    @Override public void load(Callback callback) {
        discoveryChanging();
        super.load(callback);
    }

    private Site home;
    private String wall;
    private Parse parse;
    private List<Doh> doh;
    private List<Rule> rules;
    private List<Site> sites;
    private List<String> ads;
    private List<String> flags;
    private List<Parse> parses;
    /** What an upload says about the configuration held here; null while there is none. */
    private volatile ConfigFacts facts;
    /** The mark of the configuration the load in hand has read, for its config_load line. */
    private volatile String cfg = "";
    /** The configuration's own plugin package, as it names it. */
    private volatile String spider;
    /** What a load that ended while another configuration was in use still has for the live and wallpaper side. */
    final AtomicReference<Runnable> untold = new AtomicReference<>();

    public static VodConfig get() {
        return Loader.INSTANCE;
    }

    public static int getCid() {
        return get().getConfig().getId();
    }

    public static String getUrl() {
        return get().getConfig().getUrl();
    }

    public static String getDesc() {
        return get().getConfig().getDesc();
    }

    public static int getHomeIndex() {
        return get().getSites().indexOf(get().getHome());
    }

    public static boolean hasParse() {
        return !get().getParses().isEmpty();
    }

    public static void load(Config config, Callback callback) {
        get().clear().config(config).load(callback);
    }

    /**
     * Load a new aggregate without discarding the previous working object on failure. fresh: its plugins are made anew,
     * as load(Config, Callback) does; the configuration before then has its own started again when it comes back.
     */
    public static void switchWithRollback(Config config, boolean fresh, Callback callback) {
        VodConfig previous = get();
        VodConfig next = new VodConfig().config(config);
        if (fresh) BaseLoader.renew();
        Loader.INSTANCE = next;
        try {
            next.load(rollback(previous, next, callback));
        } catch (RuntimeException | Error e) {
            next.drop();
            if (next.isCurrent()) previous.takeBack(next);
            throw e;
        }
    }

    /**
     * The answer of a switch counts only while no other load has taken its place on the instance: rolling back then
     * would take the configuration away from under the other one.
     */
    static Callback rollback(VodConfig previous, VodConfig next, Callback callback) {
        return new Callback() {
            private volatile int load;

            @Override
            public void start() {
                load = next.getLoad();
                callback.start();
            }

            @Override
            public void success() {
                if (!next.isOn(load)) return;
                next.getConfig().update();
                RuleConfig.get().invalidate();
                callback.success();
            }

            @Override
            public void error() {
                error("");
            }

            @Override
            public void error(String message) {
                if (!next.isOn(load)) return;
                previous.takeBack(next);
                // With no line before (a new installation) there is nothing kept to speak of.
                callback.error(previous.isLoaded() ? "切换失败，已保留原线路。" + message : message.isEmpty() ? "加载失败" : "加载失败：" + message);
            }
        };
    }

    /** In use again after a switch that failed. */
    private void takeBack(VodConfig failed) {
        discoveryChanging();
        Loader.INSTANCE = this;
        if (!TextUtils.isEmpty(spider)) BaseLoader.get().setMain(spider);
        if (home != null) BaseLoader.get().setRecent(home.getKey(), home.getApi(), home.getJar());
        RuleConfig.get().invalidate();
        // Called off by the switch while it was still being fetched, it would leave the app without any.
        if (config != null && !config.isEmpty()) startIfNeeded();
        Config held = config;
        String jar = spider;
        if (untold.get() != null || !TextUtils.isEmpty(jar)) Task.submit(() -> catchUp(held, jar));
    }

    /**
     * What was left out while the other one was in use: the live and wallpaper side and its place as the newest, when its
     * load ended meanwhile, and its plugin package, when the switch had the plugins made anew.
     */
    private void catchUp(Config held, String jar) {
        // Another load on this instance since (a cast): its configuration has not shown yet that it loads.
        if (!isCurrent() || config != held) return;
        if (tell()) held.update();
        if (TextUtils.isEmpty(jar)) return;
        try {
            BaseLoader.get().parseJar(jar, this::isCurrent, true);
        } catch (RuntimeException ignored) {
            // Its sources ask for it again.
        }
    }

    @Override
    protected boolean isCurrent() {
        return Loader.INSTANCE == this;
    }

    /** This is the configuration in use, and no other load has been started on it since that one. */
    public boolean isOn(int load) {
        return isCurrent() && getLoad() == load;
    }

    public VodConfig init() {
        return config(Config.vod());
    }

    public VodConfig config(Config config) {
        discoveryChanging();
        this.config = config;
        return this;
    }

    public VodConfig clear() {
        discoveryChanging();
        ads = null;
        doh = null;
        home = null;
        wall = null;
        parse = null;
        sites = null;
        flags = null;
        rules = null;
        facts = null;
        parses = null;
        spider = null;
        untold.set(null);
        BaseLoader.get().clear();
        RuleConfig.get().invalidate();
        return this;
    }

    @Override
    protected String getTag() {
        return TAG;
    }

    @Override
    protected Config defaultConfig() {
        return Config.vod();
    }

    @Override
    protected void postEvent() {
        super.postEvent();
        ConfigEvent.vod();
    }

    private volatile boolean preferSaved;
    private volatile boolean startedSaved;

    /**
     * The next automatic load starts from the saved copy when there is a recent one, and checks the address
     * in the background; a changed configuration is used from the next start. Loads the user asks for
     * (refresh, another line) still go to the network first.
     */
    public VodConfig preferSaved() {
        preferSaved = true;
        return this;
    }

    @Override
    protected void onDemand() {
        preferSaved = true;
    }

    @Override
    protected boolean startedFromSaved() {
        return startedSaved;
    }

    @Override
    protected void load(Config config) throws Throwable {
        // Loads the app starts by itself stop after two launches in a row that did not survive one.
        boolean automatic = preferSaved;
        // Asked for before anything loads: a last load that ended with its process is said here, paused or not.
        ConfigTrace trace = ConfigTrace.get();
        if (automatic && StartupGuard.paused()) {
            preferSaved = false;
            throw new StartupGuard.Paused();
        }
        if (!TextUtils.isEmpty(config.getUrl())) {
            StartupGuard.loading(automatic);
            trace.started(config.getUrl(), automatic);
        }
        // A load the user asked for also fetches the JavaScript sources' scripts again.
        if (!automatic) BaseLoader.get().expireScripts();
        try {
            loadGuarded(config);
            StartupGuard.loaded();
            trace.ended("ok", "from=" + (startedSaved ? "saved" : fetchFailure == null ? "network" : "kept"));
        } catch (Throwable e) {
            StartupGuard.failed();
            trace.ended(Thread.currentThread().isInterrupted() ? "cancelled" : "failed", "kind=" + ConfigFailure.kind(e) + " stage=" + stage);
            throw e;
        }
    }

    private void loadGuarded(Config config) throws Throwable {
        String url = UrlUtil.convert(config.getUrl());
        boolean trySaved = preferSaved;
        preferSaved = false;
        startedSaved = false;
        parts.setLength(0);
        mark = SystemClock.elapsedRealtime();
        fetchFailure = null;
        cfg = "";
        step("copy");
        JsonObject saved = trySaved ? VodConfigFetch.saved(url, config.getJson(), System.currentTimeMillis()) : null;
        part("copy");
        if (saved != null) {
            fromSaved = true;
            try { checkJson(config, saved); } finally { fromSaved = false; }
            if (Thread.currentThread().isInterrupted()) throw new java.util.concurrent.CancellationException();
            startedSaved = true;
            checkLater(config, url, saved);
            return;
        }
        step("fetch");
        VodConfigFetch.Loaded loaded = VodConfigFetch.load(url, config.getJson(), System.currentTimeMillis(),
                () -> Decoder.getJson(url, TAG, VodConfigFetch.ATTEMPT_TIMEOUT_MS));
        part("fetch");
        if (loaded.failure() != null) fetchFailure = ConfigFailure.kind(loaded.failure());
        checkJson(config, loaded.object());
        if (Thread.currentThread().isInterrupted()) throw new java.util.concurrent.CancellationException();
        if (loaded.cached()) {
            config.setNotice("网络暂时不可用，已使用上次成功获取的配置");
        } else if (!VodConfigFetch.catalogOnly(loaded.object())) {
            // Save complete parsed metadata only; plugin artifacts have their own successful-load cache.
            config.setJson(VodConfigFetch.snapshot(url, loaded.object(), System.currentTimeMillis()));
            // The row may have been given another address since (设置): it is no longer this load's to write.
            if (isCurrent()) config.save();
        }
    }

    /** After a start from the saved copy: ask the address once, off the main thread, and keep its answer. */
    private void checkLater(Config config, String url, JsonObject saved) {
        Task.execute(() -> {
            long started = SystemClock.elapsedRealtime();
            VodConfigFetch.Refreshed result = VodConfigFetch.refresh(saved, () -> Decoder.getJson(url, TAG, VodConfigFetch.ATTEMPT_TIMEOUT_MS));
            // Another line or a reload since: its own load owns the saved copy.
            boolean current = Loader.INSTANCE == this && this.config == config;
            if (current) {
                switch (result.kind()) {
                    case SAME, CHANGED -> {
                        config.setJson(VodConfigFetch.snapshot(url, result.fresh(), System.currentTimeMillis()));
                        config.save();
                    }
                    case REFUSED -> {
                        config.setJson("");
                        config.save();
                    }
                    case UNREACHABLE -> {
                    }
                }
            }
            DiagnosticLog.write(App.get(), "config_refresh", "ms=" + (SystemClock.elapsedRealtime() - started)
                    + " outcome=" + result.kind().name().toLowerCase(java.util.Locale.ROOT)
                    + (result.failure() == null ? "" : " kind=" + ConfigFailure.kind(result.failure())) + (current ? "" : " stale"));
        });
    }

    @Override
    protected boolean isLoaded() {
        return !getSites().isEmpty();
    }

    private void checkJson(Config config, JsonObject object) throws Throwable {
        step("config");
        if (object.has("msg")) throw ConfigFailure.refused(object.get("msg").getAsString());
        Catalog.Listing listing = Catalog.read(UrlUtil.convert(config.getUrl()), object);
        if (!listing.isCatalog()) {
            parseConfig(config, object);
            return;
        }
        String name = config.getName();
        CatalogStore.edit(book -> book.register(config.getUrl(), name, listing, System.currentTimeMillis()));
        // An address that is a configuration as well stays one; its catalog is offered in 线路.
        if (listing.sites()) parseConfig(config, object);
        else parseCatalog(config, listing);
    }

    private int catalogDepth;

    /**
     * A catalog (#57, user 2026-12-15: try one line, let the user pick when it fails): the line that last worked,
     * else the first line of the first store that has one (reading at most three stores to find it). Only that line
     * is loaded; when it fails, the error says so and the previous configuration stays (switchWithRollback), while
     * the catalog is kept for 线路. Before, the first "urls" entry was loaded and the catalog's own address deleted
     * (with any live configuration of the same address), so a failing first line left nothing to change to.
     */
    private void parseCatalog(Config config, Catalog.Listing listing) throws Throwable {
        if (catalogDepth > 0) throw ConfigFailure.nested("这条线路是一个目录，不是可用的配置");
        step("catalog");
        String subscription = config.getUrl();
        long started = SystemClock.elapsedRealtime();
        CatalogBook.Candidate candidate = CatalogStore.candidate(subscription);
        // Why the stores read on the way failed (kinds only), for the log.
        StringBuilder storeFailures = new StringBuilder();
        for (int reads = 0; reads < 3 && candidate != null && candidate.line() == null && candidate.store() != null; reads++) {
            String failed = CatalogFetch.readStore(subscription, candidate.store().url, TAG);
            if (failed != null) storeFailures.append(storeFailures.length() == 0 ? "" : ",").append(failed);
            if (Thread.currentThread().isInterrupted()) throw new java.util.concurrent.CancellationException();
            candidate = CatalogStore.candidate(subscription);
        }
        String lines = "lines=" + listing.lines().size() + " stores=" + listing.stores().size()
                + (storeFailures.length() == 0 ? "" : " store_failures=" + storeFailures);
        if (candidate == null || candidate.line() == null) {
            DiagnosticLog.write(App.get(), "catalog_load", lines + " outcome=no_line ms=" + (SystemClock.elapsedRealtime() - started));
            throw ConfigFailure.noLine("目录里没有读到可用线路，请在「线路」里选择");
        }
        CatalogBook.Line line = candidate.line();
        boolean last = line.url.equals(candidate.subscription().lastLine);
        Config child = Config.find(line.url, line.name, VOD);
        catalogDepth++;
        try {
            load(this.config = child);
        } catch (Throwable e) {
            // The line's own load set the stage it failed in; it is marked as the catalog's line.
            stage = "line_" + stage;
            DiagnosticLog.write(App.get(), "catalog_load", lines + " tried=" + (last ? "last" : "first") + " outcome=" + e.getClass().getSimpleName()
                    + " stage=" + stage + " kind=" + ConfigFailure.kind(e) + " ms=" + (SystemClock.elapsedRealtime() - started));
            throw e;
        } finally {
            catalogDepth--;
        }
        String store = candidate.store().url;
        CatalogStore.edit(book -> {
            book.remember(subscription, store, line.url);
            return null;
        });
        // The line is the configuration in use from now on (the catalog's own address never is).
        if (isCurrent()) child.update();
        DiagnosticLog.write(App.get(), "catalog_load", lines + " tried=" + (last ? "last" : "first") + " outcome=ok ms=" + (SystemClock.elapsedRealtime() - started));
    }

    private void parseConfig(Config config, JsonObject object) {
        if (!object.has("sites") || !object.get("sites").isJsonArray() || object.getAsJsonArray("sites").isEmpty())
            throw ConfigFailure.noSites();
        step("lists");
        initList(object);
        initSite(config, object);
        initParse(config, object);
        untold.set(() -> {
            initLive(config, object);
            initWall(config, object);
        });
        if (isCurrent()) tell();
        config.setLogo(Json.safeString(object, "logo"));
        config.setAssrt(Json.safeString(object, "assrt"));
        config.setNotice(Json.safeString(object, "notice"));
        config.setDanmaku(Json.safeString(object, "danmaku"));
    }

    private void initList(JsonObject object) {
        setHeaders(Header.arrayFrom(fetchArray(object, "headers")));
        setProxy(Proxy.arrayFrom(fetchArray(object, "proxy")));
        setRules(Rule.arrayFrom(fetchArray(object, "rules")));
        setDoh(Doh.arrayFrom(fetchArray(object, "doh")));
        setFlags(Json.safeListString(object, "flags"));
        setHosts(Json.safeListString(object, "hosts"));
        setAds(Json.safeListString(object, "ads"));
    }

    /** The live and wallpaper side are the whole app's: only the configuration in use sets them. */
    private boolean tell() {
        Runnable shared = untold.getAndSet(null);
        if (shared != null) shared.run();
        return shared != null;
    }

    private void initLive(Config config, JsonObject object) {
        if (Json.isEmpty(object, "lives")) return;
        Config temp = Config.find(config, LIVE).save();
        boolean sync = LiveConfig.get().needSync(config.getUrl());
        if (sync) LiveConfig.get().config(temp.update()).parse(object);
    }

    private void initWall(Config config, JsonObject object) {
        if (Json.isEmpty(object, "wallpaper")) return;
        this.wall = Json.safeString(object, "wallpaper");
        Config temp = Config.find(wall, config.getName(), WALL).save();
        boolean sync = WallConfig.get().needSync(wall);
        if (sync) WallConfig.get().config(temp.update());
    }

    private void initSite(Config config, JsonObject object) {
        String spider = this.spider = Json.safeString(object, "spider");
        ConfigFacts facts = ConfigFacts.of(object);
        cfg = facts.cfg();
        // On disk before the package's own code runs: that can end the process.
        ConfigTrace.get().known(cfg);
        part("lists");
        step("jar");
        try {
            BaseLoader.get().parseJar(spider, this::isCurrent, fromSaved);
            part("jar");
            // Now: the loader's own word for what it uses, which the file at the address need not be.
            facts = facts.plugin(BaseLoader.get().loadedHash(spider));
        } catch (RuntimeException e) {
            part("jar");
            if (Thread.currentThread().isInterrupted()) throw e;
            boolean networkFailure = false;
            for (Throwable cause = e; cause != null; cause = cause.getCause()) {
                if (cause instanceof IOException) networkFailure = true;
            }
            if (!networkFailure) throw e;
            // A failed warm-up must not erase valid site metadata or block independent HTTP sources.
            // Site.spider() retries on demand; unsuccessful artifacts are never cached as loaded.
        }
        step("sites");
        setSites(Json.safeListElement(object, "sites").stream().map(e -> Site.objectFrom(e, spider)).distinct().collect(Collectors.toCollection(ArrayList::new)));
        this.facts = facts;
        Map<String, Site> items = Site.findAll().stream().collect(Collectors.toMap(Site::getKey, Function.identity()));
        getSites().forEach(site -> site.sync(items.get(site.getKey())));
        setHome(config, getSites().isEmpty() ? new Site() : getSites().stream().filter(item -> item.getKey().equals(config.getHome())).findFirst().orElse(getSites().get(0)), false);
        part("sites");
        step("rest");
    }

    // Where a load's time went, for the log: copy/fetch (the configuration), lists, jar (the plugin
    // package), sites, rest. A TV took 7-10s per start and the log could not say on what.
    private final StringBuilder parts = new StringBuilder();
    private long mark;
    private boolean fromSaved;

    /**
     * The step a load is in, for a failure's line (stage=): copy (the saved copy), fetch (the address and its
     * answer), config (what the answer is), catalog (a catalog's stores), lists, jar (the plugin package), sites,
     * rest; line_X: the catalog's line failed in its step X. With the failure's kind (ConfigFailure).
     */
    private volatile String stage = "";
    /** Why the address gave nothing usable when the saved copy was used instead. */
    private volatile String fetchFailure;

    private void step(String name) {
        stage = name;
    }

    /** The name the time since the last part goes under: the step a failure came in, else rest. */
    private String trailing = "rest";

    @Override
    protected String detail(boolean failed) {
        if (failed) {
            String name = stage.isEmpty() ? "none" : stage;
            trailing = name;
            return " stage=" + name + cfg();
        }
        return (fetchFailure == null ? "" : " fetch=" + fetchFailure) + cfg();
    }

    private String cfg() {
        return cfg.isEmpty() ? "" : " cfg=" + cfg;
    }

    private void part(String name) {
        long now = SystemClock.elapsedRealtime();
        if (parts.length() > 0) parts.append(',');
        parts.append(name).append(':').append(now - mark);
        mark = now;
    }

    @Override
    protected String timing() {
        if (parts.length() == 0) return "";
        part(trailing);
        trailing = "rest";
        String text = " parts=" + parts;
        parts.setLength(0);
        return text;
    }

    private void initParse(Config config, JsonObject object) {
        setParses(Json.safeListElement(object, "parses").stream().map(Parse::objectFrom).distinct().collect(Collectors.toCollection(ArrayList::new)));
        setParse(config, getParses().isEmpty() ? new Parse() : getParses().stream().filter(item -> item.getName().equals(config.getParse())).findFirst().orElse(getParses().get(0)), false);
    }

    public ConfigFacts getFacts() {
        ConfigFacts held = facts;
        String jar = spider;
        // Its package can have come later than the configuration, with the first source that asked for it again, and be another one then.
        String now = held == null || TextUtils.isEmpty(jar) ? null : BaseLoader.get().loadedHash(jar);
        return TextUtils.isEmpty(now) ? held : held.plugin(now);
    }

    public List<Site> getSites() {
        return sites == null ? Collections.emptyList() : sites;
    }

    private void setSites(List<Site> sites) {
        this.sites = sites;
    }

    public List<Parse> getParses() {
        return parses == null ? Collections.emptyList() : parses;
    }

    private void setParses(List<Parse> parses) {
        if (!parses.isEmpty()) parses.add(0, Parse.god());
        this.parses = parses;
    }

    public List<Doh> getDoh() {
        List<Doh> items = Doh.get(App.get());
        if (doh == null) return items;
        items.removeAll(doh);
        items.addAll(doh);
        return items;
    }

    private void setDoh(List<Doh> doh) {
        this.doh = doh;
    }

    public List<Rule> getRules() {
        return rules == null ? Collections.emptyList() : rules;
    }

    private void setRules(List<Rule> rules) {
        this.rules = rules;
        RuleConfig.get().invalidate();
    }

    public List<Parse> getParses(int type) {
        return getParses().stream().filter(item -> item.getType() == type).toList();
    }

    public List<Parse> getParses(int type, String flag) {
        List<Parse> items = getParses(type);
        List<Parse> filter = items.stream().filter(item -> item.getExt().getFlag().contains(flag)).toList();
        return filter.isEmpty() ? items : filter;
    }

    public List<String> getFlags() {
        return flags == null ? Collections.emptyList() : flags;
    }

    private void setFlags(List<String> flags) {
        this.flags = flags;
    }

    public List<String> getAds() {
        return ads == null ? Collections.emptyList() : ads;
    }

    private void setAds(List<String> ads) {
        this.ads = ads;
        RuleConfig.get().invalidate();
    }

    public Parse getParse() {
        return parse == null ? new Parse() : parse;
    }

    public void setParse(Parse parse) {
        setParse(getConfig(), parse, true);
    }

    public Site getHome() {
        return home == null ? new Site() : home;
    }

    public void setHome(Site site) {
        setHome(getConfig(), site, true);
        RefreshEvent.home();
    }

    public String getWall() {
        return TextUtils.isEmpty(wall) ? "" : wall;
    }

    public Parse getParse(String name) {
        return getParses().stream().filter(item -> item.getName().equals(name)).findFirst().orElse(new Parse());
    }

    public Site getSite(String key) {
        return getSites().stream().filter(item -> item.getKey().equals(key)).findFirst().orElse(new Site());
    }

    private void setParse(Config config, Parse parse, boolean save) {
        this.parse = parse;
        this.parse.setSelected(true);
        config.setParse(parse.getName());
        getParses().forEach(item -> item.setSelected(parse));
        if (save) config.save();
    }

    private void setHome(Config config, Site site, boolean save) {
        home = site;
        home.setSelected(true);
        config.setHome(home.getKey());
        if (save) config.save();
        getSites().forEach(item -> item.setSelected(home));
    }

    private static class Loader {
        static volatile VodConfig INSTANCE = new VodConfig();
    }
}
