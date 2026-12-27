package com.fongmi.android.tv.diagnostics;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

public class LogSummaryTest {

    @Test
    public void countsWhatALogHolds() {
        LogSummary summary = new LogSummary();
        summary.add("2026-12-17T01:00:00Z\tapp_start\t3.7.4/leanback");
        summary.add("2026-12-17T01:00:01Z\tprocess_exit\ttime=1 reason=6 status=0");
        summary.add("2026-12-17T01:00:02Z\tconfig_load\ttype=vod ms=900 outcome=Unusable kind=http_404 stage=fetch parts=fetch:900");
        summary.add("2026-12-17T01:00:03Z\tconfig_load\ttype=live ms=900 outcome=Unusable kind=dns");
        summary.add("2026-12-17T01:00:04Z\tconfig_load\ttype=vod ms=300 outcome=ok saved=false");
        summary.add("2026-12-17T01:00:05Z\tuncaught\tjava.lang.IllegalStateException: secret words at a.b(c)");
        summary.add("2026-12-17T01:00:06Z\tlog_upload\toutcome=SSLHandshakeException receiver=r2 bytes=10 sent=5 ms=40");
        summary.add("2026-12-17T01:00:07Z\tlog_upload\toutcome=ok receiver=aliyun bytes=10 sent=5 ms=400");
        summary.add("2026-12-17T01:00:08Z\tauto_upload\tok reasons=crash,anr attempt=1");
        summary.add("2026-12-17T01:00:08Z\tplayback_error\tERROR_CODE_IO_UNSPECIFIED engine=exo");
        summary.add("2026-12-17T01:00:08Z\tplayback_gave_up\treason=limit ms=15000");
        summary.add("2026-12-17T01:00:08Z\tplayback_gave_up\treason=parse");
        summary.add("no tabs at all");
        List<String> lines = summary.lines("NOW");
        assertEquals(6, lines.size());
        for (String line : lines) assertTrue(line.startsWith("NOW\tupload_summary\t"));
        assertTrue(lines.get(0).contains("from=2026-12-17T01:00:00Z to=2026-12-17T01:00:08Z lines=12 starts=1 versions=3.7.4:1"));
        assertTrue(lines.get(2).contains("uncaught=1 native=0 signal=0 anr=1 exits=reason6:1 last=IllegalStateException"));
        assertFalse(lines.get(2).contains("secret"));
        assertTrue(lines.get(3).contains("config ok=1 failed=1 paused=0 kinds=http_404:1 stages=fetch:1"));
        assertTrue(lines.get(4).contains(" errors=1 gave_up=2 retries=0 "));
        assertTrue(lines.get(5).contains("uploads=r2_fail:1,aliyun_ok:1 auto=crash:1,anr:1"));
    }

    /** Of the crashes the system has no record of only the signal is known (PluginDeaths): they are counted by themselves. */
    @Test
    public void crashesKnownByTheirSignalOnlyAreCountedApart() {
        LogSummary summary = new LogSummary();
        summary.add("2026-12-26T01:00:00Z\tnative_crash\tsig=SIGABRT/SI_TKILL frames=libart.so!abort abort=JNI kind=signal");
        summary.add("2026-12-26T01:00:01Z\tnative_crash\tkind=signal sig=SIGSEGV");
        summary.add("2026-12-26T01:00:02Z\tnative_crash\tkind=signal sig=SIGTRAP");
        assertTrue(summary.lines("NOW").get(2).contains(" native=1 signal=2 anr=0 exits=none last=native"));
    }

    /** The receiver has the batch, only the copy here was not deleted (outcome=ok_uncleared, 2026-12-23). */
    @Test
    public void anUploadThatCouldNotBeClearedHereIsNoFailure() {
        LogSummary summary = new LogSummary();
        summary.add("2026-12-23T01:00:00Z\tlog_upload\toutcome=ok_uncleared receiver=r2 bytes=10 sent=5 ms=40");
        assertTrue(summary.lines("NOW").get(5).contains("uploads=r2_ok:1 "));
    }

    @Test
    public void topKeepsTheMostAndSaysHowManyWereLeft() {
        Map<String, Integer> counts = new LinkedHashMap<>();
        counts.put("a", 1);
        counts.put("b", 5);
        counts.put("c", 2);
        assertEquals("b:5,c:2,+1", LogSummary.top(counts, 2));
        assertEquals("none", LogSummary.top(new LinkedHashMap<>(), 3));
    }
}
