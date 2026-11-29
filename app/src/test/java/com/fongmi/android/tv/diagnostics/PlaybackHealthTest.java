package com.fongmi.android.tv.diagnostics;

import com.fongmi.android.tv.player.media.PlaySpec;

import org.junit.Test;

import java.util.Map;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public class PlaybackHealthTest {

    @Test
    public void blankStreamDoesNotBecomeAnActivePlaybackSession() {
        PlaybackHealth health = new PlaybackHealth();
        health.start(PlaySpec.from("blank", "  ", Map.of(), null));

        assertFalse(PlaybackHealth.active());
        assertTrue(PlaybackHealth.lastStream() == null
                || !"  ".equals(PlaybackHealth.lastStream().url()));
    }

    @Test
    public void anErrorThePlayerRecoveredFromKeepsTheSession() {
        PlaybackHealth health = new PlaybackHealth(() -> 1_000);
        health.start(PlaySpec.from("live", "http://127.0.0.1/live.m3u8", Map.of(), null));
        health.state(3);
        health.recovered("ERROR_CODE_BEHIND_LIVE_WINDOW");
        assertTrue(PlaybackHealth.active());
        health.error("ERROR_CODE_IO_UNSPECIFIED");
        assertFalse(PlaybackHealth.active());
    }

    @Test
    public void whereTheMediaComesFromIsSaidInLabelsOnly() {
        // The app's own server (a plugin's proxy call) and a plugin's own server are told apart by the port.
        assertEquals("via=local9978 scheme=http kind=other", PlaybackHealth.via("http://127.0.0.1:9978/proxy?do=ali&url=https://secret.example/a.m3u8"));
        assertEquals("via=local6677 scheme=http kind=m3u8", PlaybackHealth.via("http://127.0.0.1:6677/play/abc.m3u8?token=1"));
        assertEquals("via=remote scheme=https kind=m3u8", PlaybackHealth.via("https://cdn.secret.example/v/index.m3u8"));
        assertEquals("via=remote scheme=https kind=file", PlaybackHealth.via("https://user:pass@secret.example:8443/v/Film.MKV?sign=x"));
        assertEquals("via=lan scheme=http kind=file", PlaybackHealth.via("http://192.168.1.20:5244/d/film.mp4"));
        assertEquals("via=local scheme=http kind=other", PlaybackHealth.via("http://[::1]/x"));
        assertEquals("via=remote scheme=rtmp kind=other", PlaybackHealth.via("rtmp://live.secret.example/app/stream"));
        assertEquals("via=other", PlaybackHealth.via("magnet:?xt=urn:btih:abc"));
        assertEquals("via=other", PlaybackHealth.via(null));
        assertFalse(PlaybackHealth.via("https://cdn.secret.example/v/index.m3u8").contains("secret"));
    }

}
