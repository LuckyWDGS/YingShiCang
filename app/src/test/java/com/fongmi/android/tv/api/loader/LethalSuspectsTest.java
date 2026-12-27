package com.fongmi.android.tv.api.loader;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import com.fongmi.android.tv.diagnostics.CrashTrail.Creating;

import org.junit.Test;

import java.util.ArrayList;
import java.util.List;

public class LethalSuspectsTest {

    private static final long KEEP = 3L * 24 * 60 * 60 * 1000;
    private static final long NOW = 1_800_000_000_000L;

    private static List<Creating> found(String... pairs) {
        List<Creating> list = new ArrayList<>();
        for (int i = 0; i < pairs.length; i += 2) list.add(new Creating(pairs[i], pairs[i + 1]));
        return list;
    }

    @Test
    public void aSuspectTheNextLaunchDoesNotComeToIsStillOneTheLaunchAfter() {
        // The phone of 2026-12-04: csp_WoGGGuard ended the process, the next launch died on another class first.
        LethalSuspects first = new LethalSuspects("", KEEP);
        assertTrue(first.add(found("csp_WoGGGuard", "1a2b3c4d"), NOW));
        LethalSuspects second = new LethalSuspects(first.save(), KEEP);
        assertTrue(second.add(found("csp_Anime1Guard", "1a2b3c4d"), NOW + 10_000));
        LethalSuspects third = new LethalSuspects(second.save(), KEEP);
        assertTrue(third.take("csp_WoGGGuard", "1a2b3c4d", NOW + 20_000));
        assertTrue(third.take("csp_Anime1Guard", "1a2b3c4d", NOW + 20_000));
        // Bound to the package now (JarLoader): no longer a suspect.
        assertFalse(third.take("csp_WoGGGuard", "1a2b3c4d", NOW + 20_001));
        assertTrue(third.isEmpty());
        assertEquals("", third.save());
    }

    @Test
    public void aClassOfTheSameNameInAnotherPackageIsNotTheSuspect() {
        LethalSuspects kept = new LethalSuspects("", KEEP);
        kept.add(found("csp_WoGGGuard", "1a2b3c4d"), NOW);
        // The user went back to a configuration whose package has a working class of that name.
        assertFalse(kept.take("csp_WoGGGuard", "99999999", NOW + 1_000));
        assertFalse(kept.take("csp_Other", "1a2b3c4d", NOW + 1_000));
        assertTrue(kept.take("csp_WoGGGuard", "1a2b3c4d", NOW + 2_000));
    }

    @Test
    public void aClassBeingMadeFromTwoPackagesAtOnceIsASuspectInBoth() {
        LethalSuspects kept = new LethalSuspects("", KEEP);
        kept.add(found("csp_WoGGGuard", "1a2b3c4d5e6f", "csp_WoGGGuard", "99999999aaaa"), NOW);
        LethalSuspects next = new LethalSuspects(kept.save(), KEEP);
        assertTrue(next.take("csp_WoGGGuard", "99999999aaaa", NOW + 1_000));
        assertTrue(next.take("csp_WoGGGuard", "1a2b3c4d5e6f", NOW + 1_000));
        assertTrue(next.isEmpty());
    }

    @Test
    public void aTrailWithoutAPackageKeyMatchesThePackageTheClassIsMetIn() {
        // Left by a build that kept no key, read by this one right after the update.
        LethalSuspects kept = new LethalSuspects("", KEEP);
        kept.add(found("csp_DouDouGuard", ""), NOW);
        LethalSuspects next = new LethalSuspects(kept.save(), KEEP);
        assertTrue(next.take("csp_DouDouGuard", "1a2b3c4d", NOW + 1_000));
        assertFalse(next.take("csp_DouDouGuard", "1a2b3c4d", NOW + 1_001));
    }

    @Test
    public void suspectsAreDroppedAfterTheKeepingTimeAndNeverPileUp() {
        LethalSuspects kept = new LethalSuspects("", KEEP);
        kept.add(found("csp_Old", "1a2b3c4d"), NOW);
        assertFalse(kept.expire(NOW + KEEP - 1));
        assertFalse(kept.take("csp_Old", "1a2b3c4d", NOW + KEEP));
        assertTrue(kept.isEmpty());
        // A clock set back does not keep one for ever.
        kept.add(found("csp_Ahead", "1a2b3c4d"), NOW);
        assertTrue(kept.expire(NOW - 1));
        for (int i = 0; i < LethalSuspects.MAX + 20; i++) kept.add(found("csp_" + i, "1a2b3c4d"), NOW);
        assertEquals(LethalSuspects.MAX, kept.save().split("\n").length);
        assertFalse(kept.take("csp_0", "1a2b3c4d", NOW));
        assertTrue(kept.take("csp_" + (LethalSuspects.MAX + 19), "1a2b3c4d", NOW));
    }

    @Test
    public void damagedLinesAndNamesThatWouldBreakTheFormatAreLeftOut() {
        LethalSuspects kept = new LethalSuspects("csp_A\t1a2b3c4d\tnotatime\n\tx\t5\ncsp_B\t1a2b3c4d\t" + NOW + "\nrubbish", KEEP);
        assertFalse(kept.take("csp_A", "1a2b3c4d", NOW));
        assertTrue(kept.take("csp_B", "1a2b3c4d", NOW));
        assertFalse(kept.add(found("csp\tX", "1a2b3c4d", "", "1a2b3c4d"), NOW));
        assertTrue(kept.isEmpty());
        assertFalse(new LethalSuspects(null, KEEP).take("csp_A", "", NOW));
    }
}
