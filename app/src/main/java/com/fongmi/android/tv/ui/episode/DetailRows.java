package com.fongmi.android.tv.ui.episode;

import java.util.List;

/** Rules of the TV detail page's rows that can be checked without a screen (user 2026-12-23). */
public final class DetailRows {

    private DetailRows() {
    }

    /**
     * Whether the lines get a row of their own. One line is nothing to choose from, and its row took 44dp from
     * the episodes; in the logs 622 of 1447 pages opened had just one. Their number decides, not the kind of title.
     */
    public static boolean showsLines(int lines) {
        return lines > 1;
    }

    /**
     * Where the remote goes once the cards were put in anew: to the episode it was on, or, when that is no
     * longer among them, to the same place as far as there are cards. -1 when there are none.
     */
    public static <T> int place(List<T> cards, T focused, int place) {
        int now = cards.indexOf(focused);
        return now >= 0 ? now : Math.min(place, cards.size() - 1);
    }
}
