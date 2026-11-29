package com.fongmi.android.tv.ui.episode;

/**
 * How a line's episodes are cut into ranges (1-30, 31-60 …) and how many columns their labels need
 * (user 2026-11-29). A range is five rows of the grid, so a range never starts in the middle of a row;
 * past twelve ranges a range doubles until twelve are enough. A line of up to two screens of the grid
 * (eight rows: 48 episodes in six columns, 16 files in two) has no ranges: the row of ranges takes one of
 * the four rows on screen, and on LDPlayer 12 files came out as 1-10 and 11-12.
 * Labels count places in the list as it is shown, so a reversed list reads 395-366.
 */
public record EpisodeRanges(int count, int size) {

    static final int ROWS = 5;
    static final int MAX_RANGES = 12;
    // Rows of a line that is still shown whole: two screens of four rows.
    static final int WHOLE_ROWS = 8;
    // Three columns went (user 2026-11-29): a long label was cut there and had to be focused to be read.
    private static final int[] COLUMNS = {6, 4, 2};

    public static EpisodeRanges of(int count, int columns) {
        columns = Math.max(1, columns);
        if (count <= columns * WHOLE_ROWS) return new EpisodeRanges(Math.max(0, count), Math.max(1, count));
        int size = columns * ROWS;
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
