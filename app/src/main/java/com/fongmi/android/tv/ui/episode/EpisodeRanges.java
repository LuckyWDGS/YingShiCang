package com.fongmi.android.tv.ui.episode;

/**
 * How a line's episodes are cut into ranges (1-30, 31-60 …) and how many columns their labels need
 * (user 2026-11-29). The rule counts episodes, not rows of the grid (user 2026-12-05): a range was five
 * rows, so 30 long-named episodes in two columns came out as 1-10, 11-20 and 21-30, and "只有30集那种不需要分集".
 * A line of up to fifty episodes has no ranges, whatever its columns; a longer one has ranges of thirty,
 * doubled until twelve are enough.
 * Labels count places in the list as it is shown, so a reversed list reads 395-366.
 */
public record EpisodeRanges(int count, int size) {

    // A line of up to this many episodes is shown whole: an ordinary series is not cut up.
    static final int WHOLE = 50;
    static final int SIZE = 30;
    static final int MAX_RANGES = 12;
    // Three columns went (user 2026-11-29): a long label was cut there and had to be focused to be read.
    private static final int[] COLUMNS = {6, 4, 2};

    public static EpisodeRanges of(int count) {
        if (count <= WHOLE) return new EpisodeRanges(Math.max(0, count), Math.max(1, count));
        int size = SIZE;
        while (ranges(count, size) > MAX_RANGES) size *= 2;
        return new EpisodeRanges(count, size);
    }

    private static int ranges(int count, int size) {
        return count <= 0 ? 0 : (count + size - 1) / size;
    }

    /** The most columns whose card still shows the widest label whole; two when even that cuts it. */
    public static int columns(int widestLabel, int gridWidth, int gap, int cardPadding) {
        for (int columns : COLUMNS) if (labelWidth(gridWidth, columns, gap, cardPadding) >= widestLabel) return columns;
        return COLUMNS[COLUMNS.length - 1];
    }

    static int labelWidth(int gridWidth, int columns, int gap, int cardPadding) {
        return (gridWidth - (columns - 1) * gap) / columns - cardPadding;
    }

    public int ranges() {
        return ranges(count, size);
    }

    /** Whether the line is long enough to be shown a range at a time. */
    public boolean paged() {
        return ranges() > 1;
    }

    public int start(int range) {
        return Math.max(0, Math.min(count, range * size));
    }

    /** One past the last place of the range. */
    public int end(int range) {
        return Math.max(0, Math.min(count, (range + 1) * size));
    }

    /** The range holding the episode at this place; the first one for a place outside the list. */
    public int rangeOf(int index) {
        if (index < 0 || index >= count) return 0;
        return index / size;
    }

    public String label(int range, boolean reversed) {
        int first = start(range) + 1, last = end(range);
        if (reversed) return (count - first + 1) + "-" + (count - last + 1);
        return first + "-" + last;
    }
}
