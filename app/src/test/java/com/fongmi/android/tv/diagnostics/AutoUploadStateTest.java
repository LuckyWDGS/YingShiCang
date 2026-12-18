package com.fongmi.android.tv.diagnostics;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.util.Set;

public class AutoUploadStateTest {

    @Test
    public void theCrashMarkerOfOlderVersionsIsACrash() {
        AutoUploadState.Pending pending = AutoUploadState.parse("2");
        assertEquals(2, pending.attempts());
        assertEquals(Set.of(AutoUploadState.CRASH), pending.reasons());
        assertEquals(Set.of(AutoUploadState.CRASH), AutoUploadState.parse("garbage").reasons());
    }

    @Test
    public void reasonsAddUpAndEachFailureStartsTheAttemptsAgain() {
        String marker = AutoUploadState.add("", AutoUploadState.ANR);
        assertEquals("0 anr", marker);
        marker = new AutoUploadState.Pending(2, AutoUploadState.parse(marker).reasons()).format();
        marker = AutoUploadState.add(marker, AutoUploadState.LOW_MEMORY);
        assertEquals("0 anr,low_memory", marker);
        assertEquals("0 anr,low_memory", AutoUploadState.add(marker, "made_up"));
        assertEquals("0 anr,low_memory", AutoUploadState.add(marker, AutoUploadState.ANR));
    }

    @Test
    public void eachReasonGoesUpOnceADay() {
        AutoUploadState.Ledger ledger = AutoUploadState.ledger("2026-12-17 1 crash", "2026-12-17");
        AutoUploadState.Pending pending = AutoUploadState.parse("0 crash,anr");
        assertEquals(Set.of(AutoUploadState.ANR), AutoUploadState.due(pending, ledger));
        ledger = AutoUploadState.sent(ledger, AutoUploadState.due(pending, ledger));
        assertEquals("2026-12-17 2 crash,anr", ledger.format());
        assertTrue(AutoUploadState.due(pending, ledger).isEmpty());
    }

    @Test
    public void anotherDayStartsFromNothing() {
        AutoUploadState.Ledger ledger = AutoUploadState.ledger("2026-12-16 3 crash,anr,low_memory", "2026-12-17");
        assertEquals(0, ledger.count());
        assertTrue(ledger.reasons().isEmpty());
        assertEquals(0, AutoUploadState.ledger("2026-12-17 x crash", "2026-12-17").count());
        assertEquals(0, AutoUploadState.ledger(null, "2026-12-17").count());
    }
}
