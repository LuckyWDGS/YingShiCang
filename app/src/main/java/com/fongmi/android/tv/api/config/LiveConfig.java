package com.fongmi.android.tv.api.config;

import android.text.TextUtils;

import com.fongmi.android.tv.api.Decoder;
import com.fongmi.android.tv.api.LiveApi;
import com.fongmi.android.tv.api.loader.BaseLoader;
import com.fongmi.android.tv.api.parser.LiveParser;
import com.fongmi.android.tv.bean.Channel;
import com.fongmi.android.tv.App;
import com.fongmi.android.tv.bean.Config;
import com.fongmi.android.tv.bean.Group;
import com.fongmi.android.tv.bean.Keep;
import com.fongmi.android.tv.bean.Live;
import com.fongmi.android.tv.bean.Rule;
import com.fongmi.android.tv.db.AppDatabase;
import com.fongmi.android.tv.diagnostics.DiagnosticLog;
import com.fongmi.android.tv.event.ConfigEvent;
import com.fongmi.android.tv.impl.Callback;
import com.fongmi.android.tv.setting.LiveSetting;
import com.fongmi.android.tv.source.Catalog;
import com.fongmi.android.tv.source.CatalogBook;
import com.fongmi.android.tv.source.CatalogFetch;
import com.fongmi.android.tv.source.CatalogStore;
import com.fongmi.android.tv.utils.UrlUtil;
import com.github.catvod.bean.Header;
import com.github.catvod.bean.Proxy;
import com.github.catvod.utils.Json;
import com.google.gson.JsonObject;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;

public class LiveConfig extends BaseConfig {

    private static final String TAG = LiveConfig.class.getSimpleName();

    private Live home;
    private List<Live> lives;
    private List<Rule> rules;
    private List<String> ads;
    private int catalogDepth;

    public static LiveConfig get() {
        return Loader.INSTANCE;
    }

    public static String getUrl() {
        return get().getConfig().getUrl();
    }

    public static String getDesc() {
        return get().getConfig().getDesc();
    }

    public static String getResp() {
        return get().getHome().getCore().getResp();
    }

    public static int getHomeIndex() {
        return get().getLives().indexOf(get().getHome());
    }

    public static boolean isOnly() {
        return get().getLives().size() == 1;
    }

    public static boolean isEmpty() {
        return get().getHome().isEmpty();
    }

    public static boolean hasUrl() {
        return !TextUtils.isEmpty(getUrl());
    }

    public static void load(Config config, Callback callback) {
        get().clear().config(config).load(callback);
    }

    public LiveConfig init() {
        return config(Config.live());
    }

    public LiveConfig config(Config config) {
        this.config = config;
        if (config.isEmpty()) return this;
        this.sync = config.getUrl().equals(VodConfig.getUrl());
        return this;
    }

    public LiveConfig clear() {
        ads = null;
        home = null;
        lives = null;
        rules = null;
        RuleConfig.get().invalidate();
        return this;
    }

    @Override
    protected String getTag() {
        return TAG;
    }

    @Override
    protected Config defaultConfig() {
        return Config.live();
    }

    @Override
    protected void postEvent() {
        super.postEvent();
        ConfigEvent.live();
    }

    @Override
    protected void load(Config config) throws Throwable {
        String json = Decoder.getJson(UrlUtil.convert(config.getUrl()), TAG);
        if (Json.isObj(json)) checkJson(config, Json.parse(json).getAsJsonObject());
        else parseText(config, json);
        // A line picked from a catalog's list by hand is that catalog's last working line from now on.
        if (catalogDepth == 0) rememberListed(config.getUrl());
    }

    @Override
    protected boolean isLoaded() {
        return !getLives().isEmpty() && !getHome().getGroups().isEmpty();
    }

    @Override
    public synchronized void ensureLoaded() {
        try {
            if (isLoaded()) return;
            super.ensureLoaded();
            LiveApi.parse(getHome());
            LiveApi.parseXml(getHome());
        } catch (Throwable e) {
            e.printStackTrace();
        }
    }

    public void load() {
        if (sync) return;
        load(new Callback());
    }

    private void parseText(Config config, String text) {
        Live live = new Live(UrlUtil.getName(config.getUrl()), config.getUrl()).sync();
        lives = new ArrayList<>(List.of(live));
        LiveParser.text(live, text);
        setHome(config, live, false);
    }

    private void checkJson(Config config, JsonObject object) throws Throwable {
        if (object.has("msg")) throw ConfigFailure.refused(object.get("msg").getAsString());
        Catalog.Listing listing = Catalog.read(UrlUtil.convert(config.getUrl()), object, "lives");
        if (!listing.isCatalog()) {
            parseConfig(config, object);
            return;
        }
        String name = config.getName();
        CatalogStore.edit(CatalogStore.LIVE, book -> book.register(config.getUrl(), name, listing, System.currentTimeMillis()));
        // An address that is a live configuration as well stays one; its catalog is offered in 直播线路.
        if (listing.sites()) parseConfig(config, object);
        else parseCatalog(config, listing);
    }

    /**
     * A live catalog (2026-12-17, user: 做多仓剩下两块), as VodConfig's: the line that last worked, else the first
     * line of the first store that has one (at most three stores read to find it). Only that line is loaded; when it
     * fails the caller keeps the live configuration it had, and the catalog stays for 直播线路. Before, the first
     * "urls" entry was loaded and the catalog's own address deleted; a "storeHouse" gave no channels at all.
     */
    private void parseCatalog(Config config, Catalog.Listing listing) throws Throwable {
        if (catalogDepth > 0) throw ConfigFailure.nested("这条线路是一个目录，不是可用的直播配置");
        String subscription = config.getUrl();
        long started = android.os.SystemClock.elapsedRealtime();
        CatalogBook.Candidate candidate = CatalogStore.candidate(CatalogStore.LIVE, subscription);
        StringBuilder storeFailures = new StringBuilder();
        for (int reads = 0; reads < 3 && candidate != null && candidate.line() == null && candidate.store() != null; reads++) {
            String failed = CatalogFetch.readStore(CatalogStore.LIVE, subscription, candidate.store().url, TAG);
            if (failed != null) storeFailures.append(storeFailures.length() == 0 ? "" : ",").append(failed);
            if (Thread.currentThread().isInterrupted()) throw new java.util.concurrent.CancellationException();
            candidate = CatalogStore.candidate(CatalogStore.LIVE, subscription);
        }
        String lines = "type=live lines=" + listing.lines().size() + " stores=" + listing.stores().size()
                + (storeFailures.length() == 0 ? "" : " store_failures=" + storeFailures);
        if (candidate == null || candidate.line() == null) {
            DiagnosticLog.write(App.get(), "catalog_load", lines + " outcome=no_line ms=" + (android.os.SystemClock.elapsedRealtime() - started));
            throw ConfigFailure.noLine("目录里没有读到可用的直播线路，请在「直播线路」里选择");
        }
        CatalogBook.Line line = candidate.line();
        boolean last = line.url.equals(candidate.subscription().lastLine);
        Config child = Config.find(line.url, line.name, LIVE);
        catalogDepth++;
        try {
            load(this.config = child);
        } catch (Throwable e) {
            DiagnosticLog.write(App.get(), "catalog_load", lines + " tried=" + (last ? "last" : "first") + " outcome=" + e.getClass().getSimpleName()
                    + " stage=line kind=" + ConfigFailure.kind(e) + " ms=" + (android.os.SystemClock.elapsedRealtime() - started));
            throw e;
        } finally {
            catalogDepth--;
        }
        String store = candidate.store().url;
        CatalogStore.edit(CatalogStore.LIVE, book -> {
            book.remember(subscription, store, line.url);
            return null;
        });
        // The line is the live configuration in use from now on (the catalog's own address never is).
        child.update();
        DiagnosticLog.write(App.get(), "catalog_load", lines + " tried=" + (last ? "last" : "first") + " outcome=ok ms=" + (android.os.SystemClock.elapsedRealtime() - started));
    }

    /** The catalog and store that list the address, when one does and it is not already their last line. */
    private static void rememberListed(String url) {
        if (CatalogStore.isEmpty(CatalogStore.LIVE)) return;
        CatalogBook book = CatalogStore.read(CatalogStore.LIVE);
        for (CatalogBook.Subscription item : book.subscriptions()) {
            for (CatalogBook.Store store : item.stores) {
                if (store.lines == null) continue;
                for (CatalogBook.Line line : store.lines) {
                    if (!line.url.equals(url)) continue;
                    if (url.equals(item.lastLine) && store.url.equals(item.lastStore)) return;
                    String subscription = item.url;
                    String at = store.url;
                    CatalogStore.edit(CatalogStore.LIVE, edit -> {
                        edit.remember(subscription, at, url);
                        return null;
                    });
                    return;
                }
            }
        }
    }

    private void parseConfig(Config config, JsonObject object) {
        initList(object);
        initLive(config, object);
    }

    public void parse(JsonObject object) {
        // VodConfig has already attempted the shared plugin; do not repeat a failed download here.
        initLive(getConfig(), object, false);
    }

    private void initList(JsonObject object) {
        setHeaders(Header.arrayFrom(fetchArray(object, "headers")));
        setProxy(Proxy.arrayFrom(fetchArray(object, "proxy")));
        setRules(Rule.arrayFrom(fetchArray(object, "rules")));
        setHosts(Json.safeListString(object, "hosts"));
        setAds(Json.safeListString(object, "ads"));
    }

    private void initLive(Config config, JsonObject object) {
        initLive(config, object, true);
    }

    private void initLive(Config config, JsonObject object, boolean loadPlugin) {
        String spider = Json.safeString(object, "spider");
        // Not while the start-up guard holds the configuration back: this is the same plugin package.
        if (loadPlugin && !com.fongmi.android.tv.diagnostics.StartupGuard.paused()) BaseLoader.get().parseJar(spider, false);
        setLives(Json.safeListElement(object, "lives").stream().map(e -> Live.objectFrom(e, spider)).distinct().collect(Collectors.toCollection(ArrayList::new)));
        Map<String, Live> items = Live.findAll().stream().collect(Collectors.toMap(Live::getName, Function.identity()));
        getLives().forEach(live -> live.sync(items.get(live.getName())));
        setHome(config, getLives().isEmpty() ? new Live() : getLives().stream().filter(item -> item.getName().equals(config.getHome())).findFirst().orElse(getLives().get(0)), false);
    }

    public void setKeep(Channel channel) {
        if (home != null && !channel.getGroup().isHidden()) home.keep(channel).save();
    }

    public void applyKeepsToGroups(List<Group> items) {
        Set<String> key = Keep.getLive().stream().map(Keep::getKey).collect(Collectors.toSet());
        items.stream().filter(group -> !group.isKeep())
                .flatMap(group -> group.getChannel().stream())
                .filter(channel -> key.contains(channel.getName()))
                .forEach(channel -> items.get(0).add(channel));
    }

    public int[] findKeepPosition(List<Group> items) {
        String[] splits = getHome().getKeep().split(AppDatabase.SYMBOL);
        if (splits.length < 3) return new int[]{1, 0};
        for (int i = 0; i < items.size(); i++) {
            Group group = items.get(i);
            if (group.getName().equals(splits[0])) {
                int j = group.find(splits[1]);
                if (j != -1) {
                    group.getChannel().get(j).setIndex(splits[2]);
                    return new int[]{i, j};
                }
            }
        }
        return new int[]{1, 0};
    }

    public int[] findByChannelNumber(String number, List<Group> items) {
        int num = Integer.parseInt(number);
        for (int i = 0; i < items.size(); i++) {
            int j = items.get(i).find(num);
            if (j != -1) return new int[]{i, j};
        }
        return new int[]{-1, -1};
    }

    public List<Live> getLives() {
        return lives == null ? lives = new ArrayList<>() : lives;
    }

    private void setLives(List<Live> lives) {
        this.lives = lives;
    }

    public List<Rule> getRules() {
        return rules == null ? Collections.emptyList() : rules;
    }

    private void setRules(List<Rule> rules) {
        this.rules = rules;
        RuleConfig.get().invalidate();
    }

    public List<String> getAds() {
        return ads == null ? Collections.emptyList() : ads;
    }

    private void setAds(List<String> ads) {
        this.ads = ads;
        RuleConfig.get().invalidate();
    }

    public Live getHome() {
        return home == null ? new Live() : home;
    }

    public void setHome(Live home) {
        setHome(getConfig(), home, true);
    }

    public Live getLive(String key) {
        return getLives().stream().filter(item -> item.getName().equals(key)).findFirst().orElse(new Live());
    }

    private void setHome(Config config, Live live, boolean save) {
        home = live;
        home.setSelected(true);
        config.setHome(home.getName());
        if (save) config.save();
        getLives().forEach(item -> item.setSelected(home));
        if (!save && (home.isBoot() || LiveSetting.isBoot())) ConfigEvent.boot();
    }

    private static class Loader {
        static volatile LiveConfig INSTANCE = new LiveConfig();
    }
}
