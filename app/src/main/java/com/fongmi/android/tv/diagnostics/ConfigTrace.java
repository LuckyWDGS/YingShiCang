package com.fongmi.android.tv.diagnostics;

import com.fongmi.android.tv.App;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.function.BiConsumer;

/**
 * Where the last load of a VOD configuration got to, in a small file written at once: a plugin package that ends the
 * process as it starts leaves nothing else behind, and the config_load line comes only when a load is over (user
 * 2026-12-26). It holds the configuration's mark (ConfigFacts), never its address; the address is told apart by a short
 * number, so that the next load of the same one can be named before its answer is here. Not a preference: a backup does
 * not carry it.
 */
public final class ConfigTrace {

    /** The states: loading, then ok, failed or cancelled; cut when the process ended first. Steps: fetch, then plugin. */
    record State(String name, String step, String cfg, String address, String detail) {

        static final State NONE = new State("none", "", "", "", "");

        static State parse(String text) {
            String[] part = text == null ? new String[0] : text.trim().split("\\|", -1);
            if (part.length != 5 || !part[0].matches("loading|ok|failed|cancelled|cut") || !part[1].matches("fetch|plugin") || !part[2].matches("[0-9a-f]{16}|")
                    || !part[3].matches("[0-9a-f]{1,8}") || !part[4].matches(DETAIL)) return NONE;
            return new State(part[0], part[1], part[2], part[3], part[4]);
        }

        String encode() {
            return String.join("|", name, step, cfg, address, detail);
        }

        State as(String name, String detail) {
            return new State(name, step, cfg, address, detail);
        }

        /** "cut cfg=… step=plugin", "failed cfg=… kind=tls stage=fetch"; empty before any load. */
        String describe() {
            if (name.equals("none")) return "";
            boolean open = name.equals("loading") || name.equals("cut");
            return name + (cfg.isEmpty() ? "" : " cfg=" + cfg) + (open ? " step=" + step : "") + (detail.isEmpty() ? "" : " " + detail);
        }
    }

    private static final String DETAIL = "[a-z0-9_= ]{0,80}";
    private static ConfigTrace instance;

    private final File file;
    private final BiConsumer<String, String> log;
    /** What the process before this one left. */
    private final State before;
    private State state = State.NONE;
    /** The thread of the load in hand. One that another load replaced goes on for a moment and has no say any more. */
    private Thread loader;

    public static synchronized ConfigTrace get() {
        if (instance == null) instance = new ConfigTrace(new File(App.get().getFilesDir(), "diagnostics-config"), (event, detail) -> DiagnosticLog.write(App.get(), event, detail));
        return instance;
    }

    ConfigTrace(File file, BiConsumer<String, String> log) {
        this.file = file;
        this.log = log;
        State left = State.NONE;
        try {
            if (file.isFile()) left = State.parse(new String(Files.readAllBytes(file.toPath()), StandardCharsets.UTF_8));
        } catch (Exception unreadable) {
            // Nothing is known of the last load, as in a new installation.
        }
        if (left.name.equals("loading")) {
            left = left.as("cut", "");
            // Said once, also when this launch loads nothing (loading paused).
            store(left);
            log.accept("config_load_cut", left.describe().substring("cut ".length()));
        }
        before = left;
    }

    /** A load begins, on the thread that sees it through; a catalog's line begins once more inside its catalog's load. */
    public synchronized void started(String address, boolean automatic) {
        String mark = Integer.toHexString(address.hashCode());
        State last = state == State.NONE ? before : state;
        String known = last.address.equals(mark) ? last.cfg : "";
        state = new State("loading", "fetch", known, mark, "");
        loader = Thread.currentThread();
        store(state);
        log.accept("config_load_started", "cfg=" + (known.isEmpty() ? "unknown" : known) + " by=" + (automatic ? "app" : "user"));
    }

    /** The configuration is here and its plugin package is next. */
    public synchronized void known(String cfg) {
        if (loader != Thread.currentThread()) return;
        state = new State("loading", "plugin", cfg, state.address, "");
        store(state);
    }

    /**
     * A catalog's load ends after its line's, which has said it all.
     *
     * @param outcome ok, failed or cancelled
     * @param detail  words for the facts (from=saved, kind=tls stage=fetch)
     */
    public synchronized void ended(String outcome, String detail) {
        if (loader != Thread.currentThread()) return;
        loader = null;
        String text = detail.toLowerCase(Locale.ROOT);
        state = state.as(outcome, text.matches(DETAIL) ? text : "");
        store(state);
    }

    /** load: this process's last one; before: the last one of the process before it. Either is missing when there was none. */
    public synchronized Map<String, String> describe() {
        Map<String, String> facts = new LinkedHashMap<>();
        if (!state.describe().isEmpty()) facts.put("load", state.describe());
        if (!before.describe().isEmpty()) facts.put("before", before.describe());
        return facts;
    }

    private void store(State state) {
        try {
            Files.write(file.toPath(), state.encode().getBytes(StandardCharsets.UTF_8));
        } catch (Exception full) {
            // A full disk must not stop a load.
        }
    }
}
