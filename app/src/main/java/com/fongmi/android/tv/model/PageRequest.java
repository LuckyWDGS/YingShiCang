package com.fongmi.android.tv.model;

import java.util.function.LongSupplier;

/**
 * The request a page has at its source, and the answer it may show. LiveData hands an answer over only once the page is in
 * front, and the last one again to a page made anew. By then another request can have taken its place, or another
 * configuration, whose sources often have the same keys.
 */
final class PageRequest {

    // Which configuration is in use (VodConfig.getDiscoveryRevision).
    private final LongSupplier revision;
    private Object answer;
    private boolean open;
    private long asked;
    private int id;

    PageRequest(LongSupplier revision) {
        this.revision = revision;
    }

    /** Another request; the one before is void, and so is its answer. Returns the number to hand the answer in with. */
    int ask() {
        cancel();
        open = true;
        asked = revision.getAsLong();
        return id;
    }

    void cancel() {
        id++;
        open = false;
        answer = null;
    }

    /** False for the answer to a request that is void. */
    boolean answered(int id, Object value) {
        if (id != this.id) return false;
        open = false;
        answer = value;
        return true;
    }

    /** Asked, and neither answered nor void. */
    boolean isOpen() {
        return open;
    }

    boolean isCurrent(Object value) {
        return value != null && value == answer && asked == revision.getAsLong();
    }
}
