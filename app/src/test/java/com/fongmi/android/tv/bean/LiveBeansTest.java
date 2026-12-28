package com.fongmi.android.tv.bean;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

public class LiveBeansTest {

    private static final long HOUR = 3_600_000;

    @Test
    public void aChannelsPlaceIsItsOwnThenThatOfItsLike() {
        Group group = new Group("g");
        // A source may list one name twice.
        Channel first = Channel.create("A");
        Channel second = Channel.create("A");
        group.getChannel().add(first);
        group.getChannel().add(second);
        assertEquals(1, group.indexOfSame(second));
        group.getChannel().remove(1);
        assertEquals(0, group.indexOfSame(second));
        assertEquals(-1, group.indexOfSame(Channel.create("B")));
    }

    @Test
    public void aProgrammeIsPastOnAirOrToCome() {
        assertTrue(programme(-2, -1).isPast());
        assertFalse(programme(-1, 1).isPast());
        assertTrue(programme(-1, 1).isInRange());
        assertFalse(programme(1, 2).isPast());
        assertTrue(programme(1, 2).isFuture());
    }

    @Test
    public void whatCanBeAskedForAProgrammeAlreadyBroadcast() {
        assertFalse(channel("http://test/live.m3u8").canCatchup());
        assertTrue(channel("http://test/PLTV/1.m3u8").canCatchup());
        assertTrue(channel("rtsp://test/1").canCatchup());
        Channel channel = channel("http://test/live.m3u8");
        Catchup catchup = Catchup.create();
        catchup.setSource("?s={utc:}");
        channel.setCatchup(catchup);
        assertTrue(channel.canCatchup());
    }

    private Channel channel(String url) {
        Channel channel = Channel.create("A");
        channel.getUrls().add(url);
        return channel;
    }

    private EpgData programme(int from, int to) {
        EpgData data = new EpgData();
        data.setStartTime(System.currentTimeMillis() + from * HOUR);
        data.setEndTime(System.currentTimeMillis() + to * HOUR);
        return data;
    }
}
