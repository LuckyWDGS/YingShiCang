package com.fongmi.android.tv.ui.custom;

import com.fongmi.android.tv.bean.Result;
import com.fongmi.android.tv.bean.Vod;

import org.junit.Test;

import java.util.ArrayList;
import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public class CustomScrollerTest {

    private final List<String> asked = new ArrayList<>();
    private final CustomScroller scroller = new CustomScroller(asked::add);

    /** Cards that a failed refresh gives back go on with the page after them. */
    @Test
    public void aListPutBackGoesOnWhereItWas() {
        cards();
        scroller.checkMore();
        cards();
        CustomScroller.Place place = scroller.getPlace();
        scroller.reset();
        scroller.endLoading(Result.empty());
        scroller.setPlace(place);
        assertFalse(scroller.first());
        scroller.checkMore();
        assertEquals(List.of("2", "3"), asked);
    }

    @Test
    public void aPageThatWasStillOnItsWayIsAskedForAgain() {
        cards();
        scroller.checkMore();
        CustomScroller.Place place = scroller.getPlace();
        scroller.reset();
        scroller.setPlace(place);
        assertTrue(scroller.first());
        scroller.checkMore();
        assertEquals(List.of("2", "2"), asked);
    }

    @Test
    public void aListThatWasCompleteStaysSo() {
        cards();
        scroller.endLoading(false);
        CustomScroller.Place place = scroller.getPlace();
        scroller.reset();
        scroller.setPlace(place);
        scroller.checkMore();
        assertEquals(List.of(), asked);
    }

    private void cards() {
        scroller.endLoading(Result.list(List.of(new Vod())));
    }
}
