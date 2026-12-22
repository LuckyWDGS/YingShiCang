package com.fongmi.android.tv.api.loader;

import com.github.catvod.utils.Crypto;
import com.github.catvod.utils.Prefers;

import java.util.function.Consumer;
import java.util.function.LongSupplier;

/**
 * JavaScript sources whose script address answered that the file is gone (404, 410). Opening the search page and the
 * search after it each asked every one of them again, with a JS context and its threads for each try: 181 of the 310
 * log lines of a phone with 400 sources were such answers (2026-12-21). For six hours searches and start-ups ahead
 * pass such a source over. Opening the source still asks; a script that loads, or a reload by the user, ends it at
 * once. Other refusals (403 ...) may be a passing limit and are left to SourceBench.
 */
final class GoneScripts {

    static final long KEEP_MS = 6L * 60 * 60 * 1000;
    private static final String SAVED = "js_gone_scripts";
    private static final String GONE = "gone";

    private final LongSupplier clock;
    private final Consumer<String> saver;
    private MissingClasses kept;

    GoneScripts() {
        this(System::currentTimeMillis, Prefers.getString(SAVED), value -> Prefers.put(SAVED, value));
    }

    GoneScripts(LongSupplier clock, String saved, Consumer<String> saver) {
        this.clock = clock;
        this.saver = saver;
        this.kept = new MissingClasses(saved, KEEP_MS);
    }

    synchronized boolean known(String api) {
        return !kept.isEmpty() && kept.known(Crypto.md5(api), GONE, clock.getAsLong());
    }

    /** The script's address, or that of a module it imports, answered with this status. */
    synchronized void refused(String api, int status) {
        if (status != 404 && status != 410) return;
        if (kept.remember(Crypto.md5(api), GONE, clock.getAsLong())) saver.accept(kept.save());
    }

    synchronized void loaded(String api) {
        if (!kept.isEmpty() && kept.forget(Crypto.md5(api))) saver.accept(kept.save());
    }

    synchronized void clear() {
        if (kept.isEmpty()) return;
        kept = new MissingClasses("", KEEP_MS);
        saver.accept("");
    }
}
