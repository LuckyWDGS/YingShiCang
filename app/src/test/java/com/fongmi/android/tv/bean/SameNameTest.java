package com.fongmi.android.tv.bean;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.util.List;
import java.util.Set;
import java.util.function.Predicate;

public class SameNameTest {

    // Two sources of 短剧漫剧, and films.
    private static final Predicate<String> DRAMA = Set.of("ai", "ai2")::contains;
    private static final String ONE = "ai@@@81@@@1", TWO = "ai@@@93@@@1", ELSEWHERE = "ai2@@@5@@@1", FILM = "m@@@1@@@1";

    @Test
    public void aNameIsSharedByTwoIdsOfOneDramaSource() {
        assertFalse(SameName.isShared(ONE, List.of(), DRAMA));
        assertFalse("its own row", SameName.isShared(ONE, List.of(ONE, FILM), DRAMA));
        assertTrue("the one in hand counts", SameName.isShared(ONE, List.of(TWO), DRAMA));
        assertTrue("and two rows for a film", SameName.isShared(FILM, List.of(ONE, TWO), DRAMA));
        assertFalse(SameName.isShared(FILM, List.of(ONE), DRAMA));
        assertFalse("of two sources they are one title", SameName.isShared(ONE, List.of(ELSEWHERE), DRAMA));
        assertFalse("versions of a film", SameName.isShared(FILM, List.of("m@@@2@@@1"), DRAMA));
    }

    @Test
    public void aFilmIsOfTheOnlyDramaOfItsName() {
        assertEquals(ONE, SameName.dramaOf(ONE, List.of(TWO), DRAMA));
        assertEquals(ONE, SameName.dramaOf(FILM, List.of(FILM, ONE), DRAMA));
        assertEquals("of which cannot be told", "", SameName.dramaOf(FILM, List.of(TWO, ONE), DRAMA));
        assertNull(SameName.dramaOf(FILM, List.of(FILM), DRAMA));
    }

    @Test
    public void whatIsWatchedGoesOnAnywhereButUnderAnotherIdOfItsSource() {
        assertTrue(SameName.goesOn(null, ONE, DRAMA));
        assertTrue(SameName.goesOn(ONE, ONE, DRAMA));
        assertTrue(SameName.goesOn(ONE, FILM, DRAMA));
        assertTrue(SameName.goesOn("", FILM, DRAMA));
        assertTrue(SameName.goesOn(ONE, ELSEWHERE, DRAMA));
        assertFalse(SameName.goesOn(ONE, TWO, DRAMA));
        assertFalse("one of two, and not known which", SameName.goesOn("", TWO, DRAMA));
    }
}
