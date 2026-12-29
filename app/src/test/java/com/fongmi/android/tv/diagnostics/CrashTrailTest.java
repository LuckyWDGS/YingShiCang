package com.fongmi.android.tv.diagnostics;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.nio.charset.StandardCharsets;

public class CrashTrailTest {

    @Rule
    public TemporaryFolder folder = new TemporaryFolder();

    private static String keptNative(java.io.File file) throws java.io.IOException {
        byte[] bytes = java.nio.file.Files.readAllBytes(file.toPath());
        return CrashTrail.decodeNative(java.util.Arrays.copyOfRange(bytes, CrashTrail.SIZE, bytes.length));
    }

    private static byte[] stored(String text) {
        byte[] bytes = text.getBytes(StandardCharsets.UTF_8), file = new byte[CrashTrail.SIZE];
        file[0] = (byte) (bytes.length >> 8);
        file[1] = (byte) bytes.length;
        System.arraycopy(bytes, 0, file, 2, bytes.length);
        return file;
    }

    @Test
    public void callsStillRunningAreNamedWithTheirAgeWhenTheProcessDied() {
        CrashTrail.State state = new CrashTrail.State();
        state.screen("VideoActivity");
        long search = state.begin("csp_AiNewMuOuGuard.search", 1_000);
        long player = state.begin("csp_AiNewMuOuGuard.player", 9_000);
        state.end(search);
        state.begin("proxy.media", 9_500);
        String left = CrashTrail.decode(stored(state.encode(9_600)));
        assertEquals("idle=400ms screen=VideoActivity calls=2 csp_AiNewMuOuGuard.player:1000ms,proxy.media:500ms trim=none",
                CrashTrail.describe(left, 10_000));
        assertTrue(state.end(player));
        assertFalse(state.end(player));
    }

    @Test
    public void aSourceClassBeingCreatedIsNamedAmongTheCallsLeft() {
        CrashTrail.State state = new CrashTrail.State();
        state.screen("CollectActivity");
        state.begin("csp_Dm84.search", 1_000);
        state.begin("csp_ZhaozyGuard" + CrashTrail.CREATING, 9_000);
        long done = state.begin("csp_Star" + CrashTrail.CREATING, 9_100);
        state.end(done);
        String left = CrashTrail.decode(stored(state.encode(9_200)));
        assertEquals(java.util.List.of(new CrashTrail.Creating("csp_ZhaozyGuard", "")), CrashTrail.creating(left));
        assertEquals(9_200, CrashTrail.writtenAt(left));
        assertEquals("idle=0ms screen=CollectActivity calls=2 csp_Dm84.search:8200ms,csp_ZhaozyGuard.new:200ms trim=none",
                CrashTrail.describe(left, 9_200));
    }

    @Test
    public void aPackagesStartUpNamesTheFileThatWasLoaded() {
        CrashTrail.State state = new CrashTrail.State();
        state.screen("HomeActivity");
        state.begin(CrashTrail.ENTRY, "1a2b3c4d5e6f", 8_900);
        state.begin("csp_WoGGGuard" + CrashTrail.CREATING, "1a2b3c4d5e6f", 9_000);
        // The same class of another package, made at the same time.
        state.begin("csp_WoGGGuard" + CrashTrail.CREATING, "0f0f0f0f0f0f", 9_020);
        state.begin("csp_SaoHuo.init", "0f0f0f0f0f0f", 9_050);
        // The file could not be read, or a name with nothing usable in it.
        state.begin("csp_Bare" + CrashTrail.CREATING, " \t#@", 9_100);
        String left = CrashTrail.decode(stored(state.encode(9_200)));
        assertEquals(java.util.List.of(new CrashTrail.Creating("csp_WoGGGuard", "1a2b3c4d5e6f"),
                new CrashTrail.Creating("csp_WoGGGuard", "0f0f0f0f0f0f"), new CrashTrail.Creating("csp_Bare", "")), CrashTrail.creating(left));
        assertEquals("idle=0ms screen=HomeActivity calls=5 jar.init#1a2b3c4d5e6f:300ms,csp_WoGGGuard.new#1a2b3c4d5e6f:200ms,"
                + "csp_WoGGGuard.new#0f0f0f0f0f0f:180ms,csp_SaoHuo.init#0f0f0f0f0f0f:150ms,csp_Bare.new:100ms trim=none", CrashTrail.describe(left, 9_200));
    }

    /** Up to 3.8.1 the eight characters were made from the package's address: for the next launch, never for the log. */
    @Test
    public void theAddressKeyOfAnOlderBuildIsReadButNotTold() {
        String left = CrashTrail.decode(stored("at=9200 screen=HomeActivity calls=2 mem=none csp_WoGGGuard.new#1a2b3c4d@9000,csp_Old.new@9050"));
        assertEquals(java.util.List.of(new CrashTrail.Creating("csp_WoGGGuard", "1a2b3c4d"), new CrashTrail.Creating("csp_Old", "")), CrashTrail.creating(left));
        assertEquals("idle=0ms screen=HomeActivity calls=2 csp_WoGGGuard.new:200ms,csp_Old.new:150ms trim=none", CrashTrail.describe(left, 9_200));
    }

    @Test
    public void nothingIsBeingCreatedInAnIdleOrUnreadableTrail() {
        CrashTrail.State state = new CrashTrail.State();
        state.screen("HomeActivity");
        assertTrue(CrashTrail.creating(state.encode(1_000)).isEmpty());
        state.begin("csp_Dm84.search", 1_000);
        state.begin("jar.init", 1_000);
        assertTrue(CrashTrail.creating(state.encode(1_000)).isEmpty());
        assertTrue(CrashTrail.creating("").isEmpty());
        assertTrue(CrashTrail.creating("at=1 screen=Home calls=1 mem=none csp_X.new@").isEmpty());
        assertTrue(CrashTrail.creating("at=1 screen=Home calls=0 mem=none load=212/3480@1").isEmpty());
        assertTrue(CrashTrail.creating("at=1 screen=Home calls=0 mem=15/180@1").isEmpty());
        assertEquals(-1, CrashTrail.writtenAt("nonsense"));
    }

    /** The process died while the trail was written: the start of the new text, then the end of the old one. */
    @Test
    public void anEntryNobodyWroteIsNone() {
        String left = CrashTrail.decode(stored("at=9200 screen=HomeActivity calls=5 mem=none csp_A.new@-9000,csp_E.new#@9000,csp_B.new#csp_Wo@9000,csp_C.new#1A2b@9000,csp_D.new#1a2b3c4d5e6f@9000"));
        assertEquals(java.util.List.of(new CrashTrail.Creating("csp_D", "1a2b3c4d5e6f")), CrashTrail.creating(left));
        assertEquals("idle=0ms screen=HomeActivity calls=5 csp_D.new#1a2b3c4d5e6f:200ms trim=none", CrashTrail.describe(left, 9_200));
    }

    @Test
    public void anIdleScreenIsStillAnAnswer() {
        CrashTrail.State state = new CrashTrail.State();
        state.screen("HomeActivity");
        assertEquals("idle=67000ms screen=HomeActivity calls=0 trim=none", CrashTrail.describe(state.encode(1_000), 68_000));
        assertFalse(state.screen("HomeActivity"));
    }

    @Test
    public void onlyTheNewestCallsAreListedButAllAreCounted() {
        CrashTrail.State state = new CrashTrail.State();
        for (int i = 0; i < 70; i++) state.begin("csp_S" + i + ".search", 1_000 + i);
        String encoded = state.encode(2_000);
        assertTrue(encoded.getBytes(StandardCharsets.UTF_8).length < CrashTrail.SIZE - 2);
        assertTrue(encoded.startsWith("at=2000 screen= calls=70 mem=none csp_S62.search@1062,"));
        assertTrue(encoded.endsWith(",csp_S69.search@1069"));
    }

    /** A search starts dozens of calls within the moment a class is being made. */
    @Test
    public void aPackageStartingUpStaysListedWhateverBeganAfterIt() {
        CrashTrail.State state = new CrashTrail.State();
        state.begin("csp_Early.player", 900);
        state.begin(CrashTrail.ENTRY, "0f0f0f0f0f0f", 950);
        state.begin("csp_DouDouGuard" + CrashTrail.CREATING, "1a2b3c4d5e6f", 1_000);
        for (int i = 0; i < 30; i++) state.begin("csp_S" + i + ".search", 1_001 + i);
        String encoded = state.encode(2_000);
        assertTrue(encoded, encoded.startsWith("at=2000 screen= calls=33 mem=none jar.init#0f0f0f0f0f0f@950,csp_DouDouGuard.new#1a2b3c4d5e6f@1000,csp_S24.search@1025,"));
        assertTrue(encoded, encoded.endsWith(",csp_S29.search@1030"));
        assertEquals(java.util.List.of(new CrashTrail.Creating("csp_DouDouGuard", "1a2b3c4d5e6f")), CrashTrail.creating(encoded));
        // More of them than there is room for: the newest.
        for (int i = 0; i < 40; i++) state.begin("csp_" + "N".repeat(40) + i + CrashTrail.CREATING, "1a2b3c4d5e6f", 1_800_000_000_000L + i);
        state.load("1024/104857", 1_800_000_000_000L);
        state.memory("15", 10_000, 1_800_000_000_000L);
        encoded = state.encode(1_800_000_000_100L);
        assertEquals(encoded, CrashTrail.decode(stored(encoded)));
        assertTrue(encoded.getBytes(StandardCharsets.UTF_8).length < CrashTrail.SIZE - 2);
        assertTrue(encoded, encoded.endsWith("@1800000000039"));
    }

    @Test
    public void theThreadsAndTheAddressSpaceAreToldWithTheirAge() {
        CrashTrail.State state = new CrashTrail.State();
        state.screen("CollectActivity");
        state.memory("15", 95, 7_000);
        state.load("212/3480", 7_200);
        state.begin("js.search", 7_500);
        assertEquals("idle=1000ms screen=CollectActivity calls=1 js.search:1500ms trim=15:2000ms avail=95MB threads=212:1800ms vm=3480MB",
                CrashTrail.describe(CrashTrail.decode(stored(state.encode(8_000))), 9_000));
        // Not readable at the last look (no open file or no memory left): the last numbers are what there is, with their age.
        state.load("", 8_100);
        assertEquals("idle=0ms screen=CollectActivity calls=1 js.search:600ms trim=15:1100ms avail=95MB threads=212:900ms vm=3480MB", CrashTrail.describe(state.encode(8_100), -1));
        assertEquals("idle=0ms screen=A calls=0 trim=none", CrashTrail.describe("at=5 screen=A calls=0 mem=none load=bad", -1));
    }

    @Test
    public void namesCarryNoAddressesOrTitles() {
        CrashTrail.State state = new CrashTrail.State();
        state.begin("https://example.com/a b?x=1 片名", 5);
        assertEquals("at=9 screen= calls=1 mem=none httpsexample.comabx1@5", state.encode(9));
    }

    @Test
    public void aTornOrEmptyFileSaysNothing() {
        assertEquals("", CrashTrail.decode(new byte[CrashTrail.SIZE]));
        assertEquals("", CrashTrail.decode(stored("at=12 scr")));
        byte[] wrongLength = stored("at=1 screen=A calls=0");
        wrongLength[0] = 0x7f;
        assertEquals("", CrashTrail.decode(wrongLength));
        assertEquals("", CrashTrail.describe("", 5));
        // A clock set back between the write and the exit record gives no negative ages.
        assertEquals("idle=0ms screen=A calls=1 x:0ms", CrashTrail.describe("at=900 screen=A calls=1 x@800", 100));
        // No exit record (before Android 11): ages count to the last change.
        assertEquals("idle=0ms screen=A calls=1 x:100ms", CrashTrail.describe("at=900 screen=A calls=1 x@800", -1));
    }

    @Test
    public void theNextProcessReadsWhatTheLastOneLeft() throws Exception {
        java.io.File file = folder.newFile("trail");
        byte[] both = java.util.Arrays.copyOf(stored("at=1000 screen=LiveActivity calls=1 csp_A.detail@400"), CrashTrail.SIZE + CrashTrail.NATIVE_SIZE);
        System.arraycopy(stored("at=900 kernel=linker64:11 chain=none whole"), 0, both, CrashTrail.SIZE, 100);
        java.nio.file.Files.write(file.toPath(), both);
        CrashTrail.install(file);
        assertEquals("look=600ms kernel=linker64:11 chain=none", CrashTrail.leftNative(1_500));
        // No exit record: to the trail's last change, at 1000.
        assertEquals("look=100ms kernel=linker64:11 chain=none", CrashTrail.leftNative(-1));
        // This process has not looked yet, and the next one must not take the last one's for its own.
        assertEquals("", keptNative(file));
        CrashTrail.nativeState("kernel=linker64:4;libsigchain.so:11 chain=default:11 blocked=0 libs=2:a.so,b.so own=0 anon=0/0KB", 7_000);
        assertEquals("at=7000 kernel=linker64:4;libsigchain.so:11 chain=default:11 blocked=0 libs=2:a.so,b.so own=0 anon=0/0KB whole", keptNative(file));
        // Longer than its place: the end is missing, so it is none.
        CrashTrail.nativeState("kernel=" + "x".repeat(5_000), 8_000);
        assertEquals("", keptNative(file));
        assertEquals("idle=500ms screen=LiveActivity calls=1 csp_A.detail:1100ms", CrashTrail.left(1_500));
        assertTrue(CrashTrail.leftCalls());
        long token = CrashTrail.begin("csp_B.player");
        byte[] now = java.nio.file.Files.readAllBytes(file.toPath());
        // load= where the system has /proc (the checks on GitHub), nothing on Windows.
        assertTrue(CrashTrail.decode(now).matches(".* calls=1 mem=none( load=\\d+/\\d+@\\d+)? csp_B.player@\\d+"));
        CrashTrail.end(token);
        assertTrue(kept(file).matches(".* calls=0 mem=none( load=\\S+)?"));
        CrashTrail.memory("15", 180);
        assertTrue(kept(file).matches(".* calls=0 mem=15/180@\\d+( load=\\S+)?"));
        // A configuration load that ends the process before any plugin call is told by the next launch as well.
        StartupGuard.loading(true);
        assertTrue(kept(file), kept(file).matches(".* calls=1 .*config\\.load@\\d+"));
        // A catalog loading its line, which fails: one load at a time, and none afterwards.
        StartupGuard.loading(true);
        assertTrue(kept(file), kept(file).matches(".* calls=1 .*config\\.load@\\d+"));
        StartupGuard.failed();
        assertTrue(kept(file), kept(file).contains(" calls=0 "));
        // A load that is replaced ends after the new one began: the new one stays on the trail.
        java.util.concurrent.CountDownLatch began = new java.util.concurrent.CountDownLatch(1), replaced = new java.util.concurrent.CountDownLatch(1);
        Thread older = new Thread(() -> {
            StartupGuard.loading(true);
            began.countDown();
            try {
                replaced.await();
            } catch (InterruptedException ignored) {
            }
            StartupGuard.failed();
        });
        older.start();
        began.await();
        StartupGuard.loading(false);
        replaced.countDown();
        older.join();
        assertTrue(kept(file), kept(file).matches(".* calls=1 .*config\\.load@\\d+"));
        StartupGuard.failed();
        assertTrue(kept(file), kept(file).contains(" calls=0 "));
    }

    private static String kept(java.io.File file) throws Exception {
        return CrashTrail.decode(java.nio.file.Files.readAllBytes(file.toPath()));
    }

    @Test
    public void theLastMemoryWarningIsToldWithItsAge() {
        CrashTrail.State state = new CrashTrail.State();
        state.screen("VideoActivity");
        state.memory("10", 240, 2_000);
        state.memory("15", 95, 7_000);
        state.begin("js.search", 7_500);
        String left = CrashTrail.decode(stored(state.encode(8_000)));
        assertEquals("idle=1000ms screen=VideoActivity calls=1 js.search:1500ms trim=15:2000ms avail=95MB",
                CrashTrail.describe(left, 9_000));
        // Before Android 11 the ages count to the last change.
        assertEquals("idle=0ms screen=VideoActivity calls=1 js.search:500ms trim=15:1000ms avail=95MB",
                CrashTrail.describe(left, -1));
        assertEquals("idle=0ms screen=A calls=0 trim=low:0ms avail=-1MB", CrashTrail.describe("at=5 screen=A calls=0 mem=low/-1@5", -1));
    }

    @Test
    public void aTrailFromTheVersionBeforeStillReads() {
        // Written before the memory field existed: nothing is said about memory.
        assertEquals("idle=0ms screen=A calls=1 x:100ms", CrashTrail.describe(CrashTrail.decode(stored("at=900 screen=A calls=1 x@800")), -1));
        assertEquals("idle=0ms screen=A calls=1 x:100ms", CrashTrail.describe("at=900 screen=A calls=1 mem=bad x@800", -1));
    }

    @Test
    public void whetherAPageWasInFrontIsToldAndNoOlderTrailIsRefused() {
        CrashTrail.State state = new CrashTrail.State();
        assertFalse(CrashTrail.inFront(state.encode(900)));
        state.screen("CollectActivity");
        assertTrue(CrashTrail.inFront(state.encode(1_000)));
        state.away(2_000);
        state.begin("csp_A.search", 2_500);
        String left = CrashTrail.decode(stored(state.encode(3_000)));
        assertFalse(CrashTrail.inFront(left));
        assertEquals("idle=1000ms screen=CollectActivity calls=1 csp_A.search:1500ms trim=none away=2000ms", CrashTrail.describe(left, 4_000));
        // The same page again: it is in front once more.
        assertTrue(state.screen("CollectActivity"));
        assertTrue(CrashTrail.inFront(state.encode(3_100)));
        assertFalse(state.screen("CollectActivity"));
        // As 3.9.1 wrote it, and nothing at all.
        assertTrue(CrashTrail.inFront("at=5 screen=VideoActivity calls=0 mem=none load=212/3480@5"));
        assertFalse(CrashTrail.inFront(""));
        state.away(3_200);
        state.end(1);
        assertTrue(CrashTrail.creating(state.encode(3_300)).isEmpty());
    }

    /** The new text over the end of a longer old one: the number would not fit a long, and the next start ended over it (2026-12-28). */
    @Test
    public void aTimeRunningIntoTheTextBeforeItIsNoTrail() {
        String cut = "at=1766900004933 screen=HomeActivity calls=1 mem=none load=130/1821@1766900004933 away=1766900003638176690000210817669000012450";
        assertEquals("", CrashTrail.describe(cut, -1));
        assertEquals(-1, CrashTrail.writtenAt(cut));
        assertFalse(CrashTrail.inFront(cut));
        assertEquals("", CrashTrail.describeNative("at=17669000049331766900004933 kernel=a:1 whole", -1, 5));
        String whole = cut.substring(0, cut.indexOf(" away=")) + " away=1766900003638";
        assertTrue(CrashTrail.describe(whole, -1).endsWith(" away=1295ms"));
    }

    /** A package's own start-up is looked at without a pause (NativeWatch.packageStarts). */
    @Test
    public void aPackagesEntryIsToldFromOtherCalls() {
        CrashTrail.State state = new CrashTrail.State();
        assertTrue(state.isEntry(state.begin(CrashTrail.ENTRY, "1a2b3c4d5e6f", 1)));
        assertTrue(state.isEntry(state.begin(CrashTrail.ENTRY, 1)));
        assertFalse(state.isEntry(state.begin("jar.initial", 1)));
        assertFalse(state.isEntry(99));
    }

    @Test
    public void theLastLookAtTheLibrariesIsToldWithItsAge() {
        String state = "at=9000 kernel=linker64:4,5;libsigchain.so:11 chain=default:11 blocked=0 libs=1:.wexlib1a.so own=0 anon=2/40KB", whole = state + " whole";
        assertEquals(whole, CrashTrail.decodeNative(stored(whole)));
        assertEquals("look=500ms " + state.substring(8), CrashTrail.describeNative(whole, 9_500, 9_100));
        assertEquals("look=100ms " + state.substring(8), CrashTrail.describeNative(whole, -1, 9_100));
        assertEquals("look=0ms " + state.substring(8), CrashTrail.describeNative(whole, -1, 8_000));
        // The crash cut the writing short; and a record of an ending before the look is another process's.
        assertEquals("", CrashTrail.decodeNative(stored(state)));
        String trail = "at=9500 screen=VideoActivity calls=0 mem=none";
        assertTrue(CrashTrail.endedAt(9_600, trail, whole));
        // The system notes a Java crash first, and other threads go on for a moment.
        assertTrue(CrashTrail.endedAt(9_000, trail, whole));
        assertFalse(CrashTrail.endedAt(8_400, trail, whole));
        // The state is newer than the trail: the same answer for both, or it would be told nowhere (astra, 2026-12-28).
        assertFalse(CrashTrail.endedAt(9_600, trail, whole.replace("at=9000", "at=19900")));
        assertTrue(CrashTrail.endedAt(5, "", ""));
        assertEquals("", CrashTrail.decodeNative(new byte[CrashTrail.NATIVE_SIZE]));
        assertEquals("", CrashTrail.describeNative("", 9_500, 9_500));
    }
}
