package com.fongmi.android.tv.server.process;

import android.net.Uri;

import androidx.media3.common.MediaMetadata;
import androidx.media3.common.Player;

import com.fongmi.android.tv.App;
import com.fongmi.android.tv.player.PlayerManager;
import com.fongmi.android.tv.server.Nano;
import com.fongmi.android.tv.server.Server;
import com.fongmi.android.tv.server.impl.Process;
import com.fongmi.android.tv.service.PlaybackService;
import com.fongmi.android.tv.ui.activity.PlaybackActivity;
import com.google.gson.JsonObject;

import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Executor;
import java.util.concurrent.TimeUnit;
import java.util.function.Supplier;

import fi.iki.elonen.NanoHTTPD.IHTTPSession;
import fi.iki.elonen.NanoHTTPD.Response;

public class Media implements Process {

    // The page on the phone asks every two seconds: with no end to the wait, a main thread that is stuck gathered the requests.
    private static final long WAIT_MS = 3_000;
    private static final String NOTHING = "{}";

    @Override
    public boolean isRequest(IHTTPSession session, String url) {
        return url.startsWith("/media");
    }

    @Override
    public Response doResponse(IHTTPSession session, String url, Map<String, String> files) {
        PlaybackService service = Server.get().getService();
        if (service == null) return Nano.ok(NOTHING);
        return Nano.ok(ask(App::post, () -> build(service).toString(), WAIT_MS));
    }

    /** What the main thread says, or that nothing plays when it has not come to it in time; it is not asked later then. */
    static String ask(Executor main, Supplier<String> said, long waitMs) {
        CompletableFuture<String> future = CompletableFuture.supplyAsync(said, main);
        try {
            return future.get(waitMs, TimeUnit.MILLISECONDS);
        } catch (Exception ignored) {
            future.cancel(false);
            return NOTHING;
        }
    }

    private JsonObject build(PlaybackService service) {
        PlayerManager player = service.player();
        if (player.isReleased()) return new JsonObject();
        // Of the film that was asked for: until it is there the player still has the one before.
        boolean there = !player.isEmpty() && player.getCurrentMediaItem() != null;
        MediaMetadata meta = player.getMetadata() != null && (there || player.isEmpty()) ? player.getMetadata() : MediaMetadata.EMPTY;
        JsonObject result = new JsonObject();
        result.addProperty("state", getState(player));
        // Empty: no page takes them. While another source is being asked the player still has the film of the one just left.
        boolean held = PlaybackActivity.isHeld() && !player.getPlayWhenReady();
        result.addProperty("kind", held ? "" : service.pageKind());
        result.addProperty("held", held);
        result.addProperty("ended", there && player.getPlaybackState() == Player.STATE_ENDED);
        // A programme that is over has a place in it, a live channel has none.
        result.addProperty("live", player.isLive());
        result.addProperty("speed", player.getSpeed());
        result.addProperty("duration", there ? player.getDuration() : 0);
        result.addProperty("position", there ? player.getPosition() : 0);
        result.addProperty("url", getString(player.getUrl()));
        result.addProperty("title", getString(meta.title));
        result.addProperty("artist", getString(meta.artist));
        result.addProperty("artwork", getString(meta.artworkUri));
        return result;
    }

    private int getState(PlayerManager player) {
        if (player.isPlaying()) return 3;
        int state = player.getPlaybackState();
        if (state == Player.STATE_BUFFERING) return player.getPlayWhenReady() ? 6 : 2;
        if (state == Player.STATE_READY) return 2;
        return 1;
    }

    private String getString(CharSequence text) {
        return text != null ? text.toString() : "";
    }

    private String getString(Uri uri) {
        return uri != null ? uri.toString() : "";
    }
}