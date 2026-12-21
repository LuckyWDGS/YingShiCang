package com.fongmi.android.tv.player.exo;

import androidx.annotation.Nullable;

import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/**
 * A Media3 module this package does not carry. DefaultMediaSourceFactory loads the factory of a stream type (DASH,
 * HLS, RTSP, SmoothStreaming) by reflection and throws IllegalStateException(ClassNotFoundException) when the class is
 * not there; that came out of setMediaItem on the main thread and ended the app (a Samsung phone, 3.7.5: four times on
 * rtsp:// live channels, 2026-12-19). The stream now fails as a playback error instead (UnplayableMediaSource).
 */
final class MissingMediaModule {

    private static final Set<String> logged = ConcurrentHashMap.newKeySet();

    private MissingMediaModule() {
    }

    /** The missing module's short name (rtsp, dash, hls, smoothstreaming, or the class), or null for another failure. */
    @Nullable
    static String of(IllegalStateException error) {
        if (!(error.getCause() instanceof ClassNotFoundException missing)) return null;
        String name = missing.getMessage() == null ? "" : missing.getMessage().trim();
        if (!name.startsWith("androidx.media3.")) return null;
        if (name.contains(".rtsp.")) return "rtsp";
        if (name.contains(".dash.")) return "dash";
        if (name.contains(".hls.")) return "hls";
        if (name.contains(".smoothstreaming.")) return "smoothstreaming";
        int dot = name.lastIndexOf('.');
        return name.substring(dot + 1).replaceAll("[^A-Za-z0-9_$]", "");
    }

    /** True the first time a module is met in this process: the log names it once. */
    static boolean first(String module) {
        return logged.add(module);
    }
}
