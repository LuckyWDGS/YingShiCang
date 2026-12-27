package com.fongmi.android.tv.player.exo;

import androidx.annotation.NonNull;
import androidx.media3.common.C;
import androidx.media3.common.MediaItem;
import androidx.media3.datasource.HttpDataSource;
import androidx.media3.exoplayer.upstream.DefaultLoadErrorHandlingPolicy;

import com.fongmi.android.tv.player.media.PlaySpec;

/**
 * An address the server refuses (401, 403, 404, 410, 451) was asked for four times by the player before the source was
 * asked for another, and that three times over: 71 such spells on 18 devices in the logs of 2026-12, 6.4 s as a rule and
 * up to a minute. It is asked for once now, where the page says so (PlaySpec.isRefusalFinal): an episode that has not
 * played yet. One that has been playing, live channels, casts and pushed addresses are asked for as before, and so is a
 * source's own server on this device, whose errors are often those of a moment.
 */
final class RefusedAddressPolicy extends DefaultLoadErrorHandlingPolicy {

    private final PlaySpec spec;

    private RefusedAddressPolicy(PlaySpec spec) {
        this.spec = spec;
    }

    static RefusedAddressPolicy of(MediaItem item) {
        Object tag = item.localConfiguration == null ? null : item.localConfiguration.tag;
        return new RefusedAddressPolicy(tag instanceof PlaySpec spec ? spec : null);
    }

    /** Asked at every failure: the mark goes as soon as the film is ready. */
    @Override
    public long getRetryDelayMsFor(@NonNull LoadErrorInfo info) {
        return spec != null && spec.isRefusalFinal() && isRefusal(info.exception) ? C.TIME_UNSET : super.getRetryDelayMsFor(info);
    }

    static boolean isRefusal(Throwable error) {
        for (int depth = 0; error != null && depth < 8; depth++, error = error.getCause()) {
            if (error instanceof HttpDataSource.InvalidResponseCodeException response) return isRefusal(response.dataSpec == null || response.dataSpec.uri == null ? null : response.dataSpec.uri.getHost(), response.responseCode);
        }
        return false;
    }

    static boolean isRefusal(String host, int status) {
        if (host == null || SourceRefusal.isLocal(host)) return false;
        return switch (status) {
            case 401, 403, 404, 410, 451 -> true;
            default -> false;
        };
    }
}
