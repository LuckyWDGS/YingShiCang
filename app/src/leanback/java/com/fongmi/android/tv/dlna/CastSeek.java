package com.fongmi.android.tv.dlna;

import java.util.concurrent.atomic.AtomicLong;
import java.util.function.BooleanSupplier;
import java.util.function.LongConsumer;

/**
 * The place a phone asks for, kept until the film it is meant for is ready to go there. A phone may name it before the page
 * has started the film, or while the film loads: MPV's player forgets a seek until then, and the film began at 0:00.
 */
public final class CastSeek {

    private static final long NONE = -1;

    private final AtomicLong place = new AtomicLong(NONE);
    private volatile String address = "";

    /** Another film is cast, or none any more: what was asked for before was not meant for it. */
    public void film(String address) {
        place.set(NONE);
        this.address = address;
    }

    public void ask(long ms) {
        place.set(ms);
    }

    public void forget() {
        place.set(NONE);
    }

    /** The film at this address is about to be started: where it is to begin, -1 when no phone has said. */
    public long take(String address) {
        return isMeant(address) ? place.getAndSet(NONE) : NONE;
    }

    /** Goes to the place if there is one and the film being played is the one it is meant for, and ready; whether so. */
    public boolean go(String playing, BooleanSupplier ready, LongConsumer seekTo) {
        if (place.get() == NONE || !isMeant(playing) || !ready.getAsBoolean()) return false;
        long ms = place.getAndSet(NONE);
        if (ms == NONE) return false;
        seekTo.accept(ms);
        return true;
    }

    /** The address is gone when the page of the film before closes after this one was cast; then any film will do. */
    private boolean isMeant(String playing) {
        return address.isEmpty() || address.equals(playing);
    }
}
