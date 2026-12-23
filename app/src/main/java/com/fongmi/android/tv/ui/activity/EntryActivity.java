package com.fongmi.android.tv.ui.activity;

import android.app.ActivityManager;
import android.content.ContentResolver;
import android.content.Context;
import android.content.Intent;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;

import androidx.fragment.app.FragmentActivity;

import com.fongmi.android.tv.App;
import com.fongmi.android.tv.api.config.LiveConfig;
import com.fongmi.android.tv.api.config.VodConfig;
import com.fongmi.android.tv.bean.Config;
import com.fongmi.android.tv.db.BackupManager;
import com.fongmi.android.tv.diagnostics.DiagnosticLog;
import com.fongmi.android.tv.diagnostics.ExternalControl;
import com.fongmi.android.tv.entry.EntryGate;
import com.fongmi.android.tv.entry.EntryRequest;
import com.fongmi.android.tv.impl.Callback;
import com.fongmi.android.tv.player.extractor.Source;
import com.fongmi.android.tv.server.Server;
import com.fongmi.android.tv.ui.base.BaseActivity;
import com.fongmi.android.tv.utils.FileChooser;
import com.fongmi.android.tv.utils.PermissionUtil;
import com.fongmi.android.tv.utils.UrlUtil;
import com.github.catvod.net.OkHttp;

import java.util.Locale;

/**
 * The part of Home the TV and the phone share: being the app's only one (EntryGate says why that takes care), and doing what other
 * apps ask for.
 */
public abstract class EntryActivity extends BaseActivity {

    private static final EntryGate<EntryActivity, EntryRequest> GATE = new EntryGate<>(home -> !home.isFinishing() && !home.isDestroyed());

    @Override
    protected boolean opens(Bundle savedInstanceState) {
        // One that Android brings back has done what its intent asks for.
        boolean outside = savedInstanceState == null && EntryRequest.isOutside(getIntent());
        EntryRequest request = outside ? EntryRequest.from(getIntent()) : null;
        if (hasClearedTask(GATE.home())) GATE.giveUp();
        EntryGate.Step step = GATE.enter(this, outside, request);
        if (step == EntryGate.Step.OPEN) return true;
        EntryActivity home = GATE.home();
        boolean sameTask = home == null || home.getTaskId() == getTaskId();
        DiagnosticLog.write(this, "home_extra", "step=" + step.name().toLowerCase(Locale.ROOT) + " asks=" + (request == null ? "none" : request.kind().label()) + (sameTask ? "" : " task=other"));
        if (request != null) keepReadable(Uri.parse(request.text()));
        // Gone first: what is started next meets the page that was on top, and a player there takes the new film itself.
        finish();
        if (home == null) startClean();
        else home.takeOver(sameTask);
        return false;
    }

    /** Whether this Home was started with its task cleared of the other. Android may destroy that one only after this one shows; until then it looks as if it stayed. */
    private boolean hasClearedTask(EntryActivity other) {
        int flags = Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TASK;
        return other != null && (getIntent().getFlags() & flags) == flags && other.getTaskId() == getTaskId();
    }

    private void startClean() {
        startActivity(new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER).setClass(this, getClass())
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP | Intent.FLAG_ACTIVITY_SINGLE_TOP));
    }

    private void takeOver(boolean inFront) {
        if (!inFront) comeToFront();
        runAsked();
    }

    /**
     * Shows this Home's task as it is, whatever page lies on top. Up to Android 10 a page started from a task behind another one's
     * is put on top of a player there instead of handing it the film.
     */
    private void comeToFront() {
        int id = getTaskId();
        for (ActivityManager.AppTask task : ((ActivityManager) getSystemService(Context.ACTIVITY_SERVICE)).getAppTasks()) {
            try {
                ActivityManager.RecentTaskInfo info = task.getTaskInfo();
                if (id != (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q ? info.taskId : info.id)) continue;
                task.moveToFront();
                return;
            } catch (IllegalArgumentException ended) {
                // The task of the page that has just finished may be gone by now.
            }
        }
    }

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        GATE.ask(EntryRequest.from(intent));
        runAsked();
    }

    /** The first load is over, whatever came of it: what had started the app is done now, or when the app is next in front. */
    protected void onLoaded() {
        App.whenInFront(page -> runAsked());
    }

    /** At once, also while the configuration loads: the player and the search wait for it themselves. */
    private void runAsked() {
        if (GATE.home() != this) return;
        EntryRequest request = GATE.take();
        if (request == null) return;
        ExternalControl.intent(request.kind().label(), request.text());
        switch (request.kind()) {
            case SEND -> VideoActivity.push(this, request.text());
            case VIEW -> open(Uri.parse(request.text()), request.type());
            case SEARCH -> SearchActivity.start(this, request.text());
        }
    }

    private void open(Uri uri, String type) {
        boolean list = "text/plain".equals(type) || UrlUtil.path(uri).endsWith(".m3u");
        if (!FileChooser.isFileSource(uri)) {
            if (list) loadLive(uri.toString());
            else VideoActivity.start(this, uri.toString());
            return;
        }
        // The page in front asks for the storage permission: one that is covered gets the answer only when it shows again.
        App.whenInFront(page -> PermissionUtil.requestFile(page instanceof FragmentActivity front ? front : this, granted -> FileChooser.getFileUri(uri, file -> {
            dropReadable(uri);
            if (list) loadLive(UrlUtil.toLocalUrl(file));
            else VideoActivity.file(this, file);
        })));
    }

    private void loadLive(String url) {
        if (isFinishing() || isDestroyed()) return;
        LiveConfig.load(Config.find(url, 1), new Callback() {
            @Override
            public void success() {
                LiveActivity.start(EntryActivity.this);
            }
        });
    }

    /** Another app's file may be read only while the page it was handed to is there, and this one goes at once. */
    private void keepReadable(Uri uri) {
        if (!ContentResolver.SCHEME_CONTENT.equals(uri.getScheme())) return;
        try {
            grantUriPermission(getPackageName(), uri, Intent.FLAG_GRANT_READ_URI_PERMISSION);
        } catch (RuntimeException refused) {
            // Not ours to pass on, or no such file: opening it says so.
        }
    }

    private void dropReadable(Uri uri) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O || !ContentResolver.SCHEME_CONTENT.equals(uri.getScheme())) return;
        revokeUriPermission(getPackageName(), uri, Intent.FLAG_GRANT_READ_URI_PERMISSION);
    }

    /** Ends what this Home started for the whole app. */
    protected void close() {
        LiveConfig.get().clear();
        VodConfig.get().clear();
        BackupManager.backup();
        OkHttp.get().clear();
        Source.get().exit();
        Server.get().stop();
    }

    @Override
    protected void onDestroy() {
        if (GATE.leave(this)) close();
        super.onDestroy();
    }
}
