package com.fongmi.android.tv.player.engine;

import static com.fongmi.android.tv.player.engine.PlayerEngine.Type.EXO;
import static com.fongmi.android.tv.player.engine.PlayerEngine.Type.MPV;

import androidx.media3.common.Player;

import com.fongmi.android.tv.player.exo.ExoPlayerEngine;
import com.fongmi.android.tv.player.media.PlaySpec;
import com.fongmi.android.tv.player.mpv.MpvPlayerEngine;
import com.fongmi.android.tv.setting.PlayerSetting;
import com.fongmi.android.tv.utils.UrlUtil;

public final class PlayerEngineFactory {

    public static PlayerEngine create(DecodeChoice decode, Player.Listener listener) {
        return create(decode, resolve(), listener);
    }

    public static PlayerEngine create(DecodeChoice decode, PlaySpec spec, Player.Listener listener) {
        return create(decode, resolve(spec), listener);
    }

    public static PlayerEngine create(DecodeChoice decode, PlayerEngine.Type type, Player.Listener listener) {
        return switch (type) {
            case EXO -> new ExoPlayerEngine(decode.of(EXO), listener);
            case MPV -> new MpvPlayerEngine(decode.of(MPV), listener, PlayerSetting.isMpvGpuNext());
        };
    }

    /** MPV without gpu-next, for the rest of a session whose gpu-next output failed. */
    public static PlayerEngine createMpvWithoutGpuNext(DecodeChoice decode, Player.Listener listener) {
        return new MpvPlayerEngine(decode.of(MPV), listener, false);
    }

    public static boolean matches(PlayerEngine engine, PlaySpec spec) {
        return engine != null && engine.getType() == resolve(spec);
    }

    /** Whether a film is left to Exo only because MPV hangs. */
    public static boolean isMpvMissed(PlaySpec spec) {
        return !requiresExo(spec) && isMpvChosen() && !MpvPlayerEngine.isResponding();
    }

    private static PlayerEngine.Type resolve(PlaySpec spec) {
        if (requiresExo(spec)) return EXO;
        if (!isMpvReady()) return EXO;
        return MPV;
    }

    private static PlayerEngine.Type resolve() {
        return isMpvReady() ? MPV : EXO;
    }

    private static boolean requiresExo(PlaySpec spec) {
        return spec.getDrm() != null || "smb".equals(UrlUtil.scheme(spec.getUrl()));
    }

    private static boolean isMpvReady() {
        return isMpvChosen() && MpvPlayerEngine.isResponding();
    }

    private static boolean isMpvChosen() {
        return PlayerSetting.isMpv() && MpvPlayerEngine.isAvailable();
    }
}
