package com.fongmi.android.tv.ui.custom;

import android.content.Context;
import android.util.AttributeSet;
import android.view.View;

/** Home's cards: {@link CardGridView} navigation, Left and Right within a row, and cards no taller than the visible list. */
public final class HomeGridView extends CardGridView {

    public HomeGridView(Context context, AttributeSet attrs) {
        super(context, attrs);
    }

    /**
     * Left and Right end with the row. From its last card, and from the first, Android's search went on to a card of
     * another row or up to the tabs, and the tab it landed on opened 250ms later and took the list along (2026-12-23).
     */
    @Override
    public View focusSearch(View focused, int direction) {
        View next = super.focusSearch(focused, direction);
        if (direction != FOCUS_LEFT && direction != FOCUS_RIGHT) return next;
        View card = findContainingItemView(focused), beside = next == null ? null : findContainingItemView(next);
        boolean sameRow = card != null && beside != null && beside.getTop() == card.getTop();
        return card == null || sameRow ? next : focused;
    }

    /** Keep the entire focused card and its footer inside the visible list. */
    public int fitCardHeight(int naturalHeight) {
        // Includes the 12dp row spacing supplied by HomeActivity's decoration.
        int available = getMeasuredHeight() - getPaddingTop() - getPaddingBottom()
                - Math.round(12 * getResources().getDisplayMetrics().density);
        return available > 0 ? Math.min(naturalHeight, available) : naturalHeight;
    }
}
