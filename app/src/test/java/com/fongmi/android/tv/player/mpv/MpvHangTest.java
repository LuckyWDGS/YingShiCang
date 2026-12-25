package com.fongmi.android.tv.player.mpv;

import static org.junit.Assert.assertEquals;

import java.util.LinkedHashMap;
import java.util.Map;

import org.junit.Test;

public class MpvHangTest {

    private static StackTraceElement at(String owner, String method) {
        return new StackTraceElement(owner, method, "File.java", 1);
    }

    @Test
    public void threads_namesOnlyMpvsOwnAndThoseThatCameToJava() {
        Map<String, String> states = new LinkedHashMap<>();
        states.put("gshicang.player", "S");
        states.put("OkHttp media.ex", "S");
        states.put("curl", "S");
        states.put("demux", "S/futex_wait_queue");
        states.put("Thread-15", "S");
        states.put("Thread-18", "D");
        states.put("Thread-20", "S");
        Map<Thread, StackTraceElement[]> stacks = new LinkedHashMap<>();
        stacks.put(new Thread("main"), new StackTraceElement[]{at("android.os.MessageQueue", "nativePollOnce"), at("com.android.internal.os.ZygoteInit", "main")});
        stacks.put(new Thread("OkHttp https://media.example.com/..."), new StackTraceElement[]{at("java.lang.Object", "wait"), at("java.lang.Thread", "run")});
        stacks.put(new Thread("Thread-15"), new StackTraceElement[0]);
        stacks.put(new Thread("Thread-18"), new StackTraceElement[]{at("android.media.MediaCodec", "native_stop"), at("android.media.MediaCodec", "stop")});
        // Started in Java without a name, by a plugin say.
        stacks.put(new Thread("Thread-20"), new StackTraceElement[]{at("com.github.catvod.spider.Duopan", "poll"), at("java.lang.Thread", "run")});

        assertEquals("Thread-15:S,Thread-18:D[android.media.MediaCodec.native_stop<android.media.MediaCodec.stop],curl:S,demux:S/futex_wait_queue",
                MpvHang.threads(states, stacks));
    }

    @Test
    public void state_isTheLetterAfterTheNameWhateverTheNameHolds() {
        assertEquals("S", MpvHang.state("412 (OkHttp Dispatch) S 1 2 3", "0", ""));
        assertEquals("D/binder_wait_for_work", MpvHang.state("412 (a) b) D 1 2 3", "binder_wait_for_work\n", "29 0x7 0xc0306201 0x7fd3 0x0 0x0 0x0 0x7fd1 0x72a4\n"));
        assertEquals("?", MpvHang.state("", "", ""));
    }

    @Test
    public void state_givesTheNumberOfTheSystemCallWhereTheKernelNamesNoPlace() {
        assertEquals("S/98", MpvHang.state("412 (Thread-18) S 1 2 3", "0", "98 0x7b5e3b14f8 0x89 0x0 0x0 0x0 0xffffffff 0x7fd1 0x72a4\n"));
        assertEquals("R", MpvHang.state("412 (Thread-18) R 1 2 3", "0", "running\n"));
    }

    @Test
    public void lastWords_tellOfEachPartWhatItSaidLastAndHowLongAgo() {
        MpvHang hang = new MpvHang();
        assertEquals("said=", hang.lastWords(10));

        hang.said("curl", "Opening https://media.example.com/a.ts", 5);
        hang.said("vd", "Using hardware decoding (mediacodec).", 20);
        hang.said("ao/audiotrack", "Uninitializing AO.", 30);
        for (int i = 0; i < 9; i++) hang.said("curl", "https://media.example.com/a.ts: 200", 40 + i);

        assertEquals("said=vd:Using_hardware_decoding@80,ao/audiotrack:Uninitializing@70,curl:Opening@52", hang.lastWords(100));
    }

    @Test
    public void lastWords_keepThePartsThatSpokeLast() {
        MpvHang hang = new MpvHang();
        for (int i = 0; i < 20; i++) hang.said("lua/" + (char) ('a' + i), "Loaded", i);
        hang.said("vd", "Decoder", 20);

        assertEquals("said=lua/n:Loaded@7,lua/o:Loaded@6,lua/p:Loaded@5,lua/q:Loaded@4,lua/r:Loaded@3,lua/s:Loaded@2,lua/t:Loaded@1,vd:Decoder@0", hang.lastWords(20));
    }

    @Test
    public void firstWords_leaveOutWhatMayBeATitleOrAnAddress() {
        assertEquals("Opening_failed_or_was", MpvHang.firstWords("Opening failed or was aborted: https://media.example.com/a?token=1"));
        assertEquals("", MpvHang.firstWords("Playing: https://media.example.com/a.mkv"));
        assertEquals("", MpvHang.firstWords(" Title: The Film"));
        assertEquals("Can_not_open_external_file", MpvHang.firstWords("Can not open external file /sdcard/a.srt."));
        assertEquals("", MpvHang.firstWords("片名"));
        assertEquals("", MpvHang.firstWords(null));
        assertEquals("aaaaaaaaaaaaaaaaaaaa_bbbbbbbbbbbbbbbbbbb", MpvHang.firstWords("aaaaaaaaaaaaaaaaaaaa bbbbbbbbbbbbbbbbbbb cc dd"));
    }
}
