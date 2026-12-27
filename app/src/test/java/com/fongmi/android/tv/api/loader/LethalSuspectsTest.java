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

    /** Met in this package: true, once, when it is the one that ended a process. */
    private static boolean take(LethalSuspects kept, String api, String pack, long now) {
        return kept.refuses(api, pack, "", "the whole hash", MissingClasses.forEachPackage("", KEEP), now, saved -> { }, saved -> { });
    }

    @Test
    public void theSkipIsWrittenBeforeTheSuspectIsTakenOffForEachPackageOfTheClass() {
        LethalSuspects kept = new LethalSuspects("", KEEP);
        MissingClasses skipped = MissingClasses.forEachPackage("", KEEP);
        kept.add(found("csp_X", "aaaaaaaaaaaa", "csp_X", "bbbbbbbbbbbb"), NOW);
        List<String> written = new ArrayList<>();
        for (String pack : List.of("aaaaaaaaaaaa", "bbbbbbbbbbbb"))
            assertTrue(kept.refuses("csp_X", pack, "", pack + "-whole", skipped, NOW + 1, saved -> written.add("skip " + saved.split("\n").length), saved -> written.add("suspects " + saved)));
        assertEquals(List.of("skip 1", "suspects csp_X\tbbbbbbbbbbbb\t" + NOW, "skip 2", "suspects "), written);
        // Both stay out, in this process and in the next; the class of a third package is made.
        LethalSuspects none = new LethalSuspects(kept.save(), KEEP);
        MissingClasses next = MissingClasses.forEachPackage(skipped.save(), KEEP);
        for (String pack : List.of("aaaaaaaaaaaa", "bbbbbbbbbbbb")) assertTrue(none.refuses("csp_X", pack, "", pack + "-whole", next, NOW + 2, saved -> written.add("again"), saved -> written.add("again")));
        assertFalse(none.refuses("csp_X", "cccccccccccc", "", "cccccccccccc-whole", next, NOW + 2, saved -> written.add("again"), saved -> written.add("again")));
        assertEquals(4, written.size());
    }

    @Test
    public void aSuspectOfAnOlderBuildIsKnownByThePackagesAddress() {
        LethalSuspects kept = new LethalSuspects("csp_X\t1a2b3c4d\t" + NOW, KEEP);
        MissingClasses skipped = MissingClasses.forEachPackage("", KEEP);
        assertTrue(kept.refuses("csp_X", "aaaaaaaaaaaa", "1a2b3c4d", "whole", skipped, NOW + 1, saved -> { }, saved -> { }));
        assertTrue(kept.isEmpty());
        assertTrue(skipped.known("csp_X", "whole", NOW + 2));
    }

    /** Nothing to know the package by at the next launch: the class is left out here and stays a suspect. */
    @Test
    public void aSuspectWhosePackageCannotBeReadIsNotForgotten() {
        LethalSuspects kept = new LethalSuspects("", KEEP);
        kept.add(found("csp_X", ""), NOW);
        MissingClasses skipped = MissingClasses.forEachPackage("", KEEP);
        assertTrue(kept.refuses("csp_X", "", "", "", skipped, NOW + 1, saved -> { throw new AssertionError(); }, saved -> { throw new AssertionError(); }));
        assertFalse(kept.isEmpty());
    }

    @Test
    public void aSuspectTheNextLaunchDoesNotComeToIsStillOneTheLaunchAfter() {
        // The phone of 2026-12-04: csp_WoGGGuard ended the process, the next launch died on another class first.
        LethalSuspects first = new LethalSuspects("", KEEP);
        assertTrue(first.add(found("csp_WoGGGuard", "1a2b3c4d"), NOW));
        LethalSuspects second = new LethalSuspects(first.save(), KEEP);
        assertTrue(second.add(found("csp_Anime1Guard", "1a2b3c4d"), NOW + 10_000));
        LethalSuspects third = new LethalSuspects(second.save(), KEEP);
        assertTrue(take(third, "csp_WoGGGuard", "1a2b3c4d", NOW + 20_000));
        assertTrue(take(third, "csp_Anime1Guard", "1a2b3c4d", NOW + 20_000));
        // Bound to the package now (JarLoader): no longer a suspect.
        assertFalse(take(third, "csp_WoGGGuard", "1a2b3c4d", NOW + 20_001));
        assertTrue(third.isEmpty());
        assertEquals("", third.save());
    }

    @Test
    public void aClassOfTheSameNameInAnotherPackageIsNotTheSuspect() {
        LethalSuspects kept = new LethalSuspects("", KEEP);
        kept.add(found("csp_WoGGGuard", "1a2b3c4d"), NOW);
        // The user went back to a configuration whose package has a working class of that name.
        assertFalse(take(kept, "csp_WoGGGuard", "99999999", NOW + 1_000));
        assertFalse(take(kept, "csp_Other", "1a2b3c4d", NOW + 1_000));
        assertTrue(take(kept, "csp_WoGGGuard", "1a2b3c4d", NOW + 2_000));
    }

    @Test
    public void aClassBeingMadeFromTwoPackagesAtOnceIsASuspectInBoth() {
        LethalSuspects kept = new LethalSuspects("", KEEP);
        kept.add(found("csp_WoGGGuard", "1a2b3c4d5e6f", "csp_WoGGGuard", "99999999aaaa"), NOW);
        LethalSuspects next = new LethalSuspects(kept.save(), KEEP);
        assertTrue(take(next, "csp_WoGGGuard", "99999999aaaa", NOW + 1_000));
        assertTrue(take(next, "csp_WoGGGuard", "1a2b3c4d5e6f", NOW + 1_000));
        assertTrue(next.isEmpty());
    }

    @Test
    public void aTrailWithoutAPackageKeyMatchesThePackageTheClassIsMetIn() {
        // Left by a build that kept no key, read by this one right after the update.
        LethalSuspects kept = new LethalSuspects("", KEEP);
        kept.add(found("csp_DouDouGuard", ""), NOW);
        LethalSuspects next = new LethalSuspects(kept.save(), KEEP);
        assertTrue(take(next, "csp_DouDouGuard", "1a2b3c4d", NOW + 1_000));
        assertFalse(take(next, "csp_DouDouGuard", "1a2b3c4d", NOW + 1_001));
    }

    @Test
    public void suspectsAreDroppedAfterTheKeepingTimeAndNeverPileUp() {
        LethalSuspects kept = new LethalSuspects("", KEEP);
        kept.add(found("csp_Old", "1a2b3c4d"), NOW);
        assertFalse(kept.expire(NOW + KEEP - 1));
        assertFalse(take(kept, "csp_Old", "1a2b3c4d", NOW + KEEP));
        assertTrue(kept.isEmpty());
        // A clock set back does not keep one for ever.
        kept.add(found("csp_Ahead", "1a2b3c4d"), NOW);
        assertTrue(kept.expire(NOW - 1));
        for (int i = 0; i < LethalSuspects.MAX + 20; i++) kept.add(found("csp_" + i, "1a2b3c4d"), NOW);
        assertEquals(LethalSuspects.MAX, kept.save().split("\n").length);
        assertFalse(take(kept, "csp_0", "1a2b3c4d", NOW));
        assertTrue(take(kept, "csp_" + (LethalSuspects.MAX + 19), "1a2b3c4d", NOW));
    }

    @Test
    public void damagedLinesAndNamesThatWouldBreakTheFormatAreLeftOut() {
        LethalSuspects kept = new LethalSuspects("csp_A\t1a2b3c4d\tnotatime\n\tx\t5\ncsp_B\t1a2b3c4d\t" + NOW + "\nrubbish", KEEP);
        assertFalse(take(kept, "csp_A", "1a2b3c4d", NOW));
        assertTrue(take(kept, "csp_B", "1a2b3c4d", NOW));
        assertFalse(kept.add(found("csp\tX", "1a2b3c4d", "", "1a2b3c4d"), NOW));
        assertTrue(kept.isEmpty());
        assertFalse(take(new LethalSuspects(null, KEEP), "csp_A", "", NOW));
    }
}
