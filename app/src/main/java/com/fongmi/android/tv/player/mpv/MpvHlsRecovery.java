package com.fongmi.android.tv.player.mpv;

import androidx.media3.common.MimeTypes;

import com.fongmi.android.tv.player.engine.HlsFormatPolicy;

/**
 * A generic I/O failure is not evidence that a media URL contains an HLS manifest. FFmpeg saying so is: probing a
 * file that starts as an HLS playlist, it refuses to take it as HLS when neither the address ends in .m3u8 nor the
 * server calls it one, and logs the line below (hls_probe). MPV then fails on a line Exo plays, and nothing in the
 * address or the declared format told the app to try again (LDPlayer 2026-11-24, three failures on one line). The
 * engine feeds this MPV's log; a file refused this way is opened once more as HLS.
 */
final class MpvHlsRecovery {

    static final int MPV_LOG_LEVEL_ERROR = 20;
    static final String PROBE_REFUSAL = "Not detecting m3u8/hls with non standard extension";

    private boolean attempted;
    private volatile boolean refused;

    void reset() {
        attempted = false;
        refused = false;
    }

    /** MPV's log thread. Returns true for FFmpeg's refusal of an HLS playlist. */
    boolean onLog(int level, String text) {
        if (text == null || level > MPV_LOG_LEVEL_ERROR || !text.contains(PROBE_REFUSAL)) return false;
        refused = true;
        return true;
    }

    /** True when FFmpeg found an HLS playlist in the current file and would not open it as one. */
    boolean refused() {
        return refused;
    }

    boolean allow(String format, String url) {
        // MediaItem normalizes this MIME case-insensitively already. Repeating the
        // same HLS load cannot repair a transport/authentication failure.
        if (attempted || MimeTypes.APPLICATION_M3U8.equalsIgnoreCase(format)) return false;
        if (!refused && !HlsFormatPolicy.hasHlsEvidence(format, url)) return false;
        attempted = true;
        return true;
    }
}
