package com.fongmi.android.tv.diagnostics;

import java.util.LinkedHashSet;
import java.util.Set;

/**
 * Shorter playback lines (user 2026-12-17: 日志信息密度). The player's frame, load and bandwidth lines were a third to
 * three quarters of an uploaded log: about 790 bytes each, written every few seconds, most of it the same in every
 * line of one playback (decoder, format, display) or at its default (no drops, no retry, no error). They keep what
 * changes; what a line leaves out reads as follows:
 * <ul>
 *     <li>playback_video_frames: decoder, mime, codecs, fps, width, height and displayHz are those of the playback's
 *     last playback_video_format / playback_video_decoder line; frameRateEligible=false is renderedPerSec=-1.</li>
 *     <li>every compacted line: a counter not written is 0, a flag not written is false (playWhenReady: true; speed:
 *     1.0), httpStatus -1, errorType none, trackType -1, periodSeq unknown, averageOffsetUs unknown; eventMs (the
 *     player's clock) is left out, the line's own time stands.</li>
 * </ul>
 * A key=value that repeats in a line is written once.
 */
public final class LogCompactor {

    /** The same for a whole playback: written on the format, decoder, first-frame and disabled lines only. */
    private static final Set<String> SESSION_KEYS = Set.of("decoder", "mime", "codecs", "fps", "width", "height", "displayHz", "frameRateEligible");
    /** Left out at these values (key=value as written). */
    private static final Set<String> DEFAULTS = Set.of(
            "dropped=0", "skipped=0", "maxConsecutiveDropped=0", "droppedDelta=0", "skippedDelta=0",
            "reportedDropped=0", "droppedElapsedMs=0", "offsetFrames=0", "processingFramesDelta=0", "processingOffsetDeltaUs=0",
            "retryCount=0", "suppressed=0",
            "awaitingVideoFrame=false", "bufferedBaseline=false", "frameBaseline=false", "frameCounterReset=false", "wasCanceled=false",
            "playWhenReady=true", "speed=1.0", "averageOffsetUs=unknown", "httpStatus=-1", "errorType=none", "trackType=-1",
            "periodSeq=unknown");

    private LogCompactor() {
    }

    public static boolean applies(String event) {
        return event != null && (event.startsWith("playback_video_") || event.startsWith("playback_load_") || event.equals("playback_bandwidth"));
    }

    public static String compact(String event, String detail) {
        if (!applies(event) || detail == null || detail.isEmpty()) return detail;
        boolean frames = event.equals("playback_video_frames");
        Set<String> kept = new LinkedHashSet<>();
        for (String token : detail.split(" ")) {
            if (token.isEmpty() || DEFAULTS.contains(token)) continue;
            int equals = token.indexOf('=');
            String key = equals < 0 ? token : token.substring(0, equals);
            if (key.equals("eventMs")) continue;
            if (frames && SESSION_KEYS.contains(key)) continue;
            kept.add(token);
        }
        return String.join(" ", kept);
    }
}
