package com.fongmi.android.tv.ui.base;

import android.app.Activity;
import android.os.BadParcelableException;
import android.os.Bundle;

import com.fongmi.android.tv.diagnostics.DiagnosticLog;

/**
 * A screen brought back after its process was ended reads its saved state with this app's class loader.
 *
 * A Xiaomi TV on Android 9 (YG7K-PKHG, 3.7.3, 2026-12-14) went down ten times, 0.4-0.6s after starts that
 * brought back the search results it had been on when its process ended: Activity.onRestoreInstanceState
 * read the window's view states (PhoneWindow.restoreHierarchyState) and Parcel could not find
 * RecyclerView$SavedState under its release name (BadParcelableException, ClassNotFoundException). Parcel
 * looks a class up with the bundle's class loader, or with the system's own when the bundle has none, and
 * the system's has none of the app's classes. Why that bundle had no loader of the app's on that TV is not
 * known. A nested bundle is read only when first asked for, so giving it the app's loader before that is
 * enough; a view state that still cannot be read is left out and the screen's views start as new, which is
 * better than the screen ending the process.
 */
final class RestoredState {

    /** Activity's window state, and androidx's saved-state registry (fragments, view models). */
    private static final String[] NESTED = {"android:viewHierarchyState", "androidx.lifecycle.BundlableSavedStateRegistry.key"};

    private RestoredState() {
    }

    /** Before super.onCreate: the saved state and the bundles in it that the framework reads get the app's class loader. */
    static void prepare(Activity activity, Bundle state) {
        if (state == null) return;
        ClassLoader loader = activity.getClassLoader();
        state.setClassLoader(loader);
        String was = null;
        for (String key : NESTED) {
            Bundle nested;
            try {
                nested = state.getBundle(key);
            } catch (RuntimeException e) {
                // The saved state itself could not be read: the framework will meet the same, nothing to prepare.
                log(activity, "outcome=unreadable error=" + e.getClass().getSimpleName());
                return;
            }
            if (nested == null) continue;
            ClassLoader own = nested.getClassLoader();
            if (own != loader && was == null) was = own == null ? "null" : own.getClass().getSimpleName();
            nested.setClassLoader(loader);
        }
        if (was != null) log(activity, "outcome=loader_set was=" + was);
    }

    /** Around super.onRestoreInstanceState: a view state that cannot be read is dropped, not thrown. */
    static void restore(Activity activity, Runnable restore) {
        try {
            restore.run();
        } catch (BadParcelableException e) {
            log(activity, "outcome=dropped error=" + e.getClass().getSimpleName());
        }
    }

    private static void log(Activity activity, String detail) {
        DiagnosticLog.write(activity, "view_state_restore", detail + " screen=" + activity.getClass().getSimpleName());
    }
}
