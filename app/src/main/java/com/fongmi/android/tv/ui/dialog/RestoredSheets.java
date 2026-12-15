package com.fongmi.android.tv.ui.dialog;

import android.os.Bundle;

import androidx.fragment.app.Fragment;
import androidx.fragment.app.FragmentActivity;
import androidx.fragment.app.FragmentManager;
import androidx.fragment.app.FragmentTransaction;

import com.fongmi.android.tv.diagnostics.DiagnosticLog;

import java.util.ArrayList;
import java.util.List;

/**
 * Sheets (BaseBottomSheetDialog, BaseSideSheetDialog) get what they show from the screen that opens them: TrackDialog
 * and the setting sheets the player, the pickers a list or a listener. None of it is saved. When Android brings a
 * screen back (its process ended in the background, or a configuration change), the FragmentManager makes each open
 * sheet anew with the empty constructor and shows it without any of that: a Xiaomi TV on Android 9 (X6MH-F5MK, 3.7.3,
 * 2026-12-14) went down 0.7s after a start that brought the player back with its track sheet open
 * (NullPointerException in TrackDialog.addTrack, the player null). So right after the screen's own restore, before
 * any sheet has made its views, such sheets are removed: the screen comes back without them, and the user opens
 * them again as usual.
 */
public final class RestoredSheets {

    private RestoredSheets() {
    }

    /** After super.onCreate: removes the sheets the FragmentManager brought back, in this screen and in its fragments. */
    public static void drop(FragmentActivity activity, Bundle savedInstanceState) {
        if (savedInstanceState == null) return;
        List<String> names = new ArrayList<>();
        drop(activity.getSupportFragmentManager(), names);
        // Names are the classes' own: obfuscated in a release build (look them up in that release's mapping.txt).
        if (!names.isEmpty()) DiagnosticLog.write(activity, "sheet_restore", "outcome=dropped count=" + names.size() + " sheets=" + String.join(",", names) + " screen=" + activity.getClass().getSimpleName());
    }

    private static void drop(FragmentManager manager, List<String> names) {
        FragmentTransaction remove = null;
        for (Fragment fragment : manager.getFragments()) {
            if (isSheet(fragment)) {
                if (remove == null) remove = manager.beginTransaction();
                remove.remove(fragment);
                names.add(fragment.getClass().getSimpleName());
            } else if (fragment.isAdded()) {
                drop(fragment.getChildFragmentManager(), names);
            }
        }
        if (remove != null) remove.commitNowAllowingStateLoss();
    }

    static boolean isSheet(Fragment fragment) {
        return fragment instanceof BaseBottomSheetDialog || fragment instanceof BaseSideSheetDialog;
    }
}
