package com.fongmi.android.tv.diagnostics;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

public class LogCompactorTest {

    private static final String FRAMES = "eventMs=186745827 periodSeq=0 decoder=c2.mtk.avc.decoder mime=video/avc codecs=avc1.640033 fps=24.00011 "
            + "width=3840 height=2160 rendered=282 dropped=0 skipped=0 maxConsecutiveDropped=0 state=3 positionMs=11630 isPlaying=true "
            + "awaitingVideoFrame=false isLoading=true playWhenReady=true bufferedMs=49995 bufferedDeltaMs=31870 bufferedBaseline=false "
            + "speed=1.0 displayHz=60.00 fpsStatus=source_supported reportedDropped=0 droppedElapsedMs=0 offsetFrames=0 averageOffsetUs=unknown "
            + "trigger=state state=3 frameBaseline=false frameCounterReset=false frameRateEligible=true frameElapsedMs=11681 renderedDelta=281 "
            + "renderedPerSec=24 droppedDelta=0 skippedDelta=0 maxConsecutiveDropped=0 processingFramesDelta=281 processingOffsetDeltaUs=12684693";

    @Test
    public void aFrameLineKeepsWhatChanges() {
        assertEquals("periodSeq=0 rendered=282 state=3 positionMs=11630 isPlaying=true isLoading=true bufferedMs=49995 bufferedDeltaMs=31870 "
                        + "fpsStatus=source_supported trigger=state frameElapsedMs=11681 renderedDelta=281 renderedPerSec=24 "
                        + "processingFramesDelta=281 processingOffsetDeltaUs=12684693",
                LogCompactor.compact("playback_video_frames", FRAMES));
        assertTrue(LogCompactor.compact("playback_video_frames", FRAMES).length() * 2 < FRAMES.length());
    }

    @Test
    public void dropsAndStallsStayWritten() {
        String line = LogCompactor.compact("playback_video_frames", FRAMES.replace(" dropped=0 ", " dropped=12 ")
                .replace("renderedDelta=281", "renderedDelta=0").replace("playWhenReady=true", "playWhenReady=false"));
        assertTrue(line.contains("dropped=12"));
        assertTrue(line.contains("renderedDelta=0"));
        assertTrue(line.contains("playWhenReady=false"));
    }

    @Test
    public void otherVideoLinesKeepTheFormat() {
        String format = LogCompactor.compact("playback_video_format", FRAMES);
        assertTrue(format.contains("decoder=c2.mtk.avc.decoder"));
        assertTrue(format.contains("width=3840"));
        assertTrue(format.contains("displayHz=60.00"));
        assertFalse(format.contains("eventMs="));
        assertFalse(format.contains("dropped=0"));
    }

    @Test
    public void loadLinesLoseTheirDefaults() {
        String load = "eventMs=1093178 periodSeq=unknown positionMs=7846 bufferedMs=16153 state=3 isPlaying=true isLoading=true taskId=6 "
                + "bytes=0 durationMs=0 retryCount=0 dataType=4 trackType=-1 wasCanceled=false httpStatus=-1 errorType=none observation=6 suppressed=10";
        assertEquals("positionMs=7846 bufferedMs=16153 state=3 isPlaying=true isLoading=true taskId=6 bytes=0 durationMs=0 dataType=4 observation=6 suppressed=10",
                LogCompactor.compact("playback_load_started", load));
        assertTrue(LogCompactor.compact("playback_load_error", load.replace("httpStatus=-1", "httpStatus=403")).contains("httpStatus=403"));
    }

    @Test
    public void otherEventsAreUntouched() {
        assertEquals(FRAMES, LogCompactor.compact("playback_state", FRAMES));
        assertEquals(FRAMES, LogCompactor.compact("config_load", FRAMES));
        assertEquals("", LogCompactor.compact("playback_video_frames", ""));
    }
}
