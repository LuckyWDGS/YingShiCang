package com.fongmi.android.tv.discovery;

import java.util.HashMap;
import java.util.Map;

/**
 * What 短剧漫剧, 电影筛选 and 电视筛选 open on: the choices the user made last that had cards, also after the TV was switched
 * off (user 2026-12-26). A choice is kept once its cards are there and not when it is picked: kept at once, one no source
 * could answer met the user with an empty tab at every start (2026-12-11, why these tabs forgot everything until now).
 *
 * One rule for the three when what was kept shows nothing: everything is shown instead and what was kept stays as it is.
 * If that has cards, it stays for this run of the app, and only a look that went through every source without a failure
 * counts against what was kept, which goes after three such starts. If it has none either, it is the network or the
 * sources, and what was kept is back in its place for the next try.
 *
 * A slot is a tab on one configuration (slot()). What another configuration's choice was stands in where this one has none:
 * 喜剧 means the same on every line, and the topics of a 短剧漫剧 source carry its name with them.
 *
 * One object for the process: Home can be made anew by the system and must not wait for the same empty choice again.
 * Main thread only.
 */
public final class FilterMemory {

    public interface Store {
        String get(String key);

        void put(String key, String value);
    }

    /** What the first cards of a round came to. */
    public enum Shown {
        /** The user's pick: kept from now on. */
        SAVED,
        /** What was kept has cards. */
        USED,
        /** Everything, in place of what was kept: said to the user this once. */
        ASIDE,
        /** The same, and what was kept had nothing for the third start: it is forgotten. */
        DROPPED,
        NOTHING_NEW
    }

    static final int MISSES = 3;
    private static final String MISSED = "_misses";

    private static final class Run {
        // The choice in force where it is not the one kept: a pick without cards so far, or everything.
        String now;
        boolean picked, aside, said, clean, counted, proven;
    }

    private final Store store;
    private final Map<String, Run> runs = new HashMap<>();
    private long revision;

    public FilterMemory(Store store) {
        this.store = store;
    }

    /** config: something that stands for the configuration, never its address. */
    public static String slot(String tab, String config) {
        return tab + "@" + config;
    }

    private static String general(String slot) {
        return slot.substring(0, slot.indexOf('@'));
    }

    private Run run(String slot) {
        return runs.computeIfAbsent(slot, key -> new Run());
    }

    public String kept(String slot) {
        String own = store.get(slot), value = own != null ? own : store.get(general(slot));
        return value == null ? "" : value;
    }

    /** The choice to open the tab on. */
    public String open(String slot) {
        Run run = run(slot);
        return run.now != null ? run.now : kept(slot);
    }

    /** The tab is on what was kept and none of its cards have been seen in this run. narrows: it leaves anything out. */
    public boolean onTrial(String slot, boolean narrows) {
        Run run = run(slot);
        return narrows && run.now == null && !run.proven;
    }

    /** Everything is shown in place of what was kept, and nothing has been picked since. */
    public boolean isAside(String slot) {
        Run run = run(slot);
        return run.aside && !run.picked;
    }

    /** The user picked something; it is kept when its cards come. */
    public void picked(String slot, String choice) {
        Run run = run(slot);
        run.now = choice;
        run.picked = true;
    }

    /** The pick had nothing and the tab is back on the choice before it. */
    public void unpicked(String slot, String choice) {
        Run run = run(slot);
        run.picked = false;
        run.now = run.aside ? choice : null;
    }

    /** Another order of everything, in place of what was kept: no reason to forget that. False when it was not so. */
    public boolean sorted(String slot, String choice) {
        if (!isAside(slot)) return false;
        run(slot).now = choice;
        return true;
    }

    /** The first cards of a round are there, under this choice. */
    public Shown shown(String slot, String choice) {
        Run run = run(slot);
        if (run.picked) {
            keep(slot, run, choice);
            return Shown.SAVED;
        }
        if (run.aside) {
            if (run.clean && !run.counted) {
                run.counted = true;
                int misses = misses(slot) + 1;
                if (misses >= MISSES) {
                    boolean said = run.said;
                    keep(slot, run, choice);
                    return said ? Shown.NOTHING_NEW : Shown.DROPPED;
                }
                store.put(slot + MISSED, String.valueOf(misses));
            }
            if (run.said) return Shown.NOTHING_NEW;
            run.said = true;
            return Shown.ASIDE;
        }
        if (run.proven) return Shown.NOTHING_NEW;
        run.proven = true;
        forgetMisses(slot);
        return Shown.USED;
    }

    /**
     * What was kept shows nothing: everything instead. clean: every source was asked and answered; asked: the user
     * wanted it so and needs no word about it.
     */
    public void aside(String slot, String everything, boolean clean, boolean asked) {
        Run run = run(slot);
        run.now = everything;
        run.picked = false;
        run.aside = true;
        run.clean = clean;
        run.said = asked;
    }

    /** Everything has no cards either: what was kept is in its place again. */
    public void back(String slot) {
        Run run = run(slot);
        run.now = null;
        run.aside = false;
    }

    /** With everything on screen in place of what was kept, the user chose everything: that is kept. False when it was not so. */
    public boolean confirmed(String slot, String choice) {
        if (!isAside(slot)) return false;
        keep(slot, run(slot), choice);
        return true;
    }

    /** The configuration was loaded again: what was kept is tried anew. A pick without cards stays the choice in force. */
    public void loaded(long revision) {
        if (this.revision == revision) return;
        this.revision = revision;
        for (Run run : runs.values()) {
            run.aside = run.proven = false;
            if (!run.picked) run.now = null;
        }
    }

    private void keep(String slot, Run run, String choice) {
        store.put(slot, choice);
        store.put(general(slot), choice);
        forgetMisses(slot);
        run.now = null;
        run.picked = run.aside = false;
        run.proven = true;
    }

    public int misses(String slot) {
        try {
            return Integer.parseInt(store.get(slot + MISSED));
        } catch (RuntimeException none) {
            return 0;
        }
    }

    private void forgetMisses(String slot) {
        if (misses(slot) > 0) store.put(slot + MISSED, "0");
    }
}
