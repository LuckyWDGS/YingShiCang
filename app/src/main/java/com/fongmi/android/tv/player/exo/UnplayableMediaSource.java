package com.fongmi.android.tv.player.exo;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.media3.common.MediaItem;
import androidx.media3.datasource.TransferListener;
import androidx.media3.exoplayer.source.BaseMediaSource;
import androidx.media3.exoplayer.source.MediaPeriod;
import androidx.media3.exoplayer.upstream.Allocator;

import java.io.IOException;

/**
 * A stream this player cannot open: preparing it fails with the error given, which reaches the player's error
 * listener as any source error does (ERROR_CODE_IO_UNSPECIFIED), so the screen reports it and the usual next steps
 * follow, where an exception from setMediaItem ended the app.
 */
final class UnplayableMediaSource extends BaseMediaSource {

    private final MediaItem mediaItem;
    private final IOException error;

    UnplayableMediaSource(MediaItem mediaItem, IOException error) {
        this.mediaItem = mediaItem;
        this.error = error;
    }

    @NonNull
    @Override
    public MediaItem getMediaItem() {
        return mediaItem;
    }

    @Override
    protected void prepareSourceInternal(@Nullable TransferListener mediaTransferListener) {
    }

    @Override
    public void maybeThrowSourceInfoRefreshError() throws IOException {
        throw error;
    }

    @NonNull
    @Override
    public MediaPeriod createPeriod(@NonNull MediaPeriodId id, @NonNull Allocator allocator, long startPositionUs) {
        throw new IllegalStateException("No timeline: the source never prepares");
    }

    @Override
    public void releasePeriod(@NonNull MediaPeriod mediaPeriod) {
    }

    @Override
    protected void releaseSourceInternal() {
    }
}
