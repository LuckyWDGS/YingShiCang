package com.fongmi.android.tv.playback.live;

import androidx.annotation.Nullable;

import com.fongmi.android.tv.bean.Channel;

/**
 * Where 上个频道 leads: the channel watched before the one on screen. Only a channel that began to play counts, so
 * channels hurried past, or one that does not open, leave it as it is; one that ended and was passed on by itself
 * drops out. A favourite and the channel it was made from are one channel, kept with the group it was last watched in;
 * one name in two groups with other addresses (a group for each provider) is two.
 */
final class ChannelTrail {

    // The last channel that began to play and the one that had before it.
    private Channel watched;
    private Channel previous;

    /** The channel on screen began to play. */
    void played(Channel channel) {
        if (watched != null && !same(watched, channel)) previous = watched;
        else if (previous != null && same(previous, channel)) previous = null;
        watched = channel;
    }

    /** The channel on screen ended and is passed on without the user. */
    void passed(@Nullable Channel channel) {
        if (watched != null && same(watched, channel)) watched = null;
    }

    /** The channel to go back to from the one on screen, or null. */
    @Nullable
    Channel back(@Nullable Channel current) {
        // One that has not begun to play was come to from the last that had.
        Channel target = watched == null || same(watched, current) ? previous : watched;
        return target == null || same(target, current) ? null : target;
    }

    static boolean same(Channel channel, @Nullable Channel other) {
        return channel.isSame(other);
    }

    void clear() {
        watched = null;
        previous = null;
    }
}
