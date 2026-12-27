package com.fongmi.android.tv.source;

import com.fongmi.android.tv.api.config.VodConfig;
import com.fongmi.android.tv.bean.Config;
import com.fongmi.android.tv.impl.Callback;
import org.greenrobot.eventbus.EventBus;
import java.util.concurrent.atomic.AtomicReference;

public final class SourceManager {
    /**
     * The switch under way is known by the load it started: the instance and the load's number there. Another load can
     * take its place without an answer to it (a cast, a phone's history, Home opened again), and then it is over.
     */
    private static final class Switch {
        private volatile VodConfig config;
        private volatile int load;
        void started() { load = VodConfig.get().getLoad(); config = VodConfig.get(); }
        boolean running() { return config == null || config.isOn(load); }
    }
    private static final AtomicReference<Switch> switching = new AtomicReference<>();
    public record Saved(String name) {}
    private static final okhttp3.OkHttpClient namesClient = com.github.catvod.net.OkHttp.client().newBuilder()
            .callTimeout(6, java.util.concurrent.TimeUnit.SECONDS).build();
    private static String autoName(String url) {
        Config existing = com.fongmi.android.tv.db.AppDatabase.get().getConfigDao().find(url,0);
        if (existing != null && existing.getName() != null && !existing.getName().trim().isEmpty()) return existing.getName();
        try (okhttp3.Response response = namesClient.newCall(new okhttp3.Request.Builder().url(url).build()).execute()) {
            if (!response.isSuccessful() || response.body() == null) return SourceNames.fallback(url);
            int limit = 2 * 1024 * 1024;
            // Bound metadata downloads without executing any source plugin.
            java.io.InputStream stream = response.body().byteStream();
            java.io.ByteArrayOutputStream buffer = new java.io.ByteArrayOutputStream();
            byte[] chunk = new byte[8192];
            int count;
            while (buffer.size() <= limit && (count = stream.read(chunk,0,Math.min(chunk.length,limit+1-buffer.size()))) != -1) buffer.write(chunk,0,count);
            byte[] bytes = buffer.toByteArray();
            if (bytes.length > limit) return SourceNames.fallback(url);
            String json = com.fongmi.android.tv.api.Decoder.decodeConfig(response.request().url().toString(), new String(bytes, java.nio.charset.StandardCharsets.UTF_8));
            String label = SourceNames.metadata(com.github.catvod.utils.Json.parse(json).getAsJsonObject());
            if (!label.isEmpty()) return label;
        } catch (Exception ignored) { }
        return SourceNames.fallback(url);
    }
    public static Config save(String name, String address) {
        String url = SourceInput.url(address);
        boolean automatic = name == null || name.trim().isEmpty();
        String label = automatic ? autoName(url) : SourceInput.name(name, url);
        Config item;
        synchronized (SourceManager.class) {
            Config existing = com.fongmi.android.tv.db.AppDatabase.get().getConfigDao().find(url,0);
            if (automatic && existing != null && existing.getName() != null && !existing.getName().trim().isEmpty()) label = existing.getName();
            item = Config.find(url, label, 0).save();
        } // Never marks an added line as active.
        EventBus.getDefault().post(new Saved(label));
        return item;
    }
    public static boolean busy() { Switch last = switching.get(); return last != null && last.running(); }
    public static void activate(Config item, Callback callback) { activate(item, false, callback); }
    /** For 手动配置地址, which is also how the configuration in use is loaded again: its plugins are made anew. */
    public static void reload(Config item, Callback callback) { activate(item, true, callback); }
    /**
     * For what brings its own configuration, a cast or a phone's history: the one in use stays when that one does not
     * load. While a switch is under way it takes that one's place, as before.
     */
    public static void open(Config item, Callback callback) {
        if (!busy()) { activate(item, callback); return; }
        VodConfig here = VodConfig.get();
        VodConfig.load(item, new Callback() {
            @Override public void start() { callback.start(); }
            // Not once the user has gone on to another one: the phone's records would be written into that one's.
            @Override public void success() { if (VodConfig.get() == here) callback.success(); }
            @Override public void error() { callback.error(); }
            @Override public void error(String message) { callback.error(message); }
        });
    }
    private static void activate(Config item, boolean fresh, Callback callback) {
        Switch last = switching.get(), mine = new Switch();
        if (last != null && last.running() || !switching.compareAndSet(last, mine)) { callback.error("正在切换线路，请稍候"); return; }
        try {
            VodConfig.switchWithRollback(item, fresh, new Callback() {
                @Override public void start() { mine.started(); callback.start(); }
                @Override public void success() { switching.compareAndSet(mine, null); callback.success(); }
                @Override public void error(String message) { switching.compareAndSet(mine, null); callback.error(message); }
            });
        } catch (RuntimeException | Error e) {
            switching.compareAndSet(mine, null);
            throw e;
        }
    }
}
