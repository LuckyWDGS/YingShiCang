package com.fongmi.android.tv.ui.dialog;

import android.app.Activity;
import android.content.DialogInterface;
import android.text.Layout;
import android.widget.Button;
import android.widget.TextView;

import androidx.appcompat.app.AlertDialog;

import com.fongmi.android.tv.api.config.VodConfig;
import com.fongmi.android.tv.maintenance.AddressChoice;
import com.fongmi.android.tv.maintenance.DiagnosticsRunner;
import com.fongmi.android.tv.source.CatalogBook;
import com.fongmi.android.tv.source.CatalogStore;
import com.google.android.material.dialog.MaterialAlertDialogBuilder;

/**
 * 上传日志 pressed, on the TV's settings and on the phone's page: asks each time whether the address of the configuration
 * in use goes along (AddressChoice), then uploads. Back uploads nothing. An address that should not leave the device is
 * not asked about; the result says so.
 */
public final class UploadQuestion {

    private UploadQuestion() {
    }

    public static void upload(Activity activity, DiagnosticsRunner runner) {
        // Another press changes nothing while the log is on its way.
        if (runner.state(DiagnosticsRunner.Job.UPLOAD).step() == DiagnosticsRunner.Step.RUNNING) return;
        AddressChoice choice = AddressChoice.of(inUse());
        if (!choice.asks()) {
            runner.upload(activity, choice, UploadQuestion::inUse);
            return;
        }
        AlertDialog dialog = new MaterialAlertDialogBuilder(activity).setTitle("上传日志")
                .setMessage("把正在使用的配置地址一起发给作者，方便测试和修复？\n\n" + choice.address())
                .setNegativeButton("不附地址", (d, which) -> runner.upload(activity, choice, UploadQuestion::inUse))
                .setPositiveButton("附上地址", (d, which) -> runner.upload(activity, choice.attached(), UploadQuestion::inUse))
                .show();
        // Shown as it is sent: a line that ends inside a word must not get a hyphen of its own (Android 9 and older).
        TextView message = dialog.findViewById(android.R.id.message);
        if (message != null) message.setHyphenationFrequency(Layout.HYPHENATION_FREQUENCY_NONE);
        // A remote needs a focused button to start from, also after a touch; a second press on 上传日志 lands here.
        Button without = dialog.getButton(DialogInterface.BUTTON_NEGATIVE);
        without.setFocusableInTouchMode(true);
        without.requestFocus();
    }

    /** The line in use, not the catalog it came from: until one of its lines loads, that is the address held here. */
    private static String inUse() {
        String address = VodConfig.getUrl();
        CatalogBook.Subscription catalog = CatalogStore.read().find(address);
        return catalog != null && !catalog.sites ? "" : address;
    }
}
