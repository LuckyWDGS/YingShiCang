package com.fongmi.android.tv.diagnostics;

import java.util.Set;
import java.util.regex.Pattern;

/** The names MPV's threads go by. Those that have come to Java are renamed by ART, as any thread it was not told a name of. */
public final class MpvThreads {

    private static final Set<String> NAMES = Set.of("core", "vo", "ao", "ao/audiotrack", "opener", "demux", "curl", "worker");
    private static final Pattern RENAMED = Pattern.compile("Thread-\\d+");

    private MpvThreads() {
    }

    /** Whether a thread may be MPV's. A plugin's own can be called Thread-n as well. */
    static boolean isMpvs(String name) {
        return isNamed(name) || isRenamed(name);
    }

    public static boolean isNamed(String name) {
        return NAMES.contains(name);
    }

    public static boolean isRenamed(String name) {
        return RENAMED.matcher(name).matches();
    }
}
