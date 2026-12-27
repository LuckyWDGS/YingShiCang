package com.fongmi.android.tv.model;

import com.fongmi.android.tv.bean.Result;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.List;

/**
 * The answers of an aggregate search its page has not taken yet, in the order they came. LiveData keeps the last value
 * only: every source that answered while a detail or the player covered the results was replaced by the next one, so that
 * a title opened early left most sources out for good (user 2026-12-26: 5-6 sources for 现在就出发4, then 1-2, then 3-4).
 * Main thread only.
 */
final class SearchBatches {

    private final ArrayDeque<Result> waiting = new ArrayDeque<>();

    void add(Result batch) {
        waiting.add(batch);
    }

    /** All of them, once. */
    List<Result> take() {
        List<Result> batches = new ArrayList<>(waiting);
        waiting.clear();
        return batches;
    }

    int size() {
        return waiting.size();
    }

    void clear() {
        waiting.clear();
    }
}
