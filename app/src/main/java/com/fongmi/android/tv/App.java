package com.fongmi.android.tv;

import android.app.Activity;
import android.app.Application;
import android.content.Context;
import android.content.pm.PackageManager;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.core.os.HandlerCompat;

import com.fongmi.android.tv.utils.Notify;
import com.fongmi.android.tv.diagnostics.DiagnosticLog;
import com.fongmi.android.tv.diagnostics.MemorySignal;
import com.fongmi.android.tv.diagnostics.StartupGuard;
import com.fongmi.android.tv.diagnostics.PluginCrashGuard;
import com.fongmi.android.tv.maintenance.CacheJanitor;
import com.fongmi.android.tv.maintenance.AutoLogUpload;
import com.fongmi.hook.Hook;
import com.github.catvod.Init;
import com.google.gson.Gson;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;

public class App extends Application implements Application.ActivityLifecycleCallbacks {

    private static volatile App instance;

    private final List<Consumer<Activity>> waiting = new ArrayList<>();
    private final Handler handler;
    private final Gson gson;
    private final long time;

    private Activity activity;
    private int started;
    private Hook hook;

    public App() {
        instance = this;
        gson = new Gson();
        time = System.currentTimeMillis();
        handler = HandlerCompat.createAsync(Looper.getMainLooper());
    }

    public static App get() {
        return instance;
    }

    public static Gson gson() {
        return get().gson;
    }

    public static long time() {
        return get().time;
    }

    public static Activity activity() {
        return get().activity;
    }

    /** With the app's page in front: now, or as soon as there is one (the app is behind another, a page is still opening). Main thread. */
    public static void whenInFront(Consumer<Activity> action) {
        Activity front = activity();
        // One that closes is still the page in front until it is paused.
        if (front != null && !front.isFinishing()) action.accept(front);
        else get().waiting.add(action);
    }

    public static void post(Runnable runnable) {
        get().handler.post(runnable);
    }

    public static void post(Runnable runnable, long delayMillis) {
        get().handler.removeCallbacks(runnable);
        if (delayMillis >= 0) get().handler.postDelayed(runnable, delayMillis);
    }

    public static void removeCallbacks(Runnable runnable) {
        get().handler.removeCallbacks(runnable);
    }

    public static void removeCallbacks(Runnable... runnable) {
        for (Runnable r : runnable) get().handler.removeCallbacks(r);
    }

    public void setHook(Hook hook) {
        this.hook = hook;
    }

    @Override
    protected void attachBaseContext(Context base) {
        super.attachBaseContext(base);
        Init.set(base);
    }

    @Override
    public void onCreate() {
        super.onCreate();
        DiagnosticLog.install(this);
        StartupGuard.install(new java.io.File(getFilesDir(), "startup-guard"));
        PluginCrashGuard.install(this);
        // Off the main thread: it asks the system how the last process ended. The main process only: preferences are its own.
        if (StartupGuard.mainProcess()) new Thread(com.fongmi.android.tv.api.loader.JarLoader::rememberDeaths, "plugin-deaths").start();
        DiagnosticLog.write(this, "app_start", BuildConfig.VERSION_NAME + "/" + BuildConfig.FLAVOR);
        if (DiagnosticLog.crashMarker() != null) AutoLogUpload.schedule(this);
        CacheJanitor.schedule(this);
        Notify.createChannel();
        registerActivityLifecycleCallbacks(this);
    }

    @Override
    public void onTrimMemory(int level) {
        super.onTrimMemory(level);
        MemorySignal.trim(this, level);
    }

    @Override
    public void onLowMemory() {
        super.onLowMemory();
        MemorySignal.low(this);
    }

    @Override
    public PackageManager getPackageManager() {
        return hook != null ? hook : getBaseContext().getPackageManager();
    }

    @Override
    public String getPackageName() {
        return hook != null ? hook.getPackageName() : getBaseContext().getPackageName();
    }

    @Override
    public void onActivityResumed(@NonNull Activity activity) {
        if (activity != activity()) this.activity = activity;
        com.fongmi.android.tv.diagnostics.CrashTrail.screen(activity.getClass().getSimpleName());
        if (waiting.isEmpty()) return;
        List<Consumer<Activity>> due = new ArrayList<>(waiting);
        waiting.clear();
        // After this page's own onResume; one that is covered again by then leaves them for the next.
        post(() -> due.forEach(App::whenInFront));
    }

    @Override
    public void onActivityPaused(@NonNull Activity activity) {
        if (activity == activity()) this.activity = null;
    }

    @Override
    public void onActivityCreated(@NonNull Activity activity, @Nullable Bundle savedInstanceState) {
    }

    @Override
    public void onActivityDestroyed(@NonNull Activity activity) {
    }

    @Override
    public void onActivitySaveInstanceState(@NonNull Activity activity, @NonNull Bundle outState) {
    }

    @Override
    public void onActivityStarted(@NonNull Activity activity) {
        started++;
    }

    @Override
    public void onActivityStopped(@NonNull Activity activity) {
        // No screen left in front: whatever ends the process now is not a start-up crash.
        if (--started > 0) return;
        StartupGuard.background();
        com.fongmi.android.tv.diagnostics.CrashTrail.away();
    }
}
