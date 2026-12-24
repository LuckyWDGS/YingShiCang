package com.fongmi.android.tv.diagnostics;

import android.accessibilityservice.AccessibilityServiceInfo;
import android.app.Activity;
import android.content.Context;
import android.os.Bundle;
import android.os.SystemClock;
import android.view.InputDevice;
import android.view.KeyCharacterMap;
import android.view.KeyEvent;
import android.view.View;
import android.view.accessibility.AccessibilityManager;
import android.view.accessibility.AccessibilityNodeInfo;

import com.fongmi.android.tv.App;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/**
 * What reaches the app from outside its own screens to control it, and by which road, for the log. The user
 * wants a TV's voice assistant (小爱同学 on a Xiaomi TV) to pause, seek and change episode (2026-11-29).
 * Xiaomi documents no way for an installed app to receive its commands, and says only that third-party apps
 * support "some" of them, so the first step is to see what actually arrives when one is spoken: a command
 * on the media session and from which package, a media button, a remote key injected by another app, a
 * click made through accessibility, a request on the LAN server, a search intent. Lines name packages, key
 * names and view ids only: never a title, a keyword or an address.
 */
public final class ExternalControl {

    static final String EVENT = "ext_control";
    private static final LineBudget BUDGET = new LineBudget(30, 60_000);
    private static final Set<String> CONNECTED = ConcurrentHashMap.newKeySet();
    private static volatile boolean servicesLogged;
    // The key event last looked at: an activity's own dispatchKeyEvent and the base class both report it.
    private static long lastKeyTime = -1;
    private static int lastKeyCode = -1;

    private ExternalControl() {
    }

    private static void write(String detail) {
        if (detail == null || !BUDGET.take(SystemClock.elapsedRealtime())) return;
        DiagnosticLog.write(App.get(), EVENT, detail);
    }

    /** A player command asked for through the media session by another package (a voice assistant, the system). */
    public static void session(String from, String command) {
        write("via=session from=" + pkg(from) + " cmd=" + command);
    }

    /** Another package bound to the media session: said once per package and process. */
    public static void connected(String from) {
        String name = pkg(from);
        if (CONNECTED.add(name)) write("via=session from=" + name + " connected");
    }

    /** A media button handed to the session by the system (a remote's media key, an assistant's dispatched key). */
    public static void button(String from, KeyEvent event) {
        if (event == null || event.getAction() != KeyEvent.ACTION_DOWN || event.getRepeatCount() > 0) return;
        write("via=button from=" + pkg(from) + " key=" + keyName(KeyEvent.keyCodeToString(event.getKeyCode())));
    }

    /**
     * A key press seen by a screen. Media keys are always of interest, and so is MENU: it opens Home's filter panel
     * (user 2026-12-23), many remotes have none, and nothing said how many. Any other key only when it was not
     * pressed on a device (an injected key has the virtual keyboard's id), which is how another app plays the remote.
     */
    public static void key(Activity screen, KeyEvent event) {
        if (event == null || event.getAction() != KeyEvent.ACTION_DOWN || event.getRepeatCount() > 0) return;
        synchronized (ExternalControl.class) {
            if (event.getEventTime() == lastKeyTime && event.getKeyCode() == lastKeyCode) return;
            lastKeyTime = event.getEventTime();
            lastKeyCode = event.getKeyCode();
        }
        InputDevice device = event.getDevice();
        boolean virtual = event.getDeviceId() == KeyCharacterMap.VIRTUAL_KEYBOARD || device == null || device.isVirtual();
        write(keyDetail(KeyEvent.keyCodeToString(event.getKeyCode()), isMediaKey(event.getKeyCode()), virtual,
                screen == null ? "" : screen.getClass().getSimpleName()));
    }

    /** The line for a key press, or null when it is an ordinary press on the remote. */
    static String keyDetail(String code, boolean media, boolean virtual, String screen) {
        if (!media && !virtual && !"KEYCODE_MENU".equals(code)) return null;
        // A key the system could not name tells nothing, and a Sony BRAVIA sends them from a virtual device all
        // the time: 984 of its 1033 lines in three hours (2026-11-29), which used up every minute's lines.
        if (!media && "KEYCODE_UNKNOWN".equals(code)) return null;
        return "via=key key=" + keyName(code) + " dev=" + (virtual ? "virtual" : "device") + " screen=" + screen;
    }

    static String keyName(String code) {
        if (code == null) return "?";
        return code.startsWith("KEYCODE_") ? code.substring(8) : code;
    }

    private static boolean isMediaKey(int code) {
        return switch (code) {
            case KeyEvent.KEYCODE_MEDIA_PLAY, KeyEvent.KEYCODE_MEDIA_PAUSE, KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE, KeyEvent.KEYCODE_MEDIA_STOP,
                 KeyEvent.KEYCODE_MEDIA_NEXT, KeyEvent.KEYCODE_MEDIA_PREVIOUS, KeyEvent.KEYCODE_MEDIA_REWIND, KeyEvent.KEYCODE_MEDIA_FAST_FORWARD,
                 KeyEvent.KEYCODE_MEDIA_SKIP_FORWARD, KeyEvent.KEYCODE_MEDIA_SKIP_BACKWARD, KeyEvent.KEYCODE_MEDIA_STEP_FORWARD,
                 KeyEvent.KEYCODE_MEDIA_STEP_BACKWARD, KeyEvent.KEYCODE_MEDIA_RECORD, KeyEvent.KEYCODE_MEDIA_CLOSE,
                 KeyEvent.KEYCODE_MEDIA_AUDIO_TRACK, KeyEvent.KEYCODE_CAPTIONS, KeyEvent.KEYCODE_SEARCH, KeyEvent.KEYCODE_VOICE_ASSIST,
                 KeyEvent.KEYCODE_ASSIST -> true;
            default -> false;
        };
    }

    /** A request to the app's own LAN server that controls playback, searches or pushes an address. */
    public static void http(String job, String type, String remote) {
        write(httpDetail(job, type, remote));
    }

    /** Only the three actions a person or an automation asks for; what plugins tell the app (refresh, danmaku…) is not logged. */
    static String httpDetail(String job, String type, String remote) {
        if (job == null) return null;
        boolean local = remote == null || remote.startsWith("127.") || remote.equals("::1") || remote.equals("0:0:0:0:0:0:0:1");
        return switch (job) {
            case "control" -> "via=http do=control type=" + (type != null && type.matches("[a-z]{1,12}") ? type : "other") + " from=" + (local ? "local" : "lan");
            case "search", "push" -> "via=http do=" + job + " from=" + (local ? "local" : "lan");
            default -> null;
        };
    }

    /** An intent from outside that asks for something by voice or search: its kind and the length of what was asked, never the words. */
    public static void intent(String action, String query) {
        write("via=intent action=" + action + " chars=" + (query == null ? 0 : query.length()));
    }

    /**
     * Reports clicks made on these controls through accessibility: a voice assistant that "presses what it
     * sees" clicks a node by its text and sends no key at all.
     */
    public static void watchClicks(View... views) {
        for (View view : views) {
            if (view == null) continue;
            view.setAccessibilityDelegate(new View.AccessibilityDelegate() {
                @Override
                public boolean performAccessibilityAction(View host, int action, Bundle args) {
                    if (action == AccessibilityNodeInfo.ACTION_CLICK) write("via=a11y action=click view=" + idName(host));
                    return super.performAccessibilityAction(host, action, args);
                }
            });
        }
    }

    private static String idName(View view) {
        try {
            return view.getId() == View.NO_ID ? "none" : view.getResources().getResourceEntryName(view.getId());
        } catch (RuntimeException unknown) {
            return "unknown";
        }
    }

    /** The accessibility services switched on, once per process: whether an assistant can see and press the screen at all. */
    public static void services(Context context) {
        if (servicesLogged) return;
        servicesLogged = true;
        try {
            AccessibilityManager manager = (AccessibilityManager) context.getSystemService(Context.ACCESSIBILITY_SERVICE);
            List<String> names = new ArrayList<>();
            if (manager != null) for (AccessibilityServiceInfo info : manager.getEnabledAccessibilityServiceList(AccessibilityServiceInfo.FEEDBACK_ALL_MASK)) {
                String name = info.getResolveInfo() == null || info.getResolveInfo().serviceInfo == null ? "?" : info.getResolveInfo().serviceInfo.packageName;
                if (!names.contains(name) && names.size() < 6) names.add(pkg(name));
            }
            write("via=a11y services=" + names.size() + (names.isEmpty() ? "" : " pkgs=" + String.join(",", names)));
        } catch (RuntimeException ignored) {
        }
    }

    /** A package name as it is, bounded; anything that is not one becomes "?". */
    static String pkg(String name) {
        if (name == null || !name.matches("[A-Za-z0-9_.]{1,80}")) return "?";
        return name;
    }
}
