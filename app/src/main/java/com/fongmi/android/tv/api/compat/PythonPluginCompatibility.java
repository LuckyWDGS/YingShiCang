package com.fongmi.android.tv.api.compat;

import android.content.Context;
import android.content.ContextWrapper;

import com.github.catvod.crawler.Spider;

import java.lang.reflect.Field;
import java.lang.reflect.Modifier;
import java.util.IdentityHashMap;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.Callable;
import java.util.concurrent.locks.ReentrantLock;

/** Identifies the audited Java-to-Python bridge, including its guarded delegate. */
public final class PythonPluginCompatibility {
    private static final String TRANSPARENT_GUARD = "com.github.catvod.spider.BaseSpiderGuard";
    private static final String AI_DJ = "com.github.catvod.spider.AiDj";
    private static final ReentrantLock RUNTIME_GATE = new ReentrantLock(true);
    private PythonPluginCompatibility() {}

    /**
     * Chaquopy exposes one interpreter to the process.  Keep every audited
     * bridge operation on one monitor, including compatibility helpers that
     * run outside SiteApi's normal crawler call path.
     */
    public static <T> T withRuntimeGate(Callable<T> operation) throws Exception {
        RUNTIME_GATE.lockInterruptibly();
        try { return operation.call(); }
        finally { RUNTIME_GATE.unlock(); }
    }

    /** Same gate with a source-search deadline and cancellation checks. */
    public static <T> T withRuntimeGate(com.fongmi.android.tv.api.SearchRequestScope scope,
                                        Callable<T> operation) throws Exception {
        boolean acquired = false;
        try {
            while (!acquired) {
                scope.checkCancellation();
                acquired = RUNTIME_GATE.tryLock(Math.min(50, scope.remainingMillis()), TimeUnit.MILLISECONDS);
            }
            scope.checkCancellation();
            return operation.call();
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            java.io.InterruptedIOException cancelled = new java.io.InterruptedIOException("Search cancelled");
            cancelled.initCause(interrupted);
            throw cancelled;
        } finally {
            if (acquired) RUNTIME_GATE.unlock();
        }
    }

    /** The audited bridge accepts the original runtime host name before locating its App class. */
    public static Context hostContext(Context context) {
        return new ContextWrapper(context) {
            @Override public String getPackageName() { return "com.fongmi.android.tv"; }
        };
    }

    private enum Kind { OTHER, BRIDGE, JAVA }

    public static boolean requiresRuntime(Spider spider) {
        return kind(spider) == Kind.BRIDGE;
    }

    /**
     * The 短剧漫剧 plugin as its provider has written it since, without Python, bare or behind its guards. Taken for the
     * bridge of old by its name, it had Python started for it (0.3 to 0.5 s on LDPlayer, 2026-12-28) and shared the one
     * lock: a detail waited for its searches of 1.5 to 1.9 s, and for those of every Python source.
     */
    public static boolean isJavaAiDj(Spider spider) {
        return kind(spider) == Kind.JAVA;
    }

    private static Kind kind(Spider spider) {
        if (spider == null) return Kind.OTHER;
        IdentityHashMap<Spider, Boolean> seen = new IdentityHashMap<>();
        for (int depth = 0; spider != null && depth < 8; depth++) {
            if (seen.put(spider, Boolean.TRUE) != null) return Kind.OTHER;
            try {
                String declaring = spider.getClass().getMethod("init", Context.class, String.class)
                        .getDeclaringClass().getName();
                if (AI_DJ.equals(declaring)) return isJava(spider.getClass()) ? Kind.JAVA : Kind.BRIDGE;
                if ("com.github.catvod.spider.merge.oE".equals(declaring)
                        || AI_DJ.equals(spider.getClass().getName())
                        && AiDramaFilterCompatibility.isBridge(spider.getClass(), declaring)) return Kind.BRIDGE;
                if (!TRANSPARENT_GUARD.equals(declaring)) return Kind.OTHER;
                spider = delegate(spider);
            } catch (Throwable error) {
                // Unrelated plugins must keep their existing initialization path.
                return Kind.OTHER;
            }
        }
        return Kind.OTHER;
    }

    /**
     * Nothing between it and Spider, and what it keeps are Java's own types: there is no place for an interpreter. In
     * doubt it is the bridge.
     */
    private static boolean isJava(Class<?> type) {
        if (!AI_DJ.equals(type.getName()) || type.getSuperclass() != Spider.class) return false;
        try {
            Field[] fields = type.getDeclaredFields();
            for (Field field : fields) {
                Class<?> kept = field.getType();
                while (kept.isArray()) kept = kept.getComponentType();
                if (kept == Object.class || !kept.isPrimitive() && !kept.getName().startsWith("java.")) return false;
            }
            return fields.length > 0;
        } catch (LinkageError unknown) {
            return false;
        }
    }

    private static Spider delegate(Spider wrapper) throws IllegalAccessException {
        Field delegate = null;
        for (Class<?> type = wrapper.getClass(); type != null && type != Spider.class; type = type.getSuperclass()) {
            for (Field field : type.getDeclaredFields()) {
                if (Modifier.isStatic(field.getModifiers()) || !Spider.class.isAssignableFrom(field.getType())) continue;
                if (delegate != null) return null;
                delegate = field;
            }
        }
        if (delegate == null) return null;
        delegate.setAccessible(true);
        return (Spider) delegate.get(wrapper);
    }
}
