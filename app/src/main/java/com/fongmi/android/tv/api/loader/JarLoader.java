package com.fongmi.android.tv.api.loader;

import android.content.Context;
import android.util.Log;

import com.fongmi.android.tv.App;
import com.fongmi.android.tv.api.SiteApi;
import com.fongmi.android.tv.api.compat.PluginNoticeCompatibility;
import com.fongmi.android.tv.api.compat.PythonPluginCompatibility;
import com.fongmi.android.tv.utils.Download;
import com.fongmi.android.tv.utils.UrlUtil;
import com.fongmi.chaquo.PythonRuntime;
import com.github.catvod.crawler.Spider;
import com.github.catvod.net.OkHttp;
import com.github.catvod.utils.Crypto;
import com.github.catvod.utils.Path;

import org.json.JSONObject;

import java.io.File;
import java.io.IOException;
import java.lang.reflect.Method;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.CancellationException;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;

import dalvik.system.DexClassLoader;

public class JarLoader {

    // Third-party destroy methods must never hold a cancelled search lane open.
    private static final ThreadPoolExecutor FAILED_CLEANUP = new ThreadPoolExecutor(1, 2, 30, TimeUnit.SECONDS,
            new ArrayBlockingQueue<>(32), runnable -> {
                Thread thread = new Thread(runnable, "plugin-failed-cleanup");
                thread.setDaemon(true);
                return thread;
            });

    static { FAILED_CLEANUP.allowCoreThreadTimeOut(true); }

    // Plugin files opened by this process; CacheJanitor never deletes them.
    private static final Set<String> LOADED_FILES = ConcurrentHashMap.newKeySet();

    public static Set<String> loadedFiles() {
        return Collections.unmodifiableSet(LOADED_FILES);
    }

    private final ConcurrentHashMap<String, DexClassLoader> loaders;
    private final ConcurrentHashMap<String, Method> methods;
    private final ConcurrentHashMap<String, Spider> spiders;
    /**
     * A missing class is a property of the current source artifact, not a
     * transient network failure. Keep that result for this loader lifetime so
     * aggregate searches do not repeatedly initialize the same broken source.
     */
    private final ConcurrentHashMap<String, String> deterministicFailures;
    private final JarFailures jarFailures = new JarFailures();
    // The package behind each loader, its hash (of the file as it was loaded),
    // the packages that have given at least one source class, and classes found missing before that.
    private final ConcurrentHashMap<String, File> files = new ConcurrentHashMap<>();
    private final ConcurrentHashMap<String, String> hashes = new ConcurrentHashMap<>();
    private final Set<String> proven = ConcurrentHashMap.newKeySet();
    // Sources (package + key + api + ext) whose own class was not in the package, in this process.
    private final Set<String> missingHere = ConcurrentHashMap.newKeySet();
    private final ConcurrentHashMap<String, Set<String>> unproven = new ConcurrentHashMap<>();
    // Not emptied by clear(), and one for all loaders (BaseLoader.renew): a packed package stays loaded in the process,
    // and a package under way in the loader before must be neither fetched nor started a second time beside it.
    private static final PackedLoaders<DexClassLoader> packed = new PackedLoaders<>();
    private static final ConcurrentHashMap<String, Object> locks = new ConcurrentHashMap<>();
    private volatile String recent;
    private volatile String main;

    // Packages this process has written a plugin_package line for. An aggregate configuration may name one for each source.
    private static final int DESCRIBED_MAX = 24;
    private static final Set<String> DESCRIBED = ConcurrentHashMap.newKeySet();
    // Packed packages whose stub had no loader of its classes after its start-up, and what became of a class made then.
    private static final Set<String> NO_INNER = ConcurrentHashMap.newKeySet();
    private static final Set<String> NO_INNER_LOGGED = ConcurrentHashMap.newKeySet();

    private static final String MISSING_SAVED = "plugin_missing_classes";
    private static final String MISSING_MESSAGE = "源插件初始化失败";
    private static MissingClasses missing;

    private static synchronized MissingClasses missing() {
        if (missing == null) missing = new MissingClasses(com.github.catvod.utils.Prefers.getString(MISSING_SAVED));
        return missing;
    }

    /**
     * Source classes whose creation ended the process. A packed plugin's classes are made by its native
     * library (BaseSpiderGuard's constructor calls DexNative.getSpider), which aborts the whole process
     * when it cannot make one: JNI "obj == null in call to CallObjectMethod", nothing Java can catch.
     * A Sony TV on 2026-11-29 died that way in 39 searches out of 39 in three hours, each search reaching
     * the same source again; seven devices since 2026-11-05 show the same abort. The class being created is
     * in the crash trail (csp_X.new); when the process ends in a native crash with one there, the next
     * launch leaves that class of that package out, for three days or until the package changes, and says
     * so. The plugin is not touched: its other sources load as before.
     * A class the launch after the crash does not come to stays a suspect until it is met (LethalSuspects).
     */
    private static final String LETHAL_SAVED = "plugin_lethal_classes";
    public static final String LETHAL_MESSAGE = "此片源上次加载时让应用退出，已暂时跳过";
    static final long LETHAL_KEEP_MS = 3L * 24 * 60 * 60 * 1000;
    private static final String SUSPECTS_SAVED = "plugin_lethal_suspects";
    private static MissingClasses lethal;
    private static LethalSuspects suspects;
    private static final Set<String> SKIPPED_LOGGED = ConcurrentHashMap.newKeySet();

    private static synchronized MissingClasses lethal() {
        if (lethal == null) lethal = MissingClasses.forEachPackage(com.github.catvod.utils.Prefers.getString(LETHAL_SAVED), LETHAL_KEEP_MS);
        return lethal;
    }

    /**
     * Classes a process was creating when a native crash ended it, those of the last process added to the
     * ones kept from earlier launches; each is bound to its package's content when met there again.
     */
    private static synchronized LethalSuspects suspects() {
        if (suspects == null) {
            LethalSuspects kept = new LethalSuspects(com.github.catvod.utils.Prefers.getString(SUSPECTS_SAVED), LETHAL_KEEP_MS);
            long now = System.currentTimeMillis();
            boolean changed = kept.expire(now);
            try {
                changed |= kept.add(com.fongmi.android.tv.diagnostics.PluginDeaths.creating(App.get()), now);
            } catch (Throwable ignored) {
                // Without the record nothing new is left out.
            }
            if (changed) com.github.catvod.utils.Prefers.put(SUSPECTS_SAVED, kept.save());
            suspects = kept;
        }
        return suspects;
    }

    /**
     * Once per launch, whether or not a source is made in it: a launch that loads nothing (loading paused)
     * or ends before it comes to the class would otherwise forget what the one before it found.
     */
    public static void rememberDeaths() {
        try {
            suspects();
        } catch (Throwable ignored) {
        }
    }

    /** What builds up to 3.8.1 named a package by, from its address: a suspect one of them left is still found. */
    private static String addressKey(String jaKey) {
        return jaKey.length() > 8 ? jaKey.substring(0, 8) : jaKey;
    }

    private boolean lethal(String jaKey, String api, String pack) {
        return suspects().refuses(api, pack, addressKey(jaKey), artifact(jaKey), lethal(), System.currentTimeMillis(),
                skipped -> com.github.catvod.utils.Prefers.put(LETHAL_SAVED, skipped), left -> com.github.catvod.utils.Prefers.put(SUSPECTS_SAVED, left));
    }

    /** Its creation ended the process last time, with this same package. */
    private static final class Lethal extends RuntimeException {
    }

    /** The source class itself is not in the package (not a class its start-up went looking for). */
    private static final class AbsentSpider extends RuntimeException {
        AbsentSpider(Throwable cause) { super(cause); }
    }

    /** Known from an earlier launch with this same package. */
    private static final class KnownAbsent extends RuntimeException {
    }

    private String artifact(String jaKey) {
        return hashes.computeIfAbsent(jaKey, key -> {
            File file = files.get(key);
            try {
                return file == null ? "" : JarArtifact.hash(file, "SHA-256");
            } catch (IOException e) {
                return "";
            }
        });
    }

    private boolean knownAbsent(String jaKey, String api) {
        MissingClasses kept = missing();
        return kept.tracks(api) && kept.known(api, artifact(jaKey), System.currentTimeMillis());
    }

    /**
     * Kept across launches only once the same package has given another source class: a packed plugin
     * whose unpacking failed this time has none of its classes, and must be asked again next launch.
     */
    private void absent(String jaKey, String api) {
        if (!proven.contains(jaKey)) {
            unproven.computeIfAbsent(jaKey, key -> ConcurrentHashMap.newKeySet()).add(api);
            return;
        }
        if (missing().remember(api, artifact(jaKey), System.currentTimeMillis())) com.github.catvod.utils.Prefers.put(MISSING_SAVED, missing().save());
    }

    private void present(String jaKey, String api) {
        boolean changed = missing().tracks(api) && missing().forget(api);
        if (proven.add(jaKey)) {
            Set<String> waiting = unproven.remove(jaKey);
            if (waiting != null) for (String name : waiting) changed |= missing().remember(name, artifact(jaKey), System.currentTimeMillis());
        }
        if (changed) com.github.catvod.utils.Prefers.put(MISSING_SAVED, missing().save());
    }

    public JarLoader() {
        loaders = new ConcurrentHashMap<>();
        methods = new ConcurrentHashMap<>();
        spiders = new ConcurrentHashMap<>();
        deterministicFailures = new ConcurrentHashMap<>();
    }

    public void clear() {
        spiders.values().forEach(Spider::destroy);
        loaders.clear();
        methods.clear();
        spiders.clear();
        deterministicFailures.clear();
        missingHere.clear();
        jarFailures.clear();
        files.clear();
        hashes.clear();
        proven.clear();
        unproven.clear();
        recent = null;
    }

    public void setRecent(String recent) {
        this.recent = recent;
    }

    /** The configuration's own package, said before it is loaded (for the log). */
    public void setMain(String key) {
        this.main = key;
    }

    private void load(String key, File file) {
        load(key, file, null);
    }

    /** sha: the file's SHA-256 when the caller already has it (JarArtifact, which verified the file). */
    private void load(String key, File file, String sha) {
        checkCancellation();
        if (!Path.exists(file) || !file.setReadOnly()) throw new IllegalStateException("源插件文件不可用");
        String path = file.getAbsolutePath();
        LOADED_FILES.add(path);
        // Before any of its code runs: the crash trail names the file by its content, and the file may be another one
        // by the next launch (refresh).
        if (sha == null) sha = hashOf(file);
        // A packed package this process has already loaded is not loaded a second time (PackedLoaders).
        if (!packed.isEmpty()) {
            PackedLoaders.Reuse<DexClassLoader> reuse = packed.find(path, sha);
            if (reuse != null) {
                useAgain(key, file, reuse);
                return;
            }
        }
        String cachePath = Path.jar().getAbsolutePath();
        String pack = PluginPackage.fingerprint(sha);
        long started = android.os.SystemClock.elapsedRealtime();
        DexClassLoader loader = new DexClassLoader(path, cachePath, cachePath, App.get().getClassLoader());
        boolean isPacked = isPacked(loader);
        long opened = android.os.SystemClock.elapsedRealtime();
        invokeInit(loader, pack);
        long ready = android.os.SystemClock.elapsedRealtime();
        PluginPackage.Inner inner = PluginPackage.inner(loader, DexClassLoader.class);
        describe(key, file, pack, isPacked, inner, opened - started, ready - opened);
        Log.d("PluginNotice", PluginNoticeCompatibility.install(inner.loader()).name());
        // Its native side has started, whatever becomes of this load: called off here it would be started twice.
        if (isPacked) packed.add(path, sha, loader);
        checkCancellation();
        invokeProxy(key, loader);
        checkCancellation();
        files.put(key, file);
        // Before the loader: whoever finds that names its package by this, and a search leaves out its known-missing classes.
        if (sha == null) hashes.remove(key);
        else hashes.put(key, sha);
        loaders.put(key, loader);
    }

    /** One line for each package file this process loads, whatever its address. */
    private void describe(String key, File file, String pack, boolean isPacked, PluginPackage.Inner inner, long open, long init) {
        if (isPacked && "null".equals(inner.state())) NO_INNER.add(pack);
        if (DESCRIBED.size() >= DESCRIBED_MAX || !DESCRIBED.add(pack)) return;
        String shell = isPacked ? PluginPackage.shell(file) : "none";
        com.fongmi.android.tv.diagnostics.DiagnosticLog.write(App.get(), "plugin_package",
                PluginPackage.line(pack, file.length(), shell, inner, key.equals(main), open, init));
    }

    /**
     * A class made from a stub that has no loader of its classes. What the logs have to answer before such a class may
     * be refused: whether making it always ends the process. When it does, this line is missing and crash_context has
     * csp_X.new with the package.
     */
    private static void madeWithoutInner(String api, String pack, boolean made) {
        if (!NO_INNER.contains(pack) || !NO_INNER_LOGGED.add(pack + made)) return;
        com.fongmi.android.tv.diagnostics.DiagnosticLog.write(App.get(), "plugin_null_loader", "sha=" + pack + " api=" + SiteApi.apiLabel(api) + " outcome=" + (made ? "made" : "failed"));
    }

    /** The loader this process made for the package before: no second Init, notice hook or native start-up. */
    private void useAgain(String key, File file, PackedLoaders.Reuse<DexClassLoader> reuse) {
        invokeProxy(key, reuse.loader);
        checkCancellation();
        files.put(key, file);
        // The content this process really uses: missing and lethal classes are told against it.
        hashes.put(key, reuse.hash);
        loaders.put(key, reuse.loader);
        com.fongmi.android.tv.diagnostics.DiagnosticLog.write(App.get(), "plugin_reuse", "outcome=" + (reuse.same ? "same" : "kept") + " sha=" + PluginPackage.fingerprint(reuse.hash));
    }

    /** The stub of a packed plugin: its source classes are made by a native library (BaseSpiderGuard → DexNative). */
    private static boolean isPacked(DexClassLoader loader) {
        try {
            loader.loadClass("com.github.catvod.spider.DexNative");
            return true;
        } catch (Throwable notPacked) {
            return false;
        }
    }

    private static String hashOf(File file) {
        try {
            return JarArtifact.hash(file, "SHA-256");
        } catch (IOException e) {
            return null;
        }
    }

    private void invokeInit(DexClassLoader loader, String pack) {
        final Method method;
        try {
            Class<?> clz = loader.loadClass("com.github.catvod.spider.Init");
            method = clz.getMethod("init", Context.class);
        } catch (ClassNotFoundException | NoSuchMethodException optional) {
            return;
        }
        // In the crash trail: a packed plugin's own native start-up killed the process here with nothing
        // on record (calls=0, two Android 15 phones).
        long trail = com.fongmi.android.tv.diagnostics.CrashTrail.begin(com.fongmi.android.tv.diagnostics.CrashTrail.ENTRY, pack);
        try {
            method.invoke(null, App.get());
        } catch (Throwable e) {
            preserveCancellation(e);
            throw new IllegalStateException("源插件入口初始化失败", e);
        } finally {
            com.fongmi.android.tv.diagnostics.CrashTrail.end(trail);
        }
    }

    private void invokeProxy(String key, DexClassLoader loader) {
        try {
            Class<?> clz = loader.loadClass("com.github.catvod.spider.Proxy");
            Method method = clz.getMethod("proxy", Map.class);
            methods.put(key, method);
        } catch (Throwable e) {
            preserveCancellation(e);
            e.printStackTrace();
        }
    }

    public void parseJar(String key, String jar) {
        parseJar(key, jar, false);
    }

    /**
     * preferCached: a start from the saved configuration. Without a declared checksum the package was
     * downloaded again (or its checksum address asked) before every start, 7-10s on a TV with a slow
     * line although the configuration itself came from its saved copy (Xiaomi TV, 2026-11-23). Such a
     * start now loads the copy an online load verified within the last day and refreshes it afterwards
     * for the next start. A declared checksum already loads a matching copy without the network.
     */
    public void parseJar(String key, String jar, boolean preferCached) {
        checkCancellation();
        if (loaders.containsKey(key)) return;
        if (jar.startsWith("assets")) jar = UrlUtil.convert(jar);
        Object lock = locks.computeIfAbsent(key, k -> new Object());
        synchronized (lock) {
            checkCancellation();
            if (loaders.containsKey(key)) return;
            String[] texts = jar.split(";md5;");
            String declared = texts.length > 1 ? texts[1].trim() : "";
            jar = texts[0];
            if (jar.startsWith("http")) {
                long now = android.os.SystemClock.elapsedRealtime();
                // Inside the lock: the sources waiting behind a failed download take its answer.
                RuntimeException recent = jarFailures.recent(key, now);
                if (recent != null) throw new RecentJarFailure(recent);
                try {
                    loadOnline(key, jar, declared, preferCached);
                } catch (IllegalStateException e) {
                    if (downloadFailed(e)) logAnswered(jarFailures.failed(key, now, e), "failed");
                    throw e;
                }
                logAnswered(jarFailures.loaded(key), "loaded");
            } else if (jar.startsWith("file")) {
                load(key, Path.local(jar));
            }
        }
    }

    private void loadOnline(String key, String jar, String declared, boolean preferCached) {
        if (preferCached && (declared.isEmpty() || declared.startsWith("http"))) {
            File target = Path.jar(jar);
            String sha = JarArtifact.cachedHash(target, key, System.currentTimeMillis());
            if (sha != null) {
                load(key, target, sha);
                refreshLater(key, jar, declared);
                return;
            }
        }
        fetch(key, jar, checksum(declared), (file, sha) -> load(key, file, sha));
    }

    /** The package could not be fetched (not cancelled, not a bad file): its sources take this answer for a while. */
    private static boolean downloadFailed(IllegalStateException e) {
        if (!(e.getCause() instanceof IOException io) || "Canceled".equals(io.getMessage())) return false;
        if (!"源插件下载失败".equals(e.getMessage()) && !"源插件校验信息获取失败".equals(e.getMessage())) return false;
        preserveCancellation(e);
        return !Thread.currentThread().isInterrupted();
    }

    /** One line for the calls a failed download answered without asking (their own plugin_load_failed is left out). */
    private static void logAnswered(int answered, String outcome) {
        if (answered > 0) com.fongmi.android.tv.diagnostics.DiagnosticLog.write(App.get(), "plugin_jar_retry", "answered=" + answered + " outcome=" + outcome);
    }

    /** A source of a package whose download failed under a minute ago: the same failure, without asking again. */
    static final class RecentJarFailure extends IllegalStateException {
        RecentJarFailure(RuntimeException failure) {
            super(failure.getMessage(), failure.getCause());
        }
    }

    /** A checksum given as an address is read from it. */
    private static String checksum(String declared) {
        if (!declared.startsWith("http")) return declared;
        try {
            String md5 = OkHttp.verifiedString(declared).trim();
            if (!md5.matches("(?i)[a-f0-9]{32}")) throw new IOException("Invalid plugin checksum");
            return md5;
        } catch (IOException error) { throw new IllegalStateException("源插件校验信息获取失败", error); }
    }

    /** An online download wins, then the verified copy. */
    private void fetch(String key, String address, String md5, JarArtifact.Loader loader) {
        try {
            JarArtifact.load(Path.jar(address), key, md5, System.currentTimeMillis(), destination -> {
                try { Download.create(address, destination).verifiedTransport().timeout(15_000).maxBytes(32 * 1024 * 1024).get(); }
                catch (RuntimeException e) {
                    preserveCancellation(e);
                    checkCancellation();
                    if (e.getCause() instanceof IOException io) throw io;
                    throw e;
                }
            }, loader);
        } catch (IOException e) { throw new IllegalStateException("源插件下载失败", e); }
    }

    private static final long REFRESH_DELAY_MS = 10_000;

    /** After a start from the cached copy: fetch the package once, off the start-up path. */
    private void refreshLater(String key, String address, String declared) {
        try {
            com.fongmi.android.tv.utils.Task.scheduler().schedule(
                    () -> com.fongmi.android.tv.utils.Task.execute(() -> refresh(key, address, declared)),
                    REFRESH_DELAY_MS, TimeUnit.MILLISECONDS);
        } catch (RejectedExecutionException ignored) {
            // The copy in use stays; the next start asks again.
        }
    }

    /**
     * Same package: its day starts again. Another package: saved over the copy and used from the next
     * start (this process keeps the one it loaded; the file is replaced by rename). No answer: kept.
     */
    private void refresh(String key, String address, String declared) {
        File file = files.get(key);
        String before = hashes.get(key);
        // Another configuration since: its own load owns the package.
        if (file == null || before == null || !loaders.containsKey(key)) return;
        long started = android.os.SystemClock.elapsedRealtime();
        String outcome;
        String[] now = {null};
        try {
            synchronized (locks.computeIfAbsent(key, k -> new Object())) {
                fetch(key, address, checksum(declared), (fetched, sha) -> now[0] = sha);
            }
            outcome = before.equals(now[0]) ? "same" : "changed";
        } catch (Throwable e) {
            Throwable cause = e.getCause() == null ? e : e.getCause();
            outcome = "kept:" + cause.getClass().getSimpleName();
        }
        com.fongmi.android.tv.diagnostics.DiagnosticLog.write(App.get(), "plugin_refresh",
                "ms=" + (android.os.SystemClock.elapsedRealtime() - started) + " outcome=" + outcome);
    }

    /**
     * The SHA-256 of the package this process uses for the address, null when it has none: a packed one stays loaded
     * when the file at the address becomes another (PackedLoaders).
     */
    public String loadedHash(String jar) {
        return hashes.get(Crypto.md5(jar));
    }

    public DexClassLoader dex(String jar) {
        try {
            String jaKey = Crypto.md5(jar);
            parseJar(jaKey, jar);
            return loaders.get(jaKey);
        } catch (Throwable e) {
            preserveCancellation(e);
            e.printStackTrace();
            return null;
        }
    }

    int started() {
        return spiders.size();
    }

    /** An already initialized spider, without loading or waiting; null otherwise. */
    public Spider cachedSpider(String key, String api, String ext, String jar) {
        String jaKey = Crypto.md5(jar);
        return spiders.get(jaKey + key + Crypto.md5(api + "\0" + ext));
    }

    /**
     * The source class is known not to be in its package: found missing in this process, or remembered
     * from an earlier launch with this same package (only once the package's hash is at hand; nothing
     * is read here). A search leaves such a source out instead of failing it again.
     */
    public boolean knownMissing(String key, String api, String ext, String jar) {
        String jaKey = Crypto.md5(jar);
        if (missingHere.contains(jaKey + key + Crypto.md5(api + "\0" + ext))) return true;
        String artifact = hashes.get(jaKey);
        MissingClasses kept = missing();
        return artifact != null && !artifact.isEmpty() && kept.tracks(api) && kept.known(api, artifact, System.currentTimeMillis());
    }

    /**
     * The source class ended the process when it was made last time, with this same package, so getSpider
     * would refuse it: refused in this process already, or remembered (only once the package's hash is at
     * hand). Read only: no plugin call, and the suspects are left as they are.
     */
    public boolean knownLethal(String key, String api, String ext, String jar) {
        String jaKey = Crypto.md5(jar);
        if (LETHAL_MESSAGE.equals(deterministicFailures.get(jaKey + key + Crypto.md5(api + "\0" + ext)))) return true;
        String artifact = hashes.get(jaKey);
        return artifact != null && !artifact.isEmpty() && lethal().known(api, artifact, System.currentTimeMillis());
    }

    public Spider getSpider(String key, String api, String ext, String jar) {
        checkCancellation();
        String jaKey = Crypto.md5(jar);
        String spKey = jaKey + key + Crypto.md5(api + "\0" + ext);
        String cachedFailure = deterministicFailures.get(spKey);
        if (cachedFailure != null) throw new IllegalStateException(cachedFailure);
        return spiders.computeIfAbsent(spKey, k -> {
            Spider spider = null;
            try {
                parseJar(jaKey, jar);
                // The name first: clear() empties the loaders before the names.
                String pack = PluginPackage.fingerprint(hashes.get(jaKey));
                DexClassLoader loader = loaders.get(jaKey);
                if (loader == null) throw new IllegalStateException("源插件文件未加载");
                if (knownAbsent(jaKey, api)) throw new KnownAbsent();
                Class<?> type;
                try {
                    type = loader.loadClass("com.github.catvod.spider." + api.split("csp_")[1]);
                } catch (ClassNotFoundException absent) {
                    throw new AbsentSpider(absent);
                }
                present(jaKey, api);
                if (lethal(jaKey, api, pack)) throw new Lethal();
                // In the crash trail: a packed plugin makes the class in its native library, which can end the process.
                long making = com.fongmi.android.tv.diagnostics.CrashTrail.begin(SiteApi.apiLabel(api) + com.fongmi.android.tv.diagnostics.CrashTrail.CREATING, pack);
                try {
                    spider = (Spider) type.newInstance();
                } finally {
                    com.fongmi.android.tv.diagnostics.CrashTrail.end(making);
                    madeWithoutInner(api, pack, spider != null);
                }
                spider.siteKey = key;
                Context context = App.get();
                if (PythonPluginCompatibility.requiresRuntime(spider)) {
                    PythonRuntime.prepare();
                    context = PythonPluginCompatibility.hostContext(context);
                } else if (PythonPluginCompatibility.isJavaAiDj(spider)) {
                    context = PythonPluginCompatibility.hostContext(context);
                }
                checkCancellation();
                long trail = com.fongmi.android.tv.diagnostics.CrashTrail.begin(SiteApi.apiLabel(api) + ".init", pack);
                try {
                    spider.init(context, ext);
                } finally {
                    com.fongmi.android.tv.diagnostics.CrashTrail.end(trail);
                }
                checkCancellation();
                return spider;
            } catch (Throwable e) {
                if (e instanceof KnownAbsent) {
                    // Said in the log the first time this package was tried; not again at every launch.
                    deterministicFailures.putIfAbsent(spKey, MISSING_MESSAGE);
                    missingHere.add(spKey);
                    throw new IllegalStateException(MISSING_MESSAGE);
                }
                if (e instanceof Lethal) {
                    deterministicFailures.putIfAbsent(spKey, LETHAL_MESSAGE);
                    // A search leaves it out from here on, as it does a class that is not there.
                    missingHere.add(spKey);
                    if (SKIPPED_LOGGED.add(api)) com.fongmi.android.tv.diagnostics.DiagnosticLog.write(App.get(), "plugin_skipped", "api=" + SiteApi.apiLabel(api) + " why=ended_process");
                    throw new IllegalStateException(LETHAL_MESSAGE);
                }
                if (e instanceof AbsentSpider) { absent(jaKey, api); missingHere.add(spKey); }
                if (spider != null) releaseFailed(spider);
                String detail = String.valueOf(e);
                Throwable cause = e;
                for (int i = 0; i < 8 && cause.getCause() != null; i++) {
                    cause = cause.getCause(); detail += " " + cause;
                }
                preserveCancellation(e);
                String message = detail.contains("EM_AARCH64") || detail.contains("EM_ARM") || detail.contains("UnsatisfiedLinkError")
                        ? "源插件原生库与当前设备架构不兼容" : "源插件初始化失败";
                RuntimeException failure = new IllegalStateException(message, e);
                // Missing classes are deterministic for this exact artifact/API.
                // Cache only that case; transient download/init/network failures
                // remain retryable on a later search.
                if (hasMissingClass(e)) deterministicFailures.putIfAbsent(spKey, message);
                // A package that failed under a minute ago: plugin_jar_retry counts these when it is asked again.
                if (!(e instanceof RecentJarFailure)) com.fongmi.android.tv.diagnostics.DiagnosticLog.write(App.get(), "plugin_load_failed", message + " " + cause.getClass().getSimpleName() + " api=" + SiteApi.apiLabel(api));
                throw failure;
            }
        });
    }

    private static boolean hasMissingClass(Throwable error) {
        Throwable cause = error;
        for (int depth = 0; cause != null && depth < 10; depth++, cause = cause.getCause()) {
            if (cause instanceof ClassNotFoundException || cause instanceof NoClassDefFoundError) return true;
        }
        return false;
    }

    private static void checkCancellation() {
        if (Thread.currentThread().isInterrupted()) throw new CancellationException("Plugin load cancelled");
    }

    private static void preserveCancellation(Throwable error) {
        Throwable cause = error;
        for (int i = 0; cause != null && i < 9; i++, cause = cause.getCause()) {
            // Download.checkCanceled consumes the flag and throws an empty InterruptedIOException.
            // A timed-out socket/call also uses InterruptedIOException and must not become cancellation.
            boolean downloadCancelled = cause instanceof java.io.InterruptedIOException
                    && !(cause instanceof java.net.SocketTimeoutException)
                    && (cause.getMessage() == null || cause.getMessage().isEmpty());
            if (cause instanceof InterruptedException || cause instanceof CancellationException || downloadCancelled) {
                Thread.currentThread().interrupt();
                return;
            }
        }
    }

    private static void releaseFailed(Spider spider) {
        try {
            FAILED_CLEANUP.execute(() -> { try { spider.destroy(); } catch (Throwable ignored) { } });
        } catch (RejectedExecutionException ignored) {
            // Cleanup is best effort and bounded even if multiple plugins ignore destruction.
            com.fongmi.android.tv.diagnostics.DiagnosticLog.write(App.get(), "plugin_cleanup_busy", "失败插件清理线程繁忙");
        }
    }

    private DexClassLoader requireRecentLoader() {
        DexClassLoader loader = loaders.get(recent);
        if (loader == null) throw new IllegalStateException("No jar loaded for recent key: " + recent);
        return loader;
    }

    public JSONObject jsonExt(String key, LinkedHashMap<String, String> jxs, String url) throws Throwable {
        Class<?> clz = requireRecentLoader().loadClass("com.github.catvod.parser.Json" + key);
        Method method = clz.getMethod("parse", LinkedHashMap.class, String.class);
        return (JSONObject) method.invoke(null, jxs, url);
    }

    public JSONObject jsonExtMix(String flag, String key, String name, LinkedHashMap<String, HashMap<String, String>> jxs, String url) throws Throwable {
        Class<?> clz = requireRecentLoader().loadClass("com.github.catvod.parser.Mix" + key);
        Method method = clz.getMethod("parse", LinkedHashMap.class, String.class, String.class, String.class);
        return (JSONObject) method.invoke(null, jxs, name, flag, url);
    }

    public Object[] proxy(Map<String, String> params) throws Exception {
        Method method = recent != null ? methods.get(recent) : null;
        Object[] result = proxyInvoke(method, params);
        if (result != null) return result;
        return tryOthers(params);
    }

    private Object[] tryOthers(Map<String, String> p) {
        return methods.entrySet().stream().filter(e -> !e.getKey().equals(recent)).map(e -> proxyInvoke(e.getValue(), p)).filter(Objects::nonNull).findFirst().orElse(null);
    }

    private Object[] proxyInvoke(Method method, Map<String, String> params) {
        try {
            return method == null ? null : (Object[]) method.invoke(null, params);
        } catch (Throwable e) {
            e.printStackTrace();
            return null;
        }
    }
}
