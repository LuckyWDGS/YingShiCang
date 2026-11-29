package com.fongmi.android.tv.ui.custom;

import android.animation.ValueAnimator;
import android.graphics.drawable.Animatable;
import android.graphics.drawable.Drawable;
import android.os.Build;

/**
 * The moving arrow of the "a newer version waits" tag on Home's 设置 shortcut and Settings' 版本更新 row
 * (user 2026-11-28: the still download icon did not say what it was doing; make it move or say more).
 */
public final class UpdateTag {

    private UpdateTag() {
    }

    /** Runs the arrow while its tag shows on a resumed screen; it stays still when the system has animations off. */
    public static void animate(Drawable arrow, boolean run) {
        if (!(arrow instanceof Animatable moving)) return;
        boolean allowed = Build.VERSION.SDK_INT < Build.VERSION_CODES.O || ValueAnimator.areAnimatorsEnabled();
        if (run && allowed) {
            if (!moving.isRunning()) moving.start();
        } else if (moving.isRunning()) {
            moving.stop();
        }
    }
}
