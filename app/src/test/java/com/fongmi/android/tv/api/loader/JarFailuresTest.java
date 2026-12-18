package com.fongmi.android.tv.api.loader;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;

import org.junit.Test;

public class JarFailuresTest {

    @Test
    public void aFailedPackageAnswersForAMinuteThenIsAskedAgain() {
        JarFailures failures = new JarFailures();
        RuntimeException failure = new IllegalStateException("源插件下载失败");
        assertNull(failures.recent("a", 1_000));
        assertEquals(0, failures.failed("a", 1_000, failure));
        assertSame(failure, failures.recent("a", 1_001));
        assertSame(failure, failures.recent("a", 1_000 + JarFailures.RETRY_MS - 1));
        assertNull(failures.recent("b", 1_001));
        assertNull(failures.recent("a", 1_000 + JarFailures.RETRY_MS));
        RuntimeException again = new IllegalStateException("again");
        assertEquals(2, failures.failed("a", 70_000, again));
        assertSame(again, failures.recent("a", 70_001));
        assertEquals(1, failures.loaded("a"));
        assertNull(failures.recent("a", 70_002));
    }

    @Test
    public void aClockGoingBackDoesNotHoldThePackage() {
        JarFailures failures = new JarFailures();
        failures.failed("a", 50_000, new IllegalStateException());
        assertNull(failures.recent("a", 49_999));
    }

    @Test
    public void clearingAsksEveryPackageAgain() {
        JarFailures failures = new JarFailures();
        failures.failed("a", 1_000, new IllegalStateException());
        failures.clear();
        assertNull(failures.recent("a", 1_001));
        assertEquals(0, failures.loaded("a"));
    }
}
