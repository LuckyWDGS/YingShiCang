package com.fongmi.android.tv.diagnostics;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;

import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;

import org.junit.Test;

public class AnrTraceSummaryTest {

    private static String summarize(String trace) throws Exception {
        return AnrTraceSummary.summarize(new ByteArrayInputStream(trace.getBytes(StandardCharsets.UTF_8)));
    }

    // As ART writes it into the ANR trace (Android 14), shortened.
    private static final String HEADER = "Subject: Input dispatching timed out (a1b2c3 com.yingshicang.player/com.fongmi.android.tv.ui.activity.HomeActivity (server) is not responding. Waited 5001ms for KeyEvent)\n"
            + "\n----- pid 12345 at 2026-12-18 07:27:18.123456789+0800 -----\n"
            + "Cmd line: com.yingshicang.player\n"
            + "DALVIK THREADS (45):\n";

    @Test
    public void keepsTheKindStateAndMainThreadFrames() throws Exception {
        String trace = HEADER
                + "\"main\" prio=5 tid=1 Native\n"
                + "  | group=\"main\" sCount=1 ucsCount=0 flags=1 obj=0x72a4b2c8 self=0xb400007a2bc10380\n"
                + "  | sysTid=12345 nice=-10 cgrp=top-app sched=0/0 handle=0x7b5e3b14f8\n"
                + "  | held mutexes=\n"
                + "  native: #00 pc 000000000009d4d8  /apex/com.android.runtime/lib64/bionic/libc.so (__epoll_pwait+8) (BuildId: 01234)\n"
                + "  native: #01 pc 0000000000019d88  /system/lib64/libutils.so (android::Looper::pollInner(int)+184) (BuildId: 56789)\n"
                + "  native: #02 pc 0000000000012345  /data/app/~~a1/com.yingshicang.player-b2/lib/arm64/libplugin.so (BuildId: 9abc)\n"
                + "  at java.net.SocketInputStream.socketRead0(Native method)\n"
                + "  at okhttp3.internal.connection.RealCall.execute(r8-map-id-24a2:12)\n"
                + "  at com.github.catvod.spider.Duopan.init(Unknown Source:40)\n"
                + "  - locked <0x0a1b2c3d> (a java.lang.Object)\n"
                + "  at com.fongmi.android.tv.api.loader.JarLoader.getSpider(r8-map-id-24a2:88)\n"
                + "\n"
                + "\"OkHttp https://example.com/secret?token=1\" prio=5 tid=23 Native\n"
                + "  at java.lang.Object.wait(Native method)\n";
        assertEquals("kind=Input_dispatching_timed_out state=Native native=libc.so!__epoll_pwait;libutils.so!android::Looper::pollInner(int);libplugin.so"
                        + " at java.net.SocketInputStream.socketRead0(Native method) at okhttp3.internal.connection.RealCall.execute(r8-map-id-24a2:12)"
                        + " at com.github.catvod.spider.Duopan.init(Unknown Source:40) at com.fongmi.android.tv.api.loader.JarLoader.getSpider(r8-map-id-24a2:88)",
                summarize(trace));
    }

    @Test
    public void aBlockedMainThreadNamesTheLockAndTheHolderFramesButNotItsName() throws Exception {
        String trace = HEADER
                + "\"main\" prio=5 tid=1 Blocked\n"
                + "  | group=\"main\" sCount=1\n"
                + "  at com.example.Store.read(Store.java:20)\n"
                + "  - waiting to lock <0x0f3e2a1> (a com.example.Store) held by thread 23\n"
                + "  at com.example.Home.show(Home.java:7)\n"
                + "\n"
                + "\"Signal Catcher\" daemon prio=10 tid=7 Runnable\n"
                + "  at a.b.C.d(C.java:1)\n"
                + "\n"
                + "\"OkHttp https://example.com/secret?token=1\" prio=5 tid=23 Native\n"
                + "  | group=\"main\"\n"
                + "  at java.net.SocketInputStream.socketRead0(Native method)\n"
                + "  at com.example.Store.fetch(Store.java:44)\n"
                + "  - locked <0x0f3e2a1> (a com.example.Store)\n"
                + "\n";
        String summary = summarize(trace);
        assertEquals("kind=Input_dispatching_timed_out state=Blocked at com.example.Store.read(Store.java:20) at com.example.Home.show(Home.java:7)"
                        + " | waits=com.example.Store holder=Native at java.net.SocketInputStream.socketRead0(Native method) at com.example.Store.fetch(Store.java:44)",
                summary);
        assertFalse(summary.contains("example.com"));
        assertFalse(summary.contains("OkHttp"));
    }

    @Test
    public void mpvsThreadsSayWhereTheyStand() throws Exception {
        String lib = "/data/app/~~a1/com.yingshicang.player-b2/lib/arm64/";
        String trace = HEADER
                + "\"main\" prio=5 tid=1 Native\n"
                + "  at is.xyz.mpv.MPVLib.getPropertyBoolean(Native method)\n"
                + "\n"
                + "\"OkHttp https://example.com/secret?token=1\" prio=5 tid=23 Native\n"
                + "  native: #00 pc 000000000009d4d8  /apex/com.android.runtime/lib64/bionic/libc.so (__ppoll+8) (BuildId: 01234)\n"
                + "\n"
                + "\"Thread-18\" prio=5 tid=88 Native\n"
                + "  | group=\"main\" sCount=1 ucsCount=0 flags=1 obj=0x12c0 self=0xb4\n"
                + "  | state=S schedstat=( 1 2 3 ) utm=1 stm=1 core=2 HZ=100\n"
                + "  native: #00 pc 000000000004b1ac  /apex/com.android.runtime/lib64/bionic/libc.so (syscall+28) (BuildId: 01234)\n"
                + "  native: #01 pc 00000000001a2b3c  " + lib + "libmpv.so (BuildId: 9abc)\n"
                + "  at android.media.MediaCodec.native_stop(Native method)\n"
                + "  at android.media.MediaCodec.stop(MediaCodec.java:2345)\n"
                + "\n"
                + "\"Thread-31\" prio=5 tid=90 Waiting\n"
                + "  at java.lang.Object.wait(Native method)\n"
                + "  at java.lang.Thread.run(Thread.java:1012)\n"
                + "\n"
                + "\"curl\" prio=5 (not attached)\n"
                + "  | sysTid=15099 nice=0 cgrp=top-app\n"
                + "  | state=D schedstat=( 1 2 3 ) utm=1 stm=1 core=2 HZ=100\n"
                + "  native: #00 pc 000000000009d4d8  /apex/com.android.runtime/lib64/bionic/libc.so (__ppoll+8) (BuildId: 01234)\n"
                + "  native: #01 pc 0000000000fedcba  " + lib + "libmpv.so (BuildId: 9abc)\n"
                + "\n"
                + "\"lua/console\" prio=5 (not attached)\n"
                + "  | state=S schedstat=( 1 2 3 ) utm=1 stm=1 core=2 HZ=100\n"
                + "  native: #00 pc 0000000000fedcba  " + lib + "libmpv.so (BuildId: 9abc)\n";
        assertEquals("kind=Input_dispatching_timed_out state=Native at is.xyz.mpv.MPVLib.getPropertyBoolean(Native method)"
                        + " | mpv Thread-18=Native native=libc.so!syscall;libmpv.so+1a2b3c at android.media.MediaCodec.native_stop(Native method) at android.media.MediaCodec.stop(MediaCodec.java:2345)"
                        + " | mpv curl=D native=libc.so!__ppoll;libmpv.so+fedcba",
                summarize(trace));
    }

    @Test
    public void framesAreBoundedAndATraceWithoutMainSaysNothing() throws Exception {
        StringBuilder deep = new StringBuilder("\"main\" prio=5 tid=1 Runnable\n");
        for (int i = 0; i < 40; i++) deep.append("  at a.B.f").append(i).append("(B.java:").append(i).append(")\n");
        String summary = summarize(deep.toString());
        assertEquals(16, summary.split(" at ").length - 1);
        assertEquals("state=Runnable", summary.substring(0, summary.indexOf(" at ")));
        assertEquals("", summarize("----- pid 1 -----\nCmd line: x\n"));
        assertEquals("", AnrTraceSummary.summarize((java.io.InputStream) null));
    }

    @Test
    public void otherKindsKeepTheirShortName() throws Exception {
        String trace = "Subject: executing service com.yingshicang.player/com.fongmi.android.tv.service.PlaybackService\n"
                + "\"main\" prio=5 tid=1 Sleeping\n  at java.lang.Thread.sleep(Native method)\n";
        assertEquals("kind=executing_service_com.yingshicang.player/com.fongmi.android. state=Sleeping at java.lang.Thread.sleep(Native method)",
                summarize(trace));
        String broadcast = "Subject: Broadcast of Intent { act=android.intent.action.SCREEN_OFF flg=0x50200010 }\n"
                + "\"main\" prio=5 tid=1 Runnable\n";
        assertEquals("kind=Broadcast_of_Intent state=Runnable", summarize(broadcast));
    }
}
