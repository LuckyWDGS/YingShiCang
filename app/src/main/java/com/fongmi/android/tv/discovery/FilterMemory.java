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
 * A pick without cards goes back to what was shown before it. What it was and what it goes back to stand here and not on the
 * page: a tab left before the cards were there, or a page made anew, opened on the empty pick for good.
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

        /** What of a choice a configuration without one of its own takes over. */
        default String shared(String choice) {
            return choice;
        }
    }

    /** What the first cards of a round came to. */
    public enum Shown {
        /** The user's choice: kept from now on. */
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
        // Everything, while it stands in place of what was kept, else null; and the names of what it stands in for.
        String everything, names = "";
        // What the user chose and is kept once its cards are there, else null. With the name of an option (pick) it goes back
        // when it has none; without, it is another order of what was kept, or everything confirmed before it had cards.
        String chosen, pick;
        boolean said, clean, counted, proven;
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
        return run.chosen != null ? run.chosen : run.everything != null ? run.everything : kept(slot);
    }

    /** The tab is on what was kept and none of its cards have been seen in this run. narrows: it leaves anything out. */
    public boolean onTrial(String slot, boolean narrows) {
        Run run = run(slot);
        return narrows && run.everything == null && run.pick == null && !run.proven;
    }

    /** Everything is shown in place of what was kept, and nothing has been picked since. */
    public boolean isAside(String slot) {
        Run run = run(slot);
        return run.everything != null && run.pick == null;
    }

    /** The user picked something; it is kept when its cards come. name: the option's. */
    public void picked(String slot, String choice, String name) {
        Run run = run(slot);
        run.chosen = choice;
        run.pick = name;
    }

    /** The name of the pick whose cards have not come yet, or null. */
    public String pick(String slot) {
        return run(slot).pick;
    }

    /** The pick had nothing: open() is what the tab was on before it. */
    public void unpicked(String slot) {
        Run run = run(slot);
        run.chosen = run.pick = null;
    }

    /**
     * Only the order was changed, which is kept with its cards too. That of everything is no reason to forget what it stands
     * in for, and what is on trial or picked stays so: another order brings no cards where there are none.
     */
    public void sorted(String slot, String choice) {
        Run run = run(slot);
        boolean aside = isAside(slot);
        if (aside) run.everything = choice;
        if (!aside || run.chosen != null) run.chosen = choice;
    }

    /** The first cards of a round are there, under this choice. */
    public Shown shown(String slot, String choice) {
        Run run = run(slot);
        if (run.chosen != null) {
            keep(slot, run, choice);
            return Shown.SAVED;
        }
        if (run.everything != null) {
            if (run.clean && !run.counted) {
                run.counted = true;
                int misses = misses(slot) + 1;
                if (misses >= MISSES) {
                    boolean said = run.said;
                    keep(slot, run, choice);
                    return said ? Shown.NOTHING_NEW : Shown.DROPPED;
                }
                store.put(slot + MISSED, misses + " " + mark(kept(slot)));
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
     * What was kept shows nothing: everything instead. names: of what was kept; clean: every source was asked and answered;
     * asked: the user wanted it so and needs no word about it.
     */
    public void aside(String slot, String everything, String names, boolean clean, boolean asked) {
        Run run = run(slot);
        run.everything = everything;
        run.names = names;
        // A pick without cards says nothing about what was kept.
        run.clean = clean && run.pick == null;
        run.said = asked;
        run.chosen = run.pick = null;
    }

    /** What to say to ASIDE and DROPPED. A choice kept by 3.8.1, or whose source has not answered yet, has no names. */
    public String notice(String slot, Shown shown) {
        String names = run(slot).names, what = names.isEmpty() ? "上次选的筛选" : "上次选的「" + names + "」";
        return what + (shown == Shown.DROPPED ? "一直没有内容，已改回全部" : "暂时没有内容，先显示全部");
    }

    /** Everything has no cards either: what was kept is in its place again. */
    public void back(String slot) {
        Run run = run(slot);
        run.everything = run.chosen = null;
    }

    /**
     * With everything in place of what was kept, the user chose everything: that is kept, once it has shown cards. True when
     * it is kept already.
     */
    public boolean confirmed(String slot, String choice, boolean cards) {
        if (!isAside(slot)) return false;
        if (cards) keep(slot, run(slot), choice);
        else run(slot).chosen = choice;
        return cards;
    }

    /** The configuration was loaded again: what was kept is tried anew. A choice without cards so far stays in force. */
    public void loaded(long revision) {
        if (this.revision == revision) return;
        this.revision = revision;
        for (Run run : runs.values()) {
            if (run.everything != null && run.pick == null) run.chosen = null;
            run.everything = null;
            run.proven = false;
        }
    }

    private void keep(String slot, Run run, String choice) {
        store.put(slot, choice);
        store.put(general(slot), store.shared(choice));
        forgetMisses(slot);
        run.everything = run.chosen = run.pick = null;
        run.proven = true;
    }

    /**
     * The starts in a row on which what is kept now had nothing. Beside the number stands a mark of the choice it was counted
     * for: a configuration without its own takes another's, and that can be a different one the next time.
     */
    public int misses(String slot) {
        String saved = store.get(slot + MISSED);
        String[] parts = saved == null ? new String[0] : saved.split(" ");
        try {
            return parts.length == 2 && parts[1].equals(mark(kept(slot))) ? Integer.parseInt(parts[0]) : 0;
        } catch (NumberFormatException damaged) {
            return 0;
        }
    }

    private static String mark(String choice) {
        return Integer.toHexString(choice.hashCode());
    }

    private void forgetMisses(String slot) {
        String saved = store.get(slot + MISSED);
        if (saved != null && !saved.isEmpty()) store.put(slot + MISSED, "");
    }
}
