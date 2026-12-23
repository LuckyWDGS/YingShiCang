package com.fongmi.android.tv.entry;

import android.app.SearchManager;
import android.content.Intent;

import java.util.Locale;

/**
 * What another app asks of this one with an intent: to play an address out of a shared text, to open a link or a file, or to
 * search. The icon, a notification and a share that carries no text (a text file, say) ask for nothing.
 */
public record EntryRequest(Kind kind, String text, String type) {

    public enum Kind {

        SEND, VIEW, SEARCH;

        /** For the log. */
        public String label() {
            return name().toLowerCase(Locale.ROOT);
        }

        static Kind of(String action) {
            if (Intent.ACTION_SEND.equals(action)) return SEND;
            if (Intent.ACTION_VIEW.equals(action)) return VIEW;
            if (Intent.ACTION_SEARCH.equals(action)) return SEARCH;
            return null;
        }
    }

    /** Whether an intent is of the sort requests come with, also when it asks for nothing. */
    public static boolean isOutside(Intent intent) {
        return intent != null && Kind.of(intent.getAction()) != null;
    }

    public static EntryRequest from(Intent intent) {
        if (intent == null) return null;
        // A shared text may be styled: getStringExtra gives nothing for one.
        return of(intent.getAction(), intent.getCharSequenceExtra(Intent.EXTRA_TEXT), intent.getDataString(), intent.getType(), intent.getStringExtra(SearchManager.QUERY));
    }

    static EntryRequest of(String action, CharSequence shared, String data, String type, String query) {
        Kind kind = Kind.of(action);
        if (kind == null) return null;
        CharSequence text = switch (kind) {
            case SEND -> shared;
            case VIEW -> data;
            case SEARCH -> query;
        };
        String value = text == null ? "" : text.toString().trim();
        return value.isEmpty() ? null : new EntryRequest(kind, value, kind == Kind.VIEW ? type : null);
    }
}
