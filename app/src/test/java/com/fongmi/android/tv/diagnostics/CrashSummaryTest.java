package com.fongmi.android.tv.diagnostics;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

public class CrashSummaryTest {

    @Test
    public void includesTopFramesAndCauseChain() {
        IllegalStateException error = new IllegalStateException("outer", new java.io.IOException("inner"));
        String summary = DiagnosticLog.crashSummary(error);
        assertTrue(summary.startsWith("java.lang.IllegalStateException: outer at "));
        assertTrue(summary.contains("CrashSummaryTest.includesTopFramesAndCauseChain"));
        assertTrue(summary.contains(" | caused by java.io.IOException at "));
        assertFalse(summary, summary.contains("inner"));
    }

    /** What the runtime says of code is what a crash is found by. */
    @Test
    public void theWordsOfTheRuntimeAreKept() {
        for (Throwable error : new Throwable[]{new NullPointerException("Attempt to invoke virtual method 'int a.b.c()' on a null object reference"), new ClassCastException("a.b cannot be cast to a.c"),
                new StringIndexOutOfBoundsException("begin 0, end -1, length 4"), new ArrayIndexOutOfBoundsException("length=3; index=3"), new NegativeArraySizeException("-1"), new ArithmeticException("divide by zero"),
                new OutOfMemoryError("pthread_create (1040KB stack) failed"), new StackOverflowError("stack size 1039KB"), new NoSuchMethodError("No virtual method a()"), new UnsatisfiedLinkError("dlopen failed"),
                new NoClassDefFoundError("a.b"), new VerifyError("Rejecting class"), new ClassNotFoundException("a.b"), new NoSuchMethodException("a.b.c []"), new NoSuchFieldException("c"),
                new IllegalStateException("Fragment already added"), new SecurityException("Permission Denial"), new android.os.DeadObjectException("gone"), new android.view.WindowManager.BadTokenException("Unable to add window")})
            assertTrue(DiagnosticLog.crashSummary(error), error.getMessage() == null || DiagnosticLog.crashSummary(error).startsWith(error.getClass().getName() + ": " + error.getMessage() + " at "));
        assertTrue(DiagnosticLog.crashSummary(new NullPointerException()).startsWith("java.lang.NullPointerException at "));
    }

    /** A plugin names in it what it was looking for; a file and an address can be in it as well. */
    @Test
    public void anyOtherMessageStaysOut() {
        class Own extends IllegalStateException {
            Own(String message) { super(message); }
        }
        for (Throwable error : new Throwable[]{new RuntimeException("片名"), new java.io.IOException("片名"), new java.io.FileNotFoundException("/sdcard/片名.mp4"), new NumberFormatException("For input string: \"片名\""),
                new IllegalArgumentException("片名"), new AssertionError("片名"), new Own("片名"),
                // The runtime's own type, and the words of whoever threw it.
                new IllegalStateException("没有找到 片名"), new NullPointerException("片名"),
                // Made from its cause, an error repeats what that one says.
                new IllegalStateException(new java.io.IOException("片名")), new SecurityException(new RuntimeException(new java.io.IOException("片名"))),
                new IllegalStateException(new IllegalStateException(new java.io.IOException("片名"))), new RuntimeException("片名", new RuntimeException("片名", new RuntimeException("片名")))}) {
            String summary = DiagnosticLog.crashSummary(error);
            assertTrue(summary, summary.startsWith(error.getClass().getName() + " at "));
            assertFalse(summary, summary.contains("片名"));
        }
        assertTrue(DiagnosticLog.crashSummary(new SecurityException("Permission Denial: dat=content://media/片名 cmp=a.b/.C")).startsWith("java.lang.SecurityException: Permission Denial: dat=[url] cmp=a.b/.C at "));
    }

    private static <T extends Throwable> T thrownIn(String name, T error) {
        error.setStackTrace(new StackTraceElement[]{new StackTraceElement(name, "homeContent", "SourceFile", 12), new StackTraceElement("java.lang.Thread", "run", "Thread.java", 1012)});
        return error;
    }

    /** A plugin's own words in the runtime's type, and the runtime's words about the plugin's code. */
    @Test
    public void whatAPluginThrowsItselfStaysOut() {
        String plugin = "com.qa.spider.Titles";
        NullPointerException required = new NullPointerException("Dune");
        required.setStackTrace(new StackTraceElement[]{new StackTraceElement("java.util.Objects", "requireNonNull", "Objects.java", 259), new StackTraceElement(plugin, "homeContent", "SourceFile", 12)});
        assertFalse(DiagnosticLog.crashSummary(required).contains("Dune"));
        for (Throwable error : new Throwable[]{new IllegalStateException("Dune /sdcard/Movies/Dune.mkv"), new IllegalStateException("Expected Dune /sdcard/Movies/Dune.mkv"), new SecurityException("Dune"), new NullPointerException("Dune")}) {
            String summary = DiagnosticLog.crashSummary(thrownIn(plugin, error));
            assertTrue(summary, summary.startsWith(error.getClass().getName() + " at " + plugin));
            assertFalse(summary, summary.contains("Dune"));
            assertFalse(DiagnosticLog.crashSummary(new IllegalStateException(error)).contains("Dune"));
        }
        for (Throwable error : new Throwable[]{new NullPointerException("Attempt to invoke virtual method 'int a.b.c()' on a null object reference"), new ClassCastException("a.b cannot be cast to a.c"),
                new ArrayIndexOutOfBoundsException("length=3; index=3"), new IndexOutOfBoundsException("Index: 5, Size: 0"), new StringIndexOutOfBoundsException("begin 0, end -1, length 4"), new NoSuchMethodError("No virtual method a()")})
            assertTrue(DiagnosticLog.crashSummary(thrownIn(plugin, error)).contains(error.getMessage()));
        assertTrue(DiagnosticLog.crashSummary(thrownIn("android.app.ContextImpl", new IllegalStateException("Not allowed to start service"))).contains("Not allowed to start service"));
    }

    /** Gson says what it was given, all of it, in the runtime's own type. */
    @Test
    public void theValueGsonWasGivenStaysOut() {
        for (String json : new String[]{"\"Some Title\"", "[{\"name\":\"Some Title\",\n\"file\":\"/sdcard/a.mkv\"}]", "12345"}) {
            IllegalStateException error = assertThrows(IllegalStateException.class, () -> com.google.gson.JsonParser.parseString(json).getAsJsonObject());
            assertTrue(error.getMessage(), error.getMessage().contains(com.google.gson.JsonParser.parseString(json).toString()));
            assertTrue(DiagnosticLog.crashSummary(error).startsWith("java.lang.IllegalStateException: Not a JSON Object at "));
            assertTrue(DiagnosticLog.crashSummary(new IllegalStateException(error)).startsWith("java.lang.IllegalStateException: java.lang.IllegalStateException: Not a JSON Object at "));
        }
    }

    @Test
    public void boundsFramesAndCauseDepth() {
        Throwable error = new RuntimeException("level0");
        for (int i = 1; i <= 5; i++) error = new RuntimeException("level" + i, error);
        StackTraceElement[] frames = new StackTraceElement[40];
        for (int i = 0; i < frames.length; i++) frames[i] = new StackTraceElement("C", "m" + i, "C.java", i);
        error.setStackTrace(frames);
        String summary = DiagnosticLog.crashSummary(error);
        assertEquals(2, summary.split(" \\| caused by ").length - 1);
        assertTrue(summary.contains("C.m11(C.java:11)"));
        assertTrue(!summary.contains("C.m12(C.java:12)"));
        assertTrue(summary.contains("...28 more"));
    }
}
