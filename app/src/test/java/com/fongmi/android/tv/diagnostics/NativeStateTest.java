package com.fongmi.android.tv.diagnostics;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.ByteArrayInputStream;
import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

public class NativeStateTest {

    private static final String APP = "com.example.tv";

    @Rule
    public TemporaryFolder folder = new TemporaryFolder();

    private static List<NativeState.Code> maps(String... lines) throws IOException {
        return NativeState.code(new ByteArrayInputStream((String.join("\n", lines) + "\n").getBytes(StandardCharsets.UTF_8)));
    }

    @Test
    public void onlyWhatTheProcessorMayRunIsRead() throws IOException {
        List<NativeState.Code> code = maps(
                "7f1000-7f2000 r--p 00000000 fe:00 11    /data/app/~~a==/com.example.tv-b==/lib/arm64/libmpv.so",
                "7f2000-7f9000 r-xp 00001000 fe:00 11    /data/app/~~a==/com.example.tv-b==/lib/arm64/libmpv.so",
                "7fa000-7fb000 rwxp 00000000 00:00 0 ",
                "ffffffffff600000-ffffffffff601000 --xp 00000000 00:00 0   [vsyscall]",
                "nonsense", "x r-xp", "");
        assertEquals(List.of(new NativeState.Code(0x7f2000, 0x7f9000, true, "/data/app/~~a==/com.example.tv-b==/lib/arm64/libmpv.so"),
                new NativeState.Code(0x7fa000, 0x7fb000, true, ""), new NativeState.Code(0xffffffffff600000L, 0xffffffffff601000L, true, "[vsyscall]")), code);
        assertTrue(code.get(2).holds(0xffffffffff600010L));
        assertFalse(code.get(0).holds(0x7f9000));
    }

    /** LDPlayer translates ARM libraries: a real plugin's took five signals and was said to be gone (2026-12-28). */
    @Test
    public void aHandlerInMemoryThatIsNotMarkedAsCodeHasItsLibraryAllTheSame() throws IOException {
        String maps = "1000-2000 r--p 00000000 fe:00 1 /data/user/0/com.example.tv/files/libdanmugo.so\n2000-3000 r--p 00000000 fe:00 2 /data/x/other.so\n3000-4000 rw-p 00000000 00:00 0\n";
        List<NativeState.Code> code = NativeState.code(new ByteArrayInputStream(maps.getBytes(StandardCharsets.UTF_8)), 0x1010L, 0x3010L);
        Map<Integer, Long> set = Map.of(11, 0x1010L, 23, 0x1010L, 13, 0x3010L);
        assertEquals("kernel=default:4,5,6,7,8;libdanmugo.so:11,23;anon:13 chain=none", signals(code, set, set));
        // A list of code all the same: data is no loaded library.
        assertEquals("libs=0 own=0 anon=0/0KB", NativeState.libraries(code, APP));
    }

    /** A path is longer than the reader's line, and one line is split over two reads. */
    @Test
    public void aLongMapIsReadWhole() throws IOException {
        String[] lines = new String[3_000];
        for (int i = 0; i < lines.length; i++) lines[i] = Integer.toHexString(0x100000 + i * 16) + "-" + Integer.toHexString(0x100010 + i * 16) + (i % 3 == 0 ? " r-xp" : " rw-p") + " 00000000 fe:00 1 /data/user/0/x/lib" + i + (i == 0 ? "y".repeat(3_000) : "") + ".so";
        assertEquals(1_000, maps(lines).size());
    }

    @Test
    public void aPluginsLibrariesAreToldApartFromTheAppsOwnAndTheSystems() throws IOException {
        assertEquals("libs=6:.wexlib#*2,libdanmugo.so*2,com.google.android.webview.apk,memfd.unpacked own=5:libmpv.so,libquickjs-android-wrapper.so,chaquopy*2,libplayer.so anon=2/12KB", NativeState.libraries(maps(
                "1000-2000 r-xp 00000000 fe:00 1 /data/app/~~a==/com.example.tv-b==/lib/arm64/libmpv.so",
                "2000-3000 r-xp 00000000 fe:00 2 /data/user/0/com.example.tv/cache/.wexlibif1kvgrzb2 (deleted)",
                "3000-4000 r-xp 00002000 fe:00 2 /data/user/0/com.example.tv/cache/.wexlibif1kvgrzb2 (deleted)",
                "3800-3900 r-xp 00000000 fe:00 2 /data/user/0/com.example.tv/cache/.wexlibq0sby6zxxa",
                "4000-5000 r-xp 00000000 fe:00 3 /data/user/0/com.example.tv/files/one/libdanmugo.so",
                "5000-6000 r-xp 00000000 fe:00 4 /data/data/com.example.tv/files/two/libdanmugo.so",
                "6000-7000 r-xp 00000000 fe:00 5 /data/app/~~c==/com.google.android.webview-d==/base.apk",
                "7000-8000 r-xp 00000000 00:05 6 /memfd:unpacked (deleted)",
                "8000-9000 r-xp 00000000 fe:00 7 /data/app/com.example.tv-1/lib/arm/libquickjs-android-wrapper.so",
                "9000-a000 r-xp 00000000 fe:00 8 /data/user/0/com.example.tv/files/chaquopy/bootstrap-native/arm64-v8a/_ctypes.cpython-310.so",
                "a000-b000 r-xp 00000000 fe:00 9 /data/user/0/com.example.tv/files/chaquopy/bootstrap-native/arm64-v8a/zlib.cpython-310.so",
                "a800-a900 r-xp 00000000 fe:00 9 /mnt/expand/57f8f4bc/app/~~e==/com.example.tv-f==/lib/arm64/libplayer.so",
                "b000-c000 rwxp 00000000 00:00 0 ",
                "c000-e000 r-xp 00000000 00:00 0 [anon:thunks]",
                // The system's, and what the runtime makes itself.
                "e000-f000 r-xp 00000000 fe:00 10 /system/lib64/libc.so", "f000-10000 r-xp 00000000 fe:00 11 /apex/com.android.art/lib64/libart.so", "f000-10000 r-xp 00000000 fe:00 11 /my_product/lib64/libmaker.so",
                "10000-11000 r-xp 00000000 00:05 12 /memfd:jit-cache (deleted)", "11000-12000 r-xp 00000000 00:05 13 [anon:dalvik-jit-code-cache]",
                "12000-13000 r-xp 00000000 00:05 14 /dev/ashmem/dalvik-jit-code-cache (deleted)", "13000-14000 r-xp 00000000 00:00 0 [vdso]",
                "14000-15000 r-xp 00000000 fe:00 15 /data/app/~~a==/com.example.tv-b==/oat/arm64/base.odex",
                "15000-16000 r-xp 00000000 fe:00 16 /data/user/0/com.example.tv/files/oat/arm64/plugin.odex (deleted)"), APP));
        assertEquals("libs=0 own=0 anon=0/0KB", NativeState.libraries(List.of(), APP));
    }

    @Test
    public void aListTooLongEndsAtANameAndKeepsItsCount() throws IOException {
        String[] lines = new String[200];
        for (int i = 0; i < lines.length; i++) lines[i] = Integer.toHexString(0x1000 * (i + 1)) + "-" + Integer.toHexString(0x1000 * (i + 2)) + " r-xp 00000000 fe:00 1 /data/user/0/com.example.tv/files/libplugin" + (char) ('a' + i % 26) + "_x".repeat(i / 26) + ".so";
        String text = NativeState.libraries(maps(lines), APP);
        assertTrue(text, text.startsWith("libs=200:libplugina.so,") && text.contains(".so,+ own=0 "));
        assertTrue(text, text.length() < 1_260);
    }

    /** The state all 44 endings may have been in: the runtime still takes the signal, and behind it nobody is asked. */
    @Test
    public void theHandlerBehindTheRuntimesOwnIsTold() throws IOException {
        List<NativeState.Code> code = maps("1000-2000 r-xp 0 fe:00 1 /apex/com.android.art/lib64/libsigchain.so", "2000-3000 r-xp 0 fe:00 2 /apex/com.android.runtime/bin/linker64",
                "3000-4000 r-xp 0 fe:00 3 /data/user/0/com.example.tv/files/libgo.so", "4000-5000 rwxp 0 00:00 0 ");
        Map<Integer, Long> kernel = new HashMap<>(), chained = new HashMap<>();
        for (int signal : new int[]{4, 5, 6, 7, 8, 35}) kernel.put(signal, 0x2010L);
        kernel.put(11, 0x1010L);
        chained.putAll(kernel);
        chained.put(11, 0x2010L);
        assertEquals("kernel=linker64:4,5,6,7,8,35;libsigchain.so:11 chain=linker64:11", signals(code, kernel, chained));
        chained.put(11, 0L);
        assertEquals("kernel=linker64:4,5,6,7,8,35;libsigchain.so:11 chain=default:11", signals(code, kernel, chained));
        // A Go library's own, one in memory without a file, one whose library is gone; a crash signal nobody handles.
        kernel.putAll(Map.of(23, 0x3010L, 7, 0x4010L, 8, 0x9010L, 5, 0L, 13, 1L));
        chained.putAll(kernel);
        assertEquals("kernel=linker64:4,6,35;default:5;anon:7;unmapped:8;libsigchain.so:11;libgo.so:23 chain=none", signals(code, kernel, chained));
        // Asked in vain: neither "nobody" nor a difference between the two.
        chained.put(11, -1L);
        kernel.putAll(Map.of(4, -1L, 23, -1L));
        assertEquals("kernel=?:4;default:5;linker64:6,35;anon:7;unmapped:8;libsigchain.so:11 chain=linker64:4;?:11", signals(code, kernel, chained));
        // Neither could be asked: not "none", which says that they agree.
        kernel.put(11, -1L);
        assertEquals("kernel=?:4,11;default:5;linker64:6,35;anon:7;unmapped:8 chain=linker64:4;?:11", signals(code, kernel, chained));
    }

    /** A list cut inside the first owner's signals had lost 11 itself (astra, 2026-12-28). */
    @Test
    public void theCrashSignalsStayInAListThatIsTooLong() throws IOException {
        String[] lines = new String[65];
        Map<Integer, Long> handlers = new HashMap<>();
        for (int i = 0; i < lines.length; i++) {
            lines[i] = Integer.toHexString(0x1000 * (i + 1)) + "-" + Integer.toHexString(0x1000 * (i + 2)) + " r-xp 0 fe:00 1 /data/user/0/com.example.tv/files/lib_" + "abc_".repeat(8) + (char) ('a' + i % 26) + (char) ('a' + i / 26) + ".so";
            if (i > 0) handlers.put(i, 0x1000L * (i + 1));
        }
        String text = signals(maps(lines), handlers, handlers);
        for (int signal : new int[]{4, 5, 6, 7, 8, 11}) assertTrue(text, text.contains(".so:" + signal + ";"));
        assertTrue(text, text.length() < 530 && text.endsWith(";+ chain=none"));
    }

    private static String signals(List<NativeState.Code> code, Map<Integer, Long> kernel, Map<Integer, Long> chained) {
        // 9 and 19 are not told.
        return NativeState.signals(code, signal -> signal == 9 ? -1 : kernel.getOrDefault(signal, 0L), signal -> signal == 9 ? -1 : chained.getOrDefault(signal, 0L));
    }

    @Test
    public void threadsThatHoldSegvBackAreCounted() throws IOException {
        File tasks = folder.newFolder("task");
        thread(tasks, "1", "main", "0000000080001204");
        thread(tasks, "2", "pool-7-thread-1", "fffffffc7ffbfeff");
        thread(tasks, "3", "pool-8-thread-1", "0000000000000400");
        thread(tasks, "4", "片名", "0000000000000400");
        // Ended between the listing and the reading.
        assertTrue(new File(tasks, "5").mkdir());
        assertEquals("blocked=3/4:other,pool-thread", NativeState.blocked(tasks));
        assertEquals("blocked=?", NativeState.blocked(new File(tasks, "none")));
        // Listed, but none can be read: no open file is left.
        File unread = folder.newFolder("unread");
        assertTrue(new File(unread, "7").mkdir());
        assertEquals("blocked=?", NativeState.blocked(unread));
        // Read, but the line is not in it: no answer either.
        Files.write(new File(new File(unread, "7"), "status").toPath(), "Name:\tx\nState:\tS\n".getBytes(StandardCharsets.UTF_8));
        assertEquals("blocked=?", NativeState.blocked(unread));
        assertNull(NativeState.mask("Name:\tx\nSigBlk:\tzz\n"));
        assertNull(NativeState.mask(""));
    }

    private static void thread(File tasks, String id, String name, String blocked) throws IOException {
        File thread = new File(tasks, id);
        assertTrue(thread.mkdir());
        Files.write(new File(thread, "status").toPath(), ("Name:\t" + name + "\nState:\tS (sleeping)\nSigQ:\t0/1\nSigBlk:\t" + blocked + "\nSigIgn:\t0000000000000400\n").getBytes(StandardCharsets.UTF_8));
    }

    @Test
    public void aNameCarriesNoPathAndNothingButPlainLetters() {
        assertEquals("libx.so", NativeState.name("/data/user/0/a/https:/host/片名/libx.so (deleted)"));
        assertEquals("lib1.so", NativeState.name("/data/x/lib 片名1.so"));
        assertEquals("unnamed", NativeState.name("/data/x/片名"));
        assertEquals("unnamed", NativeState.name("/"));
        assertEquals(48, NativeState.name("/data/x/" + "a_".repeat(90) + ".so").length());
        // What a live source's library is kept under is the last part of its address.
        assertEquals("tvbus", NativeState.name("/data/user/0/com.example.tv/files/so/Interstellar.so"));
        assertEquals("tvbus", NativeState.name("/data/user/0/com.example.tv/files/so/eyJhbGciOiJIUzI1NiJ9 (deleted)"));
        assertEquals("tvbus-eyJhbG#.so", NativeState.name("/data/x/tvbus-eyJhbGciOiJIUzI1NiJ9.so"));
        assertEquals("libfishgo-stable-arm64-v8a-#.so", NativeState.name("/data/x/libfishgo-stable-arm64-v8a-1879f613c5cca2903e9a0d4ad056321a.so"));
        assertEquals("#", NativeState.name("/data/x/13800138000"));
        assertEquals("Dune-#-abc.so", NativeState.name("/data/x/Dune-123456-abc.so"));
        // Hosts and addresses.
        assertEquals("lib#.so", NativeState.name("/data/x/lib.192.0.2.1.so"));
        assertEquals("cdn#.so", NativeState.name("/data/x/cdn.example.org.so"));
        assertEquals("cdn#", NativeState.name("/data/x/cdn.example.org"));
        assertEquals("memfd.cdn#", NativeState.name("/memfd:cdn.example.org (deleted)"));
        assertEquals("#", NativeState.name("/data/x/http___192_0_2_1_8080_so_libx_so"));
        assertEquals("#.so", NativeState.name("/data/x/https__cdn_example_org_x.so"));
        assertEquals("#.so", NativeState.name("/data/x/192-0-2-1.so"));
        assertEquals("x_#.so", NativeState.name("/data/x/x_138-0013-8000.so"));
        assertEquals("memfd.codec", NativeState.name("/memfd:codec?token=AbCdEfGh (deleted)"));
        assertEquals("memfd.codec", NativeState.name("/memfd:codec?token=foo/AbCdEfGh (deleted)"));
        assertEquals("memfd.codec", NativeState.name("/memfd:codec#AbCdEfGh"));
        assertEquals("memfd#", NativeState.name("/data/x/memfd.net"));
        assertEquals("x.so", NativeState.name("/data/x/x.so?sign=abc"));
        // Real ones: a packer's, with and without a digit in what it makes up, and libraries with a version.
        assertEquals(".wexlib#", NativeState.name("/data/x/.wexlibif1kvgrzb2"));
        assertEquals(".wexfnw#", NativeState.name("/data/x/.wexfnwhekdrcpqul"));
        assertEquals(".wexlib", NativeState.name("/data/x/.wexlib"));
        for (String real : List.of("danMugo_v8.so", "ftyguard_v7.so", "libxl_thunder_sdk.so", "libforcetv.so", "libffmpeg61.so", "libmp3lame.so", "libmp4v2.so", "libarm64v8a.so", "libavif_android.so", "libmitv.so", "librtmp-jni.so", "libhttp_client.so", "http_parser.so", "libssl_1_1.so"))
            assertEquals(real, NativeState.name("/data/user/0/com.example.tv/files/" + real));
        // An installed package's have the names their maker gave them.
        assertEquals("libpython3.10.so", NativeState.name("/data/app/~~a==/com.example.tv-b==/lib/arm64/libpython3.10.so"));
        assertEquals("linker64", NativeState.name("/apex/com.android.runtime/bin/linker64"));
        assertEquals("abcdef#.so", NativeState.name("/data/x/" + "abcdefgh".repeat(3) + ".so"));
        assertEquals("libcrypto_python.so", NativeState.name("/data/x/libcrypto_python.so"));
        assertEquals("base.apk", NativeState.name("/data/x/base.apk"));
        assertEquals("base.apk", NativeState.name("/base.apk"));
    }

    @Test
    public void anArmPackageOnAnotherProcessorIsTranslated() {
        assertTrue(SignalOwner.translated("x86_64", "/data/app/~~a==/com.example.tv-b==/lib/arm64"));
        assertTrue(SignalOwner.translated("x86", "/data/app/com.example.tv-1/lib/arm"));
        assertFalse(SignalOwner.translated("x86_64", "/data/app/~~a==/com.example.tv-b==/lib/x86_64"));
        assertFalse(SignalOwner.translated("arm64-v8a", "/data/app/~~a==/com.example.tv-b==/lib/arm"));
        assertFalse(SignalOwner.translated("armeabi-v7a", "/data/app/com.example.tv-1/lib/arm"));
    }

    /** A change seen while the look after an earlier one was waiting got none of its own (astra, 2026-12-28). */
    @Test
    public void theLastChangeIsFollowedByAnotherLookAndEveryLookKeepsThePause() {
        NativeWatch.Times times = new NativeWatch.Times();
        times.start(1_000);
        assertEquals(300, times.soon(1_000));
        assertTrue(times.early(1_300) <= 0);
        // A at 1.3 s, B at 11.2 s, shortly before the look that follows A.
        times.looked(1_300, 20, true);
        assertEquals(3_000, times.soon(1_300));
        assertEquals(10_000, times.followEarly(1_300));
        times.looked(11_200, 20, true);
        assertEquals(9_900, times.followEarly(11_300));
        assertTrue(times.followEarly(21_200) <= 0);
        // Another look without a change just before: the pause after it counts, no more than that.
        times.looked(21_100, 20, false);
        assertEquals(2_900, times.followEarly(21_200));
        assertTrue(times.followEarly(24_100) <= 0);
        // A slow look makes the pause longer, up to 5 s.
        times.looked(30_000, 80, false);
        assertEquals(4_000, times.early(30_000));
        times.looked(40_000, 900, false);
        assertEquals(5_000, times.early(40_000));
    }

    @Test
    public void aLineIsWrittenForAnotherLibraryOrHandlerOnly() {
        String state = "kernel=linker64:11 chain=none blocked=0 libs=1:a.so own=0 anon=2/40KB";
        assertTrue(NativeWatch.same(state, "kernel=linker64:11 chain=none blocked=1:x libs=1:a.so own=0 anon=9/80KB"));
        assertFalse(NativeWatch.same(state, "kernel=linker64:11 chain=default:11 blocked=0 libs=1:a.so own=0 anon=2/40KB"));
        assertFalse(NativeWatch.same(state, "kernel=linker64:11 chain=none blocked=0 libs=2:a.so,b.so own=0 anon=2/40KB"));
        assertFalse(NativeWatch.same(state, ""));
    }
}
