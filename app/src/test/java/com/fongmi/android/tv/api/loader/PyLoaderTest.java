package com.fongmi.android.tv.api.loader;

import org.junit.After;
import org.junit.Test;

import java.util.concurrent.CancellationException;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public class PyLoaderTest {

    @After
    public void tearDown() {
        Thread.interrupted();
    }

    /** PythonRuntime.prepare throws it for a start whose title was left, or whose time was over. */
    @Test
    public void aStartThatWasCalledOffIsNoFailureOfTheSource() {
        assertTrue(PyLoader.calledOff(new CancellationException("Python runtime preparation cancelled")));
        assertTrue(PyLoader.calledOff(new IllegalStateException(new InterruptedException())));
        assertFalse(PyLoader.calledOff(new IllegalStateException(new java.io.IOException("404"))));
    }

    @Test
    public void whateverAnInterruptedStartThrowsIsNot() {
        Thread.currentThread().interrupt();
        assertTrue(PyLoader.calledOff(new RuntimeException("cut short")));
    }
}
