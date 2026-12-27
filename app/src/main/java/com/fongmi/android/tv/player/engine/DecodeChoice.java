package com.fongmi.android.tv.player.engine;

import com.fongmi.android.tv.db.AppDatabase;
import java.util.Objects;
import java.util.function.BooleanSupplier;

/**
 * Whether a film's picture is decoded in hardware or in software. In Exo the setting 视频软解 says how a film starts, and
 * the button (硬解/软解) overrides it for that title, from the press on. Until 2026-12 the button only changed its words
 * unless the setting was on as well, and the setting did nothing until the button was pressed or a decoder had failed. MPV
 * has a decoder choice of its own: neither engine takes over the other's.
 */
public final class DecodeChoice {

    // 视频软解, asked each time: it can be changed while the player lives.
    private final BooleanSupplier softwareFirst;
    private int mpv = PlayerEngine.HARD;
    // Of the title it was pressed in; null when it was not.
    private Integer picked;
    private String title;

    public DecodeChoice(BooleanSupplier softwareFirst) {
        this.softwareFirst = softwareFirst;
    }

    /**
     * key: of what is played. A title's is the same for all its episodes and for an address asked again; a live channel or a
     * cast has its address there, and among those the press holds from one to the next.
     */
    public void onStart(String key) {
        String next = title(key);
        if (!Objects.equals(title, next)) picked = null;
        title = next;
    }

    /** The same title goes on under another key: from another source, with its next season, or the source gave it another id. */
    public void follow(String from, String to) {
        if (title(from).equals(title)) title = title(to);
    }

    private static String title(String key) {
        return key != null && key.contains(AppDatabase.SYMBOL) ? key : "";
    }

    public int of(PlayerEngine.Type type) {
        if (type == PlayerEngine.Type.MPV) return mpv;
        return picked != null ? picked : softwareFirst.getAsBoolean() ? PlayerEngine.SOFT : PlayerEngine.HARD;
    }

    /** What the film of that key starts with, or has, whichever title was played last. */
    public int of(PlayerEngine.Type type, String key) {
        if (type == PlayerEngine.Type.MPV || title(key).equals(title)) return of(type);
        return softwareFirst.getAsBoolean() ? PlayerEngine.SOFT : PlayerEngine.HARD;
    }

    /** key: of the page the button is on. Pressed before its film has an address, the press is for that film. */
    public void toggle(PlayerEngine.Type type, String key) {
        onStart(key);
        toggle(type);
    }

    private void toggle(PlayerEngine.Type type) {
        int other = of(type) == PlayerEngine.HARD ? PlayerEngine.SOFT : PlayerEngine.HARD;
        if (type == PlayerEngine.Type.MPV) mpv = other;
        else picked = other;
    }

    /** A decoder has failed: MPV goes on with the other one. Exo plays the same again, its own fallbacks having been tried. */
    public void onDecoderFailed(PlayerEngine.Type type) {
        if (type == PlayerEngine.Type.MPV) toggle(type);
    }
}
