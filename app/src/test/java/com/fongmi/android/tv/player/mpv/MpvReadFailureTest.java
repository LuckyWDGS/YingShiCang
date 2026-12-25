package com.fongmi.android.tv.player.mpv;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import androidx.media3.common.C;
import androidx.media3.mpvplayer.core.MpvPlaybackState;
import androidx.media3.mpvplayer.nativebridge.MpvClient;

import org.junit.Test;

/**
 * MPV reports a file its reader gave up on as one that has ended, and the app went on to the next episode
 * (LDPlayer 2026-12-21, a server closing the connection every 3 MB; any longer network failure does the same).
 * The player in our Media3 packages reports an error instead when both halves below hold; its own tests have the
 * rest. These run against the packages the app is built with.
 */
public class MpvReadFailureTest {

    private static final int WARN = 30;
    private static final int ERROR = 20;

    @Test
    public void onlyAnErrorOfTheReaderCounts() {
        MpvClient client = new MpvClient(Thread.currentThread());
        client.logMessage("curl", WARN, "Transferred a partial file, retrying (#1) from 3145728");
        client.logMessage("ffmpeg/video", ERROR, "hevc_mediacodec: MediaCodec failed to start");
        assertFalse(client.hasReadFailure());
        client.logMessage("curl", ERROR, "HTTP error 404");
        client.logMessage("curl", ERROR, "transfer failed: Failed writing received data to disk/application");
        assertTrue(client.hasReadFailure());
        assertFalse(client.hasLostConnection());
        client.logMessage("curl", ERROR, "transfer failed: Transferred a partial file");
        assertTrue(client.hasLostConnection());
        client.clearLastResult();
        assertFalse(client.hasReadFailure());
        assertFalse(client.hasLostConnection());
    }

    @Test
    public void theLastMinuteOrTenthOfAFileMayBeMissing() {
        assertTrue(farFromEnd(2700, 900));
        assertFalse(farFromEnd(2700, 2650));
        assertTrue(farFromEnd(120, 60));
        assertFalse(farFromEnd(120, 110));
    }

    @Test
    public void aStreamWithoutAnEndIsNeverFarFromIt() {
        MpvPlaybackState state = new MpvPlaybackState();
        state.startLoading(0, 0, C.TIME_END_OF_SOURCE);
        state.onFileLoaded();
        state.onPositionProperty(30);
        assertFalse(state.isFarFromEnd());
    }

    private static boolean farFromEnd(double duration, double position) {
        MpvPlaybackState state = new MpvPlaybackState();
        state.startLoading(0, 0, C.TIME_END_OF_SOURCE);
        state.onDurationProperty(duration);
        state.onFileLoaded();
        state.setPositionMs((long) (position * 1000));
        return state.isFarFromEnd();
    }
}
