package com.fongmi.android.tv.discovery;

import static org.junit.Assert.assertEquals;

import org.junit.Test;

public class AiDramaNoticeTest {

    @Test
    public void aSourceWithoutAnAnswerIsNamedWhileItIsAskedAgain() {
        assertEquals(AiDramaNotice.RETRYING, AiDramaNotice.retrying(true));
        // Asked again within a second or two: nothing to read in that time.
        assertEquals("", AiDramaNotice.retrying(false));
    }

    @Test
    public void theLastFailureSaysWhoseItIs() {
        assertEquals(AiDramaNotice.UNANSWERED, AiDramaNotice.failed(true));
        assertEquals(AiDramaNotice.FAILED, AiDramaNotice.failed(false));
    }
}
