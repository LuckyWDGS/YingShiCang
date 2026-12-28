package com.fongmi.android.tv.bean;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.util.List;
import java.util.Set;
import java.util.function.Predicate;

public class SameNameTest {

    // Two sources of 短剧漫剧, and films.
    private static final Predicate<String> DRAMA = Set.of("ai", "ai2")::contains;
    private static final String ONE = "ai@@@81@@@1", TWO = "ai@@@93@@@1", ELSEWHERE = "ai2@@@5@@@1", FILM = "m@@@1@@@1", EITHER = "ai@@@";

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
        assertEquals(List.of(ONE), SameName.dramasOf(ONE, List.of(TWO), DRAMA));
        assertEquals(List.of(ONE), SameName.dramasOf(FILM, List.of(FILM, ONE), DRAMA));
        assertEquals("one of each source", List.of(ONE, ELSEWHERE), SameName.dramasOf(FILM, List.of(ONE, ELSEWHERE), DRAMA));
        assertEquals("of which cannot be told", List.of(""), SameName.dramasOf(FILM, List.of(TWO, ONE), DRAMA));
        assertEquals("nor of which the second source's is", List.of(""), SameName.dramasOf(FILM, List.of(TWO, ONE, ELSEWHERE), DRAMA));
        assertEquals("nor for a second source of those", List.of(ELSEWHERE, EITHER), SameName.dramasOf(ELSEWHERE, List.of(TWO, ONE), DRAMA));
        assertEquals("what the second source has can be the other one's", List.of(ONE, "ai2@@@"), SameName.dramasOf(ONE, List.of(ONE, TWO, ELSEWHERE), DRAMA));
        assertEquals(List.of(ELSEWHERE, ONE), SameName.dramasOf(ELSEWHERE, List.of(ONE), DRAMA));
        assertEquals(List.of(), SameName.dramasOf(FILM, List.of(FILM), DRAMA));
    }

    @Test
    public void whatIsWatchedGoesOnAnywhereButUnderAnotherIdOfItsSource() {
        assertTrue(SameName.goesOn(List.of(), ONE, DRAMA));
        assertTrue(SameName.goesOn(List.of(ONE), ONE, DRAMA));
        assertTrue(SameName.goesOn(List.of(ONE), FILM, DRAMA));
        assertTrue(SameName.goesOn(List.of(EITHER), FILM, DRAMA));
        assertTrue(SameName.goesOn(List.of(ONE), ELSEWHERE, DRAMA));
        assertFalse(SameName.goesOn(List.of(ONE), TWO, DRAMA));
        assertFalse("nor with another source in between", SameName.goesOn(List.of(ONE, ELSEWHERE), TWO, DRAMA));
        assertFalse("one of two, and not known which", SameName.goesOn(List.of(EITHER), TWO, DRAMA));
        assertTrue(SameName.goesOn(List.of(EITHER), ELSEWHERE, DRAMA));
        assertFalse("of none of those sources", SameName.goesOn(List.of(""), ELSEWHERE, DRAMA));
        assertTrue(SameName.goesOn(List.of(""), FILM, DRAMA));
    }

    @Test
    public void whatIsWatchedIsKnownForEverySourceItWentTo() {
        assertEquals(List.of(ONE), SameName.with(List.of(), ONE));
        assertEquals(List.of(ONE), SameName.with(List.of(ONE), ONE));
        assertEquals(List.of(ONE, ELSEWHERE), SameName.with(List.of(ONE), ELSEWHERE));
    }
}
