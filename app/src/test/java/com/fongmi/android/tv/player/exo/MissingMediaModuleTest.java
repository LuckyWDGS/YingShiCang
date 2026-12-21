package com.fongmi.android.tv.player.exo;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

import androidx.media3.common.MediaItem;

import org.junit.Test;

import java.io.IOException;

public class MissingMediaModuleTest {

    private static IllegalStateException missing(String name) {
        return new IllegalStateException(new ClassNotFoundException(name));
    }

    @Test
    public void aFactoryClassNotInThePackageNamesItsModule() {
        // DefaultMediaSourceFactory.createMediaSource as on the Samsung phone (3.7.5, 2026-12-19).
        assertEquals("rtsp", MissingMediaModule.of(missing("androidx.media3.exoplayer.rtsp.RtspMediaSource$Factory")));
        assertEquals("smoothstreaming", MissingMediaModule.of(missing("androidx.media3.exoplayer.smoothstreaming.SsMediaSource$Factory")));
        assertEquals("dash", MissingMediaModule.of(missing("androidx.media3.exoplayer.dash.DashMediaSource$Factory")));
        assertEquals("hls", MissingMediaModule.of(missing("androidx.media3.exoplayer.hls.HlsMediaSource$Factory")));
        assertEquals("Thing$Factory", MissingMediaModule.of(missing("androidx.media3.exoplayer.other.Thing$Factory")));
    }

    @Test
    public void otherFailuresAreNotAMissingModule() {
        assertNull(MissingMediaModule.of(new IllegalStateException("Player is released")));
        assertNull(MissingMediaModule.of(new IllegalStateException(new IOException("x"))));
        assertNull(MissingMediaModule.of(missing("com.example.Plugin")));
        assertNull(MissingMediaModule.of(missing(null)));
    }

    @Test
    public void eachModuleIsLoggedOncePerProcess() {
        assertTrue(MissingMediaModule.first("test-module-once"));
        assertFalse(MissingMediaModule.first("test-module-once"));
    }

    @Test
    public void theUnplayableSourceFailsWhenPrepared() {
        IOException error = new IOException("Media3 module missing: rtsp");
        UnplayableMediaSource source = new UnplayableMediaSource(MediaItem.EMPTY, error);
        assertSame(MediaItem.EMPTY, source.getMediaItem());
        try {
            source.maybeThrowSourceInfoRefreshError();
            fail("expected the error");
        } catch (IOException thrown) {
            assertSame(error, thrown);
        }
    }
}
