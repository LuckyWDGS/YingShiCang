package com.fongmi.android.tv.playback.live;

import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;

import com.fongmi.android.tv.bean.Channel;

import org.junit.Test;

public class ChannelTrailTest {

    private final Channel a = Channel.create("A");
    private final Channel b = Channel.create("B");
    private final Channel c = Channel.create("C");
    private final ChannelTrail trail = new ChannelTrail();

    @Test
    public void nothingToGoBackToAtFirst() {
        assertNull(trail.back(null));
        assertNull(trail.back(a));
        trail.played(a);
        assertNull(trail.back(a));
    }

    @Test
    public void goesBackAndForth() {
        trail.played(a);
        trail.played(b);
        assertSame(a, trail.back(b));
        trail.played(a);
        assertSame(b, trail.back(a));
        trail.played(b);
        assertSame(a, trail.back(b));
    }

    @Test
    public void channelsHurriedPastDoNotCount() {
        trail.played(a);
        // Past b, which never began, to c.
        assertSame(a, trail.back(b));
        trail.played(c);
        assertSame(a, trail.back(c));
    }

    @Test
    public void oneThatNeverOpensLeavesWhatWasBefore() {
        trail.played(a);
        trail.played(b);
        // On c, which does not open: back to b, and from b to a as before.
        assertSame(b, trail.back(c));
        trail.played(b);
        assertSame(a, trail.back(b));
    }

    @Test
    public void pressedAgainBeforeTheOtherBeganToPlay() {
        trail.played(a);
        trail.played(b);
        // Sent to a, not on yet: the next press is back to b.
        assertSame(b, trail.back(a));
    }

    @Test
    public void oneThatPassedOnByItselfIsNotGoneBackTo() {
        trail.played(a);
        trail.played(b);
        trail.passed(b);
        assertSame(a, trail.back(c));
        trail.played(c);
        assertSame(a, trail.back(c));
    }

    @Test
    public void passingOnFromOneThatNeverPlayedKeepsTheChannelLeft() {
        trail.played(a);
        trail.passed(b);
        trail.played(c);
        assertSame(a, trail.back(c));
    }

    @Test
    public void passedOnBackToTheOneBefore() {
        trail.played(a);
        trail.played(b);
        trail.passed(b);
        trail.played(a);
        assertNull(trail.back(a));
        trail.played(c);
        assertSame(a, trail.back(c));
    }

    @Test
    public void aFavouriteAndItsChannelAreOneChannelAtItsLastPlace() {
        a.getUrls().add("http://a.example/1");
        Channel kept = Channel.create(a);
        trail.played(a);
        trail.played(kept);
        assertNull(trail.back(kept));
        trail.played(b);
        assertSame(kept, trail.back(b));
    }

    /** A group for each provider: one name, two streams. */
    @Test
    public void oneNameWithOtherAddressesIsAnotherChannel() {
        a.getUrls().add("http://one.example/a");
        Channel other = Channel.create("A");
        other.getUrls().add("http://two.example/a");
        trail.played(b);
        trail.played(a);
        trail.played(other);
        assertSame(a, trail.back(other));
        trail.played(a);
        assertSame(other, trail.back(a));
    }

    @Test
    public void clearedWithTheSource() {
        trail.played(a);
        trail.played(b);
        trail.clear();
        assertNull(trail.back(b));
        assertNull(trail.back(c));
    }
}
