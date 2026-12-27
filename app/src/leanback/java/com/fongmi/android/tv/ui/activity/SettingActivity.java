package com.fongmi.android.tv.ui.activity;

import android.annotation.SuppressLint;
import android.app.Activity;
import android.content.Intent;
import android.graphics.drawable.Drawable;
import android.os.Bundle;
import android.text.TextUtils;
import android.util.TypedValue;
import android.view.KeyEvent;
import android.view.LayoutInflater;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.TextView;

import androidx.core.content.ContextCompat;
import androidx.media3.common.DolbyVisionOutputPolicy;
import androidx.viewbinding.ViewBinding;

import com.fongmi.android.tv.App;
import com.fongmi.android.tv.BuildConfig;
import com.fongmi.android.tv.R;
import com.fongmi.android.tv.Updater;
import com.fongmi.android.tv.api.config.LiveConfig;
import com.fongmi.android.tv.api.config.VodConfig;
import com.fongmi.android.tv.api.config.WallConfig;
import com.fongmi.android.tv.bean.Config;
import com.fongmi.android.tv.bean.Live;
import com.fongmi.android.tv.bean.Site;
import com.fongmi.android.tv.cloudlogin.DriveLoginEntry;
import com.fongmi.android.tv.cloudlogin.DriveLogins;
import com.fongmi.android.tv.databinding.ActivitySettingBinding;
import com.fongmi.android.tv.databinding.ItemSettingFactBinding;
import com.fongmi.android.tv.databinding.ItemSettingInputBinding;
import com.fongmi.android.tv.databinding.ItemSettingRowBinding;
import com.fongmi.android.tv.db.BackupManager;
import com.fongmi.android.tv.diagnostics.DeviceId;
import com.fongmi.android.tv.diagnostics.PlaybackHealth;
import com.fongmi.android.tv.event.ConfigEvent;
import com.fongmi.android.tv.event.RefreshEvent;
import com.fongmi.android.tv.follow.FollowChecker;
import com.fongmi.android.tv.impl.BufferListener;
import com.fongmi.android.tv.impl.Callback;
import com.fongmi.android.tv.impl.ConfigListener;
import com.fongmi.android.tv.impl.DanmakuListener;
import com.fongmi.android.tv.impl.LiveListener;
import com.fongmi.android.tv.impl.SiteListener;
import com.fongmi.android.tv.impl.UaListener;
import com.fongmi.android.tv.maintenance.DiagnosticsRunner;
import com.fongmi.android.tv.maintenance.UpdateNotice;
import com.fongmi.android.tv.player.mpv.MpvUtil;
import com.fongmi.android.tv.setting.DanmakuSetting;
import com.fongmi.android.tv.setting.DecodeSetting;
import com.fongmi.android.tv.setting.PlayerSetting;
import com.fongmi.android.tv.setting.PreloadSetting;
import com.fongmi.android.tv.setting.Setting;
import com.fongmi.android.tv.ui.base.BaseActivity;
import com.fongmi.android.tv.ui.custom.UpdateTag;
import com.fongmi.android.tv.ui.dialog.BufferDialog;
import com.fongmi.android.tv.ui.dialog.ConfigDialog;
import com.fongmi.android.tv.ui.dialog.DanmakuApiDialog;
import com.fongmi.android.tv.ui.dialog.DohDialog;
import com.fongmi.android.tv.ui.dialog.LiveDialog;
import com.fongmi.android.tv.ui.dialog.MpvConfDialog;
import com.fongmi.android.tv.ui.dialog.PreloadDialog;
import com.fongmi.android.tv.ui.dialog.RestoreDialog;
import com.fongmi.android.tv.ui.dialog.SiteDialog;
import com.fongmi.android.tv.ui.dialog.SourceLineDialog;
import com.fongmi.android.tv.source.CatalogStore;
import com.fongmi.android.tv.source.SourceManager;
import com.fongmi.android.tv.ui.dialog.UaDialog;
import com.fongmi.android.tv.utils.FileUtil;
import com.fongmi.android.tv.utils.Notify;
import com.fongmi.android.tv.utils.PermissionUtil;
import com.fongmi.android.tv.utils.ResUtil;
import com.fongmi.android.tv.utils.Task;
import com.github.catvod.bean.Doh;
import com.github.catvod.net.OkHttp;

import org.greenrobot.eventbus.Subscribe;
import org.greenrobot.eventbus.ThreadMode;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;
import java.util.function.IntSupplier;
import java.util.function.Supplier;

/**
 * Settings, laid out as the mock-up the user picked on 2026-12-07 (direction B): the five tabs on the left, the open
 * tab's rows in the middle, and on the right a panel that explains the row last focused or tapped and lists its choices.
 * A row shows only its name and what it stands at. The second-level pages (预载设置, 解码与高级, 日志上传与诊断) are
 * drawn in the same place. No preference key or value changed with the layout.
 */
public class SettingActivity extends BaseActivity implements ConfigListener, SiteListener, LiveListener, DohDialog.Listener, UaListener, BufferListener, DanmakuListener {

    private static final int SOURCES = 0, PLAYBACK = 1, DANMAKU = 2, GENERAL = 3, ABOUT = 4, PRELOAD = 5, ADVANCED = 6, DIAGNOSTICS = 7;
    /** LINK opens a window or a page (arrow), TOGGLE is a switch, CHOICE goes to its next value, ACTION does something at once. */
    private static final int LINK = 0, TOGGLE = 1, CHOICE = 2, ACTION = 3, INFO = 4, INPUT = 5, GROUP = 6;
    private static final int[] NAV_ICONS = {R.drawable.ic_setting_sources, R.drawable.ic_setting_play, R.drawable.ic_setting_danmaku, R.drawable.ic_setting_general, R.drawable.ic_setting_update};
    private static final int NAV_ICON_DP = 24;

    private ActivitySettingBinding mBinding;
    private final Page[] pages = new Page[8];
    private TextView[] nav;
    private int page = -1;
    /** The row a second-level page was opened from; Back returns focus to it. */
    private Row opener;
    /**
     * The row the panel on the right is about: the one last focused or tapped, none while the remote is on a tab. A tap
     * moves no focus, so the rows that answer only in the panel seemed to do nothing on a phone (user 2026-12-23).
     */
    private Row described;
    /** While a page is being swapped, focus passes over the first tab; that must not open it. */
    private boolean switching;
    private Row update;
    private String cache;
    private String driveStatus = "";
    private boolean driveOpening;
    // The logins as they were when the plugin's window was opened from here; null before that.
    private DriveLogins.Stored driveStored;
    private final Object driveLock = new Object();
    private Drawable updateArrow;
    private boolean resumed;
    /** The progress notice is up for a switch of the configuration. */
    private boolean loading;
    private final Runnable updateObserver = this::setUpdateText;
    private EditText mediaUrl;
    /** What 取消当前测速／上传 answered; it holds until something runs or ends again. */
    private String cancelAnswer = "";
    /** The upload and the speed samples themselves; the phone's diagnostics page runs the same. */
    private final DiagnosticsRunner runner = new DiagnosticsRunner(this::jobChanged);
    private Row upload, cancel;

    private static class Page {
        final int title, hint, tab, icon;
        final List<Row> rows = new ArrayList<>();
        ViewGroup group;

        Page(int title, int hint, int tab, int icon) {
            this.title = title;
            this.hint = hint;
            this.tab = tab;
            this.icon = icon;
        }
    }

    /** A line of the panel on the right: one of a row's choices (ticked when current), or a name with its value. */
    private static class Fact {
        final String name, value;
        final boolean check;

        Fact(String name, String value, boolean check) {
            this.name = name;
            this.value = value;
            this.check = check;
        }
    }

    private static class Row {
        final int type, name, hint;
        IntSupplier keys;
        Supplier<String> value, text, status, report;
        Supplier<String[]> options;
        IntSupplier selected;
        Supplier<List<Fact>> facts;
        BooleanSupplier on, visible;
        Runnable click, hold;
        ItemSettingRowBinding binding;
        View view;

        Row(int type, int name, int hint) {
            this.type = type;
            this.name = name;
            this.hint = hint;
        }

        Row when(BooleanSupplier visible) {
            this.visible = visible;
            return this;
        }

        Row hold(Runnable hold) {
            this.hold = hold;
            return this;
        }

        /** Every value a choice can take, in order, and which one it stands at: the panel lists them. */
        Row options(Supplier<String[]> options, IntSupplier selected) {
            this.options = options;
            this.selected = selected;
            return this;
        }

        Row facts(Supplier<List<Fact>> facts) {
            this.facts = facts;
            return this;
        }

        Row status(Supplier<String> status) {
            this.status = status;
            return this;
        }

        Row keys(int keys) {
            return keys(() -> keys);
        }

        /** Which key does what, where that changes with the row's answer; 0 leaves the line out. */
        Row keys(IntSupplier keys) {
            this.keys = keys;
            return this;
        }

        boolean shown() {
            return visible == null || visible.getAsBoolean();
        }

        boolean focusable() {
            return type != GROUP && shown();
        }
    }

    public static void start(Activity activity) {
        activity.startActivity(new Intent(activity, SettingActivity.class));
    }

    @Override
    protected ViewBinding getBinding() {
        return mBinding = ActivitySettingBinding.inflate(getLayoutInflater());
    }

    @Override
    protected void initView(Bundle savedInstanceState) {
        cache = getString(R.string.setting_home_loading);
        buildPages();
        initNav(savedInstanceState);
        fitAbout();
        fitShortScreen();
        setUpdateText();
        setCacheText();
    }

    // ---- pages -------------------------------------------------------------------------------------------------

    private Row link(int name, int hint, Supplier<String> value, Runnable click) {
        Row row = new Row(LINK, name, hint);
        row.value = value;
        row.click = click;
        return row;
    }

    private Row choice(int name, int hint, Supplier<String> value, Runnable click) {
        Row row = new Row(CHOICE, name, hint);
        row.value = value;
        row.click = click;
        return row;
    }

    private Row action(int name, int hint, Runnable click) {
        Row row = new Row(ACTION, name, hint);
        row.click = click;
        return row;
    }

    private Row toggle(int name, int hint, BooleanSupplier on, Consumer<Boolean> put) {
        Row row = new Row(TOGGLE, name, hint);
        row.on = on;
        row.click = () -> put.accept(!on.getAsBoolean());
        return row;
    }

    private Row group(int name) {
        return new Row(GROUP, name, 0);
    }

    private String or(String text, int empty) {
        return text == null || text.isBlank() ? getString(empty) : text;
    }

    private static int within(int index, int length) {
        return Math.max(0, Math.min(length - 1, index));
    }

    private boolean exo() {
        return PlayerSetting.isExo();
    }

    private boolean mpv() {
        return !PlayerSetting.isExo();
    }

    private boolean danmakuApi() {
        return DanmakuSetting.isLoad() && !TextUtils.isEmpty(DanmakuSetting.getEffectiveApiUrl());
    }

    private void buildPages() {
        Page sources = pages[SOURCES] = new Page(R.string.setting_home_sources, R.string.setting_home_sources_hint, SOURCES, R.drawable.ic_setting_sources);
        sources.rows.add(group(R.string.setting_home_group_vod));
        sources.rows.add(link(R.string.setting_home_lines, R.string.setting_home_lines_hint, () -> or(VodConfig.get().getConfig().getName(), R.string.setting_home_unselected), () -> SourceLineDialog.showOn(this)));
        sources.rows.add(link(R.string.setting_home_vod_home, R.string.setting_home_vod_home_hint, () -> or(VodConfig.get().getHome().getName(), R.string.setting_home_unselected), () -> SiteDialog.create().action().show(this)));
        // The older dialog stays for what the line dialog cannot do: a local file as the configuration, and changing
        // the address of the one in use without losing its history (user 2026-12-06).
        sources.rows.add(link(R.string.setting_home_manual, R.string.setting_home_manual_hint, null, () -> ConfigDialog.create().vod().show(this)).hold(() -> ConfigDialog.create().vod().edit().show(this)));
        sources.rows.add(group(R.string.setting_home_group_live));
        // With a live catalog the row opens 直播线路 (its lines, and 添加 for a new address); else the address dialog.
        sources.rows.add(link(R.string.setting_home_live, R.string.setting_home_live_hint, () -> or(LiveConfig.getDesc(), R.string.setting_home_unset), this::openLive).hold(() -> ConfigDialog.create().live().edit().show(this)));
        sources.rows.add(link(R.string.setting_home_live_home, R.string.setting_home_live_home_hint, () -> or(LiveConfig.get().getHome().getName(), R.string.setting_home_unselected), () -> LiveDialog.create().action().show(this)));
        sources.rows.add(group(R.string.setting_home_group_drive));
        // The plugin owns the logins: the panel says which drives are in, and OK opens the plugin's own window (user 2026-12-12).
        Row drive = link(R.string.setting_drive, R.string.setting_home_drive_hint, this::driveValue, this::openDriveLogin);
        // Until the configuration has loaded its sources are not known: that is not a plugin without the window (#69).
        drive.text = () -> getString(switch (DriveLoginEntry.state()) {
            case PRESENT -> R.string.setting_home_drive_hint;
            case LOADING -> R.string.setting_home_drive_hint_loading;
            case ABSENT -> R.string.setting_home_drive_hint_status;
            case SKIPPED -> R.string.setting_home_drive_hint_skipped;
        });
        sources.rows.add(drive.facts(this::driveFacts).status(() -> driveStatus));

        String[] engine = ResUtil.getStringArray(R.array.select_engine);
        String[] engineShort = ResUtil.getStringArray(R.array.setting_home_engine_short);
        String[] scale = ResUtil.getStringArray(R.array.select_scale);
        Page playback = pages[PLAYBACK] = new Page(R.string.setting_home_playback, R.string.setting_home_playback_hint, PLAYBACK, R.drawable.ic_setting_playback);
        playback.rows.add(group(R.string.setting_home_group_player));
        playback.rows.add(choice(R.string.player_engine, R.string.setting_home_engine_hint, () -> engineShort[within(PlayerSetting.getEngine(), engineShort.length)], () -> PlayerSetting.putEngine((PlayerSetting.getEngine() + 1) % engine.length)).options(() -> engine, PlayerSetting::getEngine));
        playback.rows.add(choice(R.string.setting_home_scale, R.string.setting_home_scale_hint, () -> scale[within(PlayerSetting.getScale(), scale.length)], () -> PlayerSetting.putScale((PlayerSetting.getScale() + 1) % scale.length)).options(() -> scale, PlayerSetting::getScale));
        // Only Exo reads these two (ExoUtil); they are kept, not shown, while MPV is the engine.
        playback.rows.add(toggle(R.string.setting_home_quality, R.string.setting_home_quality_hint, PlayerSetting::isHighestQualityPreferred, PlayerSetting::putHighestQualityPreferred).when(this::exo));
        playback.rows.add(group(R.string.setting_home_group_playing));
        playback.rows.add(toggle(R.string.player_adblock, R.string.setting_home_adblock_hint, Setting::isAdblock, Setting::putAdblock).when(this::exo));
        playback.rows.add(toggle(R.string.player_background, R.string.setting_home_background_hint, PlayerSetting::isBackgroundOn, on -> PlayerSetting.putBackground(on ? 1 : 0)));
        playback.rows.add(toggle(R.string.setting_chapter_marker, R.string.setting_home_chapter_hint, PlayerSetting::isChapterMarker, PlayerSetting::putChapterMarker));
        playback.rows.add(group(R.string.setting_home_group_more));
        Row preloadLink = link(R.string.player_preload_setting, R.string.setting_home_preload_hint, PreloadSetting::getEnabledText, null).keys(R.string.setting_home_key_enter);
        preloadLink.click = () -> open(PRELOAD, preloadLink);
        playback.rows.add(preloadLink);
        Row advancedLink = link(R.string.setting_home_advanced, R.string.setting_home_advanced_hint, null, null).keys(R.string.setting_home_key_enter);
        advancedLink.click = () -> open(ADVANCED, advancedLink);
        playback.rows.add(advancedLink);

        Page preload = pages[PRELOAD] = new Page(R.string.player_preload_setting, 0, PLAYBACK, R.drawable.ic_setting_preload);
        preload.rows.add(choice(R.string.player_preload, R.string.setting_home_preload_on_hint, PreloadSetting::getEnabledText, () -> PreloadSetting.putEnabled(!(exo() ? PreloadSetting.isEnabledForShortDrama() : PreloadSetting.isEnabled()))));
        preload.rows.add(choice(R.string.player_preload_next, R.string.setting_home_preload_next_hint, PreloadSetting::getNextEpisodeText, () -> PreloadSetting.putNextEpisodeEnabled(!PreloadSetting.isNextEpisodeEnabledForShortDrama())).when(() -> PreloadSetting.isEnabledForShortDrama() && exo()));
        preload.rows.add(link(R.string.player_preload_threads, R.string.setting_home_preload_threads_hint, () -> getString(R.string.player_preload_threads_value, PreloadSetting.getThreads()), () -> PreloadDialog.show(this, PreloadDialog.THREADS)).when(() -> PreloadSetting.isEnabled() && exo()));
        preload.rows.add(link(R.string.player_preload_size, R.string.setting_home_preload_size_hint, () -> FileUtil.byteCountToDisplaySize(PreloadSetting.getSizeBytes()), () -> PreloadDialog.show(this, PreloadDialog.SIZE)).when(() -> PreloadSetting.isEnabled() && exo()));
        preload.rows.add(link(R.string.player_preload_time, R.string.setting_home_preload_time_hint, () -> getString(R.string.player_preload_time_value, PreloadSetting.getTimeSeconds()), () -> PreloadDialog.show(this, PreloadDialog.TIME)).when(PreloadSetting::isEnabled));

        String[] render = ResUtil.getStringArray(R.array.select_render);
        String[] dolbyAll = ResUtil.getStringArray(R.array.select_dolby_vision_output);
        String[] dolby = Arrays.copyOf(dolbyAll, Math.min(dolbyAll.length, DolbyVisionOutputPolicy.ASSUME_UNSUPPORTED + 1));
        Page advanced = pages[ADVANCED] = new Page(R.string.setting_home_advanced, 0, PLAYBACK, R.drawable.ic_setting_advanced);
        advanced.rows.add(group(R.string.setting_home_group_decode));
        advanced.rows.add(toggle(R.string.player_video_decode, R.string.setting_home_video_decode_hint, DecodeSetting::isVideoPrefer, DecodeSetting::putVideoPrefer).when(this::exo));
        advanced.rows.add(toggle(R.string.player_audio_decode, R.string.setting_home_audio_decode_hint, DecodeSetting::isAudioPrefer, DecodeSetting::putAudioPrefer).when(this::exo));
        advanced.rows.add(toggle(R.string.player_audio_pass_through, R.string.setting_home_pass_through_hint, DecodeSetting::isAudioPassThrough, DecodeSetting::putAudioPassThrough));
        advanced.rows.add(toggle(R.string.setting_home_aac, R.string.setting_home_aac_hint, DecodeSetting::isPreferAAC, DecodeSetting::putPreferAAC).when(this::exo));
        advanced.rows.add(toggle(R.string.player_tunnel, R.string.setting_home_tunnel_hint, DecodeSetting::isTunnel, DecodeSetting::putTunnel).when(this::exo));
        advanced.rows.add(choice(R.string.player_dolby_vision_output, R.string.setting_home_dolby_hint, () -> dolby[within(DecodeSetting.getDolbyVisionOutputPolicy(), dolby.length)], () -> DecodeSetting.putDolbyVisionOutputPolicy((DecodeSetting.getDolbyVisionOutputPolicy() + 1) % (DolbyVisionOutputPolicy.ASSUME_UNSUPPORTED + 1))).options(() -> dolby, DecodeSetting::getDolbyVisionOutputPolicy));
        advanced.rows.add(group(R.string.setting_home_group_render));
        advanced.rows.add(choice(R.string.player_render, R.string.setting_home_render_hint, () -> render[within(PlayerSetting.getRender(), render.length)], () -> PlayerSetting.putRender((PlayerSetting.getRender() + 1) % render.length)).options(() -> render, PlayerSetting::getRender));
        advanced.rows.add(link(R.string.player_buffer, R.string.setting_home_buffer_hint, () -> getString(R.string.setting_home_buffer_value, PlayerSetting.getBuffer()), () -> BufferDialog.show(this)).when(this::exo));
        advanced.rows.add(group(R.string.setting_home_group_mpv));
        advanced.rows.add(toggle(R.string.player_mpv_gpu_next, R.string.setting_home_gpu_next_hint, PlayerSetting::isMpvGpuNext, PlayerSetting::putMpvGpuNext).when(this::mpv));
        advanced.rows.add(toggle(R.string.setting_home_vulkan, R.string.setting_home_vulkan_hint, PlayerSetting::isMpvVulkan, PlayerSetting::putMpvVulkan).when(() -> mpv() && MpvUtil.isVulkanSupported()));
        advanced.rows.add(link(R.string.player_mpv_conf, R.string.setting_home_mpv_conf_hint, null, () -> MpvConfDialog.show(this)).when(this::mpv));
        advanced.rows.add(group(R.string.setting_home_group_network));
        advanced.rows.add(link(R.string.player_ua, R.string.setting_home_ua_hint, null, () -> UaDialog.show(this)));

        Page danmaku = pages[DANMAKU] = new Page(R.string.setting_home_danmaku, R.string.setting_home_danmaku_hint, DANMAKU, R.drawable.ic_setting_danmaku);
        danmaku.rows.add(toggle(R.string.danmaku_load, R.string.setting_home_danmaku_load_hint, DanmakuSetting::isLoad, DanmakuSetting::putLoad));
        danmaku.rows.add(link(R.string.setting_home_danmaku_api, R.string.setting_home_danmaku_api_hint, () -> getString(TextUtils.isEmpty(DanmakuSetting.getEffectiveApiUrl()) ? R.string.none : R.string.yes), () -> DanmakuApiDialog.show(this)).when(DanmakuSetting::isLoad));
        danmaku.rows.add(toggle(R.string.setting_home_danmaku_auto, R.string.setting_home_danmaku_auto_hint, DanmakuSetting::isAuto, DanmakuSetting::putAuto).when(this::danmakuApi));
        danmaku.rows.add(toggle(R.string.setting_home_danmaku_spider, R.string.setting_home_danmaku_spider_hint, DanmakuSetting::isSpiderFirst, DanmakuSetting::putSpiderFirst).when(() -> danmakuApi() && DanmakuSetting.isAuto()));

        String[] size = ResUtil.getStringArray(R.array.select_size);
        Page general = pages[GENERAL] = new Page(R.string.setting_home_general, R.string.setting_home_general_hint, GENERAL, R.drawable.ic_setting_general);
        general.rows.add(group(R.string.setting_home_group_records));
        general.rows.add(toggle(R.string.setting_follow, R.string.setting_home_follow_hint, Setting::isFollow, FollowChecker::enable));
        general.rows.add(toggle(R.string.setting_incognito, R.string.setting_home_incognito_hint, Setting::isIncognito, Setting::putIncognito));
        general.rows.add(choice(R.string.setting_home_size, R.string.setting_home_size_hint, () -> size[within(PlayerSetting.getSize(), size.length)], () -> {
            PlayerSetting.putSize((PlayerSetting.getSize() + 1) % size.length);
            RefreshEvent.size();
        }).options(() -> size, () -> within(PlayerSetting.getSize(), size.length)));
        general.rows.add(group(R.string.setting_home_group_network));
        general.rows.add(link(R.string.setting_home_doh, R.string.setting_home_doh_hint, this::getDohName, () -> DohDialog.create().index(getDohIndex()).show(this)));
        general.rows.add(group(R.string.setting_home_group_data));
        Row clear = action(R.string.setting_home_cache, R.string.setting_home_cache_hint, this::onCache).keys(R.string.setting_home_key_clear);
        clear.value = () -> cache;
        general.rows.add(clear.facts(() -> List.of(new Fact(getString(R.string.setting_home_cache_size), cache, false))));
        general.rows.add(action(R.string.setting_backup, R.string.setting_home_backup_hint, this::onBackup).keys(R.string.setting_home_key_backup));
        general.rows.add(link(R.string.setting_restore, R.string.setting_home_restore_hint, null, this::onRestore));

        Page about = pages[ABOUT] = new Page(R.string.setting_home_about, R.string.setting_home_about_hint, ABOUT, R.drawable.ic_setting_about);
        update = link(R.string.setting_update, R.string.setting_home_update_hint, () -> BuildConfig.VERSION_NAME, () -> Updater.create().force().start(this)).keys(R.string.setting_home_key_check);
        // A build without a mirror address asks GitHub only (UpdateMirror).
        update.text = () -> getString(R.string.setting_home_update_hint) + (BuildConfig.UPDATE_MIRROR_URL.isEmpty() ? "" : getString(R.string.setting_home_update_mirror));
        about.rows.add(update.facts(() -> List.of(
                new Fact(getString(R.string.setting_home_update_current), BuildConfig.VERSION_NAME, false),
                new Fact(getString(R.string.setting_home_update_latest), or(UpdateNotice.available(), R.string.setting_home_update_none), false))));
        Row diagnosticsLink = link(R.string.setting_version, R.string.setting_home_diagnostics_hint, null, null).keys(R.string.setting_home_key_enter);
        diagnosticsLink.click = () -> open(DIAGNOSTICS, diagnosticsLink);
        about.rows.add(diagnosticsLink);

        // What MaintenanceActivity holds on the phone, as rows here (the same DiagnosticsRunner does the work). The TV's
        // page has no 最高画质优先 (under 播放), no second 检查更新 and no 返回 button.
        Page diagnostics = pages[DIAGNOSTICS] = new Page(R.string.setting_version, 0, ABOUT, R.drawable.ic_setting_diagnostics);
        diagnostics.rows.add(group(R.string.setting_home_group_upload));
        diagnostics.rows.add(upload = uploadRow());
        diagnostics.rows.add(group(R.string.setting_home_group_probe));
        diagnostics.rows.add(new Row(INPUT, R.string.setting_home_media_url, R.string.setting_home_media_url_hint));
        diagnostics.rows.add(probeRow(R.string.setting_home_probe_previous, DiagnosticsRunner.Job.LAST_LINE, () -> runner.probe(true, null)).facts(this::sampleFacts));
        diagnostics.rows.add(probeRow(R.string.setting_home_probe_typed, DiagnosticsRunner.Job.TYPED, () -> runner.probe(false, mediaUrl.getText().toString())));
        diagnostics.rows.add(cancel = action(R.string.setting_home_probe_cancel, R.string.setting_home_probe_cancel_hint, () -> cancelAnswer = runner.cancel()).status(() -> cancelAnswer));

        for (Page item : pages) inflate(item);
    }

    private void jobChanged(DiagnosticsRunner.Job job) {
        // 取消 came when the server already had the log. The panel then turns to the upload with its number: by touch its
        // row cannot be looked at without sending another.
        if (described == cancel && !cancelAnswer.isEmpty() && job == DiagnosticsRunner.Job.UPLOAD
                && runner.state(job).step() == DiagnosticsRunner.Step.DONE) described = upload;
        cancelAnswer = "";
        // The word in the row and the panel's text together: drawn apart, the row went on saying 上传中….
        if (!isFinishing() && !isDestroyed()) refresh();
    }

    /**
     * 上传日志 (user 2026-12-23): how it went stands in its row; in the panel it takes the explanation's place, with the
     * device ID under it, which a user is asked for, and the number of a confirmed upload. A phone on its side is 442dp
     * high: with the explanation, the log's size and the key line there as well, the number did not fit.
     */
    private Row uploadRow() {
        Supplier<DiagnosticsRunner.State> state = () -> runner.state(DiagnosticsRunner.Job.UPLOAD);
        BooleanSupplier idle = () -> state.get().step() == DiagnosticsRunner.Step.IDLE;
        Row row = action(R.string.setting_home_upload, R.string.setting_home_upload_hint, () -> runner.upload(this));
        row.value = () -> state.get().word();
        row.text = () -> idle.getAsBoolean() ? getString(R.string.setting_home_upload_hint) : "";
        row.report = () -> state.get().report();
        // While it uploads there is no key to name either: a press changes nothing.
        row.keys(() -> switch (state.get().step()) {
            case RUNNING, DONE -> 0;
            default -> R.string.setting_home_key_upload;
        });
        return row.status(() -> state.get().text()).facts(() -> {
            Fact device = new Fact(getString(R.string.setting_home_device_id), DeviceId.get(this), false);
            return idle.getAsBoolean() ? List.of(device, new Fact(getString(R.string.setting_home_log_usage), DiagnosticsRunner.usage(this), false)) : List.of(device);
        });
    }

    /** One of the two speed tests: the figure, or how it ended, stands in its row and the whole answer in the panel. */
    private Row probeRow(int name, DiagnosticsRunner.Job job, Runnable click) {
        Row row = action(name, R.string.setting_home_probe_hint, click).keys(R.string.setting_home_key_test);
        row.value = () -> runner.state(job).word();
        return row.status(() -> or(runner.state(job).text(), R.string.setting_home_ready));
    }

    private String driveValue() {
        int good = 0, failing = 0;
        for (DriveLogins.Status status : DriveLogins.statuses()) {
            if (status.scanned() && status.failing()) failing++;
            else if (status.scanned()) good++;
        }
        if (failing > 0) return good == 0 ? getString(R.string.setting_home_drive_failing_count, failing) : getString(R.string.setting_home_drive_both_count, good, failing);
        return good == 0 ? getString(R.string.setting_home_drive_none) : getString(R.string.setting_home_drive_count, good);
    }

    private List<Fact> driveFacts() {
        List<Fact> facts = new ArrayList<>();
        for (DriveLogins.Status status : DriveLogins.statuses()) {
            int text = !status.scanned() ? R.string.setting_home_drive_none : status.failing() ? R.string.setting_home_drive_failing : R.string.setting_home_drive_scanned;
            facts.add(new Fact(status.name(), getString(text), false));
        }
        return facts;
    }

    /**
     * The plugin shows its own window over this screen; the first call may wait for the plugin to load, and
     * for the configuration when it has not loaded yet (#69).
     */
    private void openDriveLogin() {
        if (driveOpening) return;
        driveOpening = true;
        driveStatus = getString(DriveLoginEntry.state() == DriveLoginEntry.State.LOADING ? R.string.setting_home_drive_waiting : R.string.setting_home_drive_opening);
        Task.executor().execute(() -> {
            isDriveRenewed(true);
            DriveLoginEntry.Outcome outcome = DriveLoginEntry.open(() -> !isFinishing() && !isDestroyed());
            App.post(() -> {
                driveOpening = false;
                driveStatus = switch (outcome) {
                    case SHOWN, LEFT -> "";
                    case FAILED -> getString(R.string.setting_home_drive_failed);
                    case NOT_READY -> getString(R.string.setting_home_drive_not_ready);
                    case NO_SITE, NO_ENTRY -> getString(R.string.setting_home_drive_no_entry);
                    case SKIPPED -> getString(R.string.setting_home_drive_skipped);
                };
                if (!isFinishing() && !isDestroyed()) refresh();
            });
        });
    }

    /**
     * Compared with what was stored when the window was opened, and that goes on as the new measure. Opened again at once, it
     * is the opening that finds the login made before: it used to take it for the measure, and the change was never seen.
     */
    private boolean isDriveRenewed(boolean opening) {
        synchronized (driveLock) {
            if (driveStored == null && !opening) return false;
            DriveLogins.Stored before = driveStored;
            driveStored = DriveLogins.stored();
            return before != null && DriveLogins.renewed(before, driveStored);
        }
    }

    /** The plugin's window has closed: what it stored may have changed. */
    @Override
    public void onWindowFocusChanged(boolean hasFocus) {
        super.onWindowFocusChanged(hasFocus);
        if (!hasFocus || pages[0] == null) return;
        Task.executor().execute(() -> {
            DriveLogins.note();
            if (isDriveRenewed(false)) App.post(() -> {
                if (!isFinishing() && !isDestroyed()) refresh();
            });
        });
        refresh();
    }

    /** The last playback's own numbers, as the phone's page words them. */
    private List<Fact> sampleFacts() {
        PlaybackHealth.Summary summary = PlaybackHealth.lastSummary();
        if (summary == null) return List.of(new Fact(getString(R.string.setting_home_sample_none), null, false));
        List<Fact> facts = new ArrayList<>();
        facts.add(new Fact(getString(R.string.setting_home_sample_startup), summary.startupMs() + " ms", false));
        facts.add(new Fact(getString(R.string.setting_home_sample_played), summary.playedMs() / 1000 + " s", false));
        facts.add(new Fact(getString(R.string.setting_home_sample_buffered), summary.bufferedMs() / 1000 + " s · " + summary.buffers() + " 次", false));
        if (!TextUtils.isEmpty(summary.error())) facts.add(new Fact(getString(R.string.setting_home_sample_error), summary.error(), false));
        return facts;
    }

    @SuppressLint("ClickableViewAccessibility")
    private void inflate(Page item) {
        LinearLayout group = new LinearLayout(this);
        group.setOrientation(LinearLayout.VERTICAL);
        item.group = group;
        item.group.setVisibility(View.GONE);
        mBinding.rows.addView(item.group, new ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        LayoutInflater inflater = getLayoutInflater();
        for (Row row : item.rows) {
            if (row.type == GROUP) {
                TextView label = new TextView(this, null, 0, R.style.SettingHomeGroup);
                label.setText(row.name);
                LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
                params.setMargins(ResUtil.dp2px(2), ResUtil.dp2px(item.rows.indexOf(row) == 0 ? 0 : 10), 0, ResUtil.dp2px(10));
                item.group.addView(row.view = label, params);
                continue;
            }
            if (row.type == INPUT) {
                mediaUrl = ItemSettingInputBinding.inflate(inflater, item.group, false).getRoot();
                mediaUrl.setHint(R.string.setting_home_media_url_input);
                row.view = mediaUrl;
                // It keeps the focus while other rows are tapped, so the next tap on it is no focus event. (Not a click
                // listener: with one, Android no longer opens the keyboard for the remote's OK.)
                mediaUrl.setOnTouchListener((view, event) -> {
                    if (event.getAction() != MotionEvent.ACTION_UP) return false;
                    described = row;
                    describe();
                    return false;
                });
            } else {
                row.binding = ItemSettingRowBinding.inflate(inflater, item.group, false);
                row.view = row.binding.getRoot();
                row.binding.label.setText(row.name);
                row.binding.arrow.setVisibility(row.type == LINK ? View.VISIBLE : View.GONE);
                row.binding.toggle.setVisibility(row.type == TOGGLE ? View.VISIBLE : View.GONE);
                row.view.setClickable(row.click != null);
                // The panel turns to the row pressed, since a finger moves no focus. The row is not marked for it: least of
                // all with setSelected, which its switch is drawn from (user 2026-12-23).
                if (row.click != null) row.view.setOnClickListener(view -> {
                    described = row;
                    row.click.run();
                    refresh();
                });
                if (row.hold != null) row.view.setOnLongClickListener(view -> {
                    described = row;
                    describe();
                    row.hold.run();
                    return true;
                });
            }
            row.view.setOnFocusChangeListener((view, focused) -> {
                if (!focused) return;
                described = row;
                describe();
                view.post(() -> showHeading(item, view));
            });
            row.view.setOnKeyListener((view, code, event) -> onRowKey(item, row, code, event));
            item.group.addView(row.view);
        }
    }

    /** Values and which rows show, for every page: a change in one (the engine) decides rows in another. */
    private void refresh() {
        for (Page item : pages) {
            Row group = null;
            boolean any = false;
            for (Row row : item.rows) {
                if (row.type == GROUP) {
                    // A heading stays only while one of its rows does (MPV's, with Exo as the engine, does not).
                    if (group != null) group.view.setVisibility(any ? View.VISIBLE : View.GONE);
                    group = row;
                    any = false;
                    continue;
                }
                boolean shown = row.shown();
                any |= shown;
                row.view.setVisibility(shown ? View.VISIBLE : View.GONE);
                if (row.binding == null) continue;
                String value = row.value == null ? "" : row.value.get();
                row.binding.value.setVisibility(TextUtils.isEmpty(value) ? View.GONE : View.VISIBLE);
                row.binding.value.setText(value);
                if (row.type == TOGGLE) row.binding.toggle.setSelected(row.on.getAsBoolean());
            }
            if (group != null) group.view.setVisibility(any ? View.VISIBLE : View.GONE);
        }
        describe();
    }

    // ---- the panel on the right --------------------------------------------------------------------------------

    /** Says what the row focused or tapped is for and lists its choices; with the remote on a tab, what the tab holds. */
    private void describe() {
        if (page < 0) return;
        Page item = pages[page];
        Row row = described != null && described.shown() && item.rows.contains(described) ? described : null;
        mBinding.detailIcon.setImageResource(item.icon);
        mBinding.detailTitle.setText(row == null ? item.title : row.name);
        String text = row == null ? (item.hint == 0 ? "" : getString(item.hint)) : row.text != null ? row.text.get() : row.hint == 0 ? "" : getString(row.hint);
        mBinding.detailText.setText(text);
        mBinding.detailText.setVisibility(text.isEmpty() ? View.GONE : View.VISIBLE);
        List<Fact> facts = new ArrayList<>();
        boolean current = false;
        if (row == null) {
            // Nothing more to say about a tab.
        } else if (row.type == TOGGLE) {
            boolean on = row.on.getAsBoolean();
            facts.add(new Fact(getString(R.string.setting_home_on), null, on));
            facts.add(new Fact(getString(R.string.setting_home_off), null, !on));
        } else if (row.options != null) {
            String[] options = row.options.get();
            int selected = row.selected.getAsInt();
            for (int i = 0; i < options.length; i++) facts.add(new Fact(options[i], null, i == selected));
        } else if (row.facts != null) {
            facts.addAll(row.facts.get());
        } else if (row.status == null && row.value != null && !TextUtils.isEmpty(row.value.get())) {
            // The row may have cut a long name short; here it is whole. (A row that answers has said it in full above.)
            facts.add(new Fact(row.value.get(), null, false));
            current = true;
        }
        mBinding.detailCaption.setVisibility(current ? View.VISIBLE : View.GONE);
        mBinding.detailCaption.setText(R.string.setting_home_current);
        mBinding.detailFacts.removeAllViews();
        mBinding.detailFacts.setVisibility(facts.isEmpty() ? View.GONE : View.VISIBLE);
        for (Fact fact : facts) {
            ItemSettingFactBinding line = ItemSettingFactBinding.inflate(getLayoutInflater(), mBinding.detailFacts, true);
            line.name.setText(fact.name);
            line.value.setText(fact.value);
            line.value.setVisibility(fact.value == null ? View.GONE : View.VISIBLE);
            line.check.setVisibility(fact.check ? View.VISIBLE : View.GONE);
        }
        String status = row == null || row.status == null ? "" : row.status.get();
        mBinding.detailStatus.setText(status);
        mBinding.detailStatus.setVisibility(TextUtils.isEmpty(status) ? View.GONE : View.VISIBLE);
        String report = row == null || row.report == null ? "" : row.report.get();
        mBinding.detailReport.setText(getString(R.string.setting_home_report, report));
        mBinding.detailReport.setVisibility(report.isEmpty() ? View.GONE : View.VISIBLE);
        int keys = row == null ? (page == item.tab ? R.string.setting_home_key_tab : 0) : keys(row);
        mBinding.detailKeys.setText(keys == 0 ? "" : getString(keys));
        mBinding.detailKeys.setVisibility(keys == 0 ? View.GONE : View.VISIBLE);
    }

    private int keys(Row row) {
        if (row.keys != null) return row.keys.getAsInt();
        switch (row.type) {
            case TOGGLE:
            case CHOICE:
                return R.string.setting_home_key_toggle;
            case LINK:
                return row.hold != null ? R.string.setting_home_key_open_hold : R.string.setting_home_key_open;
            case INPUT:
                return R.string.setting_home_key_input;
            case ACTION:
                return R.string.setting_home_key_run;
            default:
                return 0;
        }
    }

    // ---- moving about ------------------------------------------------------------------------------------------

    private void initNav(Bundle saved) {
        nav = new TextView[]{mBinding.navSources, mBinding.navPlayback, mBinding.navDanmaku, mBinding.navGeneral, mBinding.navAbout};
        for (int i = 0; i < nav.length; i++) {
            final int tab = i;
            Drawable icon = ContextCompat.getDrawable(this, NAV_ICONS[i]);
            if (icon != null) icon.setBounds(0, 0, ResUtil.dp2px(NAV_ICON_DP), ResUtil.dp2px(NAV_ICON_DP));
            nav[i].setCompoundDrawablesRelative(icon, null, null, null);
            nav[i].setOnFocusChangeListener((view, focused) -> {
                if (!focused || switching) return;
                described = null;
                if (page != tab) show(tab);
                else describe();
            });
            nav[i].setOnClickListener(view -> {
                view.requestFocusFromTouch();
                show(tab);
                focus(first(pages[tab]));
            });
            nav[i].setOnKeyListener((view, code, event) -> {
                if (code != KeyEvent.KEYCODE_DPAD_RIGHT) return false;
                if (event.getAction() == KeyEvent.ACTION_DOWN) focus(first(pages[page]));
                return true;
            });
            nav[i].setNextFocusLeftId(nav[i].getId());
            nav[i].setNextFocusUpId(nav[Math.max(0, i - 1)].getId());
            nav[i].setNextFocusDownId(nav[Math.min(nav.length - 1, i + 1)].getId());
        }
        // With a newer release waiting, open on 关于与更新 with 版本更新 focused (user 2026-11-20).
        int first = UpdateNotice.available().isEmpty() ? SOURCES : ABOUT;
        int initial = saved == null ? first : Math.max(0, Math.min(nav.length - 1, saved.getInt("settings_section")));
        show(initial);
        focus(first(pages[initial]));
        // Focus requested here does not hold with the remote: on the first layout Android focuses the first
        // focusable (片源), whose listener shows that tab. Apply the page again once laid out
        // (LDPlayer 2026-11-21: opened from Home with the D-pad, Settings showed the first tab instead of 版本更新).
        mBinding.getRoot().post(() -> {
            switching = true;
            show(initial);
            focus(first(pages[initial]));
            switching = false;
        });
    }

    private void show(int index) {
        boolean changed = page != index;
        page = index;
        Page item = pages[index];
        for (int i = 0; i < pages.length; i++) pages[i].group.setVisibility(i == index ? View.VISIBLE : View.GONE);
        for (int i = 0; i < nav.length; i++) nav[i].setSelected(i == item.tab);
        boolean nested = index != item.tab;
        mBinding.sectionTitle.setText(nested ? getString(R.string.setting_home_path, getString(pages[item.tab].title), getString(item.title)) : getString(item.title));
        refresh();
        if (changed) mBinding.sectionScroll.scrollTo(0, 0);
    }

    /** Opens a page with focus on one of its rows. Hiding the focused row sends focus to the first tab for a moment. */
    private void open(int index, Row from) {
        if (index != pages[index].tab) opener = from;
        switching = true;
        show(index);
        Row row = index == pages[index].tab && opener != null && pages[index].rows.contains(opener) ? opener : first(pages[index]);
        focus(row);
        // Opened by touch, a row refuses the focus: the panel explains it all the same (user 2026-12-23).
        if (described != row) {
            described = row;
            describe();
        }
        switching = false;
    }

    private void focus(Row row) {
        if (row != null) row.view.requestFocus();
    }

    private Row first(Page item) {
        for (Row row : item.rows) if (row.focusable()) return row;
        return null;
    }

    private Row next(Page item, Row from, int step) {
        for (int i = item.rows.indexOf(from) + step; i >= 0 && i < item.rows.size(); i += step) {
            if (item.rows.get(i).focusable()) return item.rows.get(i);
        }
        return null;
    }

    /**
     * Up and Down stay among the rows, Left goes to the tab (leaving a second-level page), Right does nothing: the
     * panel on the right only shows. The address field keeps Left and Right for its cursor while it holds text.
     */
    private boolean onRowKey(Page item, Row row, int code, KeyEvent event) {
        boolean vertical = code == KeyEvent.KEYCODE_DPAD_UP || code == KeyEvent.KEYCODE_DPAD_DOWN;
        boolean horizontal = code == KeyEvent.KEYCODE_DPAD_LEFT || code == KeyEvent.KEYCODE_DPAD_RIGHT;
        if (!vertical && !horizontal) return false;
        if (horizontal && row.type == INPUT && mediaUrl.length() > 0) return false;
        if (event.getAction() != KeyEvent.ACTION_DOWN) return true;
        if (code == KeyEvent.KEYCODE_DPAD_LEFT) nav[item.tab].requestFocus();
        else if (code == KeyEvent.KEYCODE_DPAD_UP) focus(next(item, row, -1));
        else if (code == KeyEvent.KEYCODE_DPAD_DOWN) focus(next(item, row, 1));
        return true;
    }

    @Override
    protected void onBackInvoked() {
        if (page >= 0 && page != pages[page].tab) open(pages[page].tab, null);
        else super.onBackInvoked();
    }

    @Override
    protected void onSaveInstanceState(Bundle state) {
        state.putInt("settings_section", page < 0 ? 0 : pages[page].tab);
        super.onSaveInstanceState(state);
    }

    @Override
    protected void onDestroy() {
        runner.cancel();
        super.onDestroy();
    }

    /**
     * The rows no longer fit one screen everywhere (50dp each since 2026-12-07), and the scroll container brings in
     * only the row that took the focus: coming back up, the group's heading above it, or the top of the page above
     * the first row, stayed cut off. Brings that in too; the row is right under it and stays on screen.
     */
    private void showHeading(Page item, View row) {
        if (!row.isFocused() || item.group == null) return;
        int index = item.group.indexOfChild(row);
        View above = index > 0 ? item.group.getChildAt(index - 1) : null;
        int top = index <= 0 ? 0 : above != null && !above.isFocusable() && above.getVisibility() == View.VISIBLE ? item.group.getTop() + above.getTop() : -1;
        if (top >= 0 && top < mBinding.sectionScroll.getScrollY()) mBinding.sectionScroll.smoothScrollTo(0, top);
    }

    /**
     * 关于与更新 lost its last character to the dot of a waiting update (2026-12-23). Beside the dot the name has room at the
     * usual font size. With a larger system font it is drawn as large as fits there, also while no update waits: the
     * name stays as it is when one comes.
     */
    private void fitAbout() {
        TextView tab = mBinding.navAbout;
        // The width of the column, which is a fixed one: nothing is laid out yet.
        int room = ((View) tab.getParent()).getLayoutParams().width - tab.getPaddingStart() - tab.getPaddingEnd()
                - ResUtil.dp2px(NAV_ICON_DP) - tab.getCompoundDrawablePadding();
        float name = tab.getPaint().measureText(tab.getText().toString());
        if (name > room) tab.setTextSize(TypedValue.COMPLEX_UNIT_PX, (float) Math.floor(tab.getTextSize() * room / name));
    }

    private void fitShortScreen() {
        // The TV UI also runs on wide phones; keep all five tabs on screen.
        if (ResUtil.getScreenHeight(this) >= ResUtil.dp2px(500)) return;
        int padding = ResUtil.dp2px(20);
        mBinding.getRoot().setPadding(padding, padding, padding, padding);
        mBinding.settingsTitle.setTextSize(26);
        ViewGroup.MarginLayoutParams title = (ViewGroup.MarginLayoutParams) mBinding.settingsTitle.getLayoutParams();
        title.bottomMargin = ResUtil.dp2px(16);
        mBinding.settingsTitle.setLayoutParams(title);
        for (View item : nav) {
            ViewGroup.MarginLayoutParams params = (ViewGroup.MarginLayoutParams) item.getLayoutParams();
            params.height = ResUtil.dp2px(40);
            params.bottomMargin = ResUtil.dp2px(6);
            item.setLayoutParams(params);
        }
    }

    // ---- the update row ----------------------------------------------------------------------------------------

    /** 版本更新 shows the version of this build and, while a newer one waits, the same light tag as on Home with the version in it. */
    private void setUpdateText() {
        String version = UpdateNotice.available();
        boolean waiting = !version.isEmpty();
        TextView tag = update.binding.tag;
        tag.setVisibility(waiting ? View.VISIBLE : View.GONE);
        if (waiting) {
            tag.setText(getString(R.string.update_tag_version, version));
            if (updateArrow == null) {
                updateArrow = ContextCompat.getDrawable(this, R.drawable.ic_update_arrow_drop);
                if (updateArrow != null) updateArrow.setBounds(0, 0, ResUtil.dp2px(14), ResUtil.dp2px(14));
                tag.setCompoundDrawablesRelative(updateArrow, null, null, null);
            }
        }
        UpdateTag.animate(updateArrow, waiting && resumed);
        describe();
        mBinding.navAbout.setForeground(waiting ? ContextCompat.getDrawable(this, R.drawable.shape_update_dot) : null);
    }

    @Override
    protected void onResume() {
        super.onResume();
        resumed = true;
        UpdateNotice.observe(updateObserver);
        setUpdateText();
        refresh();
    }

    @Override
    protected void onPause() {
        resumed = false;
        UpdateNotice.unobserve(updateObserver);
        UpdateTag.animate(updateArrow, false);
        super.onPause();
    }

    // ---- what the rows do --------------------------------------------------------------------------------------

    private int getDohIndex() {
        return Math.max(0, VodConfig.get().getDoh().indexOf(Doh.objectFrom(Setting.getDoh())));
    }

    private String getDohName() {
        List<Doh> items = VodConfig.get().getDoh();
        return items.isEmpty() ? getString(R.string.setting_home_unset) : or(items.get(Math.min(getDohIndex(), items.size() - 1)).getName(), R.string.setting_home_unset);
    }

    private void setCacheText() {
        FileUtil.getCacheSize(new Callback() {
            @Override
            public void success(String result) {
                cache = result;
                refresh();
            }
        });
    }

    @Override
    public void setConfig(Config config) {
        if (config.getUrl().startsWith("file")) {
            PermissionUtil.requestFile(this, allGranted -> load(config));
        } else {
            load(config);
        }
    }

    private void load(Config config) {
        switch (config.getType()) {
            case 0:
                // An address taken out takes its configuration with it; one typed wrong leaves the one in use as it was.
                if (config.isEmpty()) VodConfig.load(config, getCallback());
                else SourceManager.reload(config, getCallback());
                loading = !config.isEmpty();
                break;
            case 1:
                LiveConfig.load(config, getLiveCallback(config, LiveConfig.get().getConfig()));
                break;
        }
    }

    private void openLive() {
        if (CatalogStore.isEmpty(CatalogStore.LIVE)) ConfigDialog.create().live().show(this);
        else SourceLineDialog.showLive(this);
    }

    /**
     * A live address that fails gives the channels back to the one before. When it is a catalog (its first line
     * failed), 直播线路 opens on it to pick another line.
     */
    private Callback getLiveCallback(Config requested, Config previous) {
        return new Callback() {
            @Override
            public void start() {
                Notify.progress(getActivity());
            }

            @Override
            public void success() {
                Notify.dismiss();
                setCacheText();
            }

            @Override
            public void error(String msg) {
                Notify.dismiss();
                if (previous != null && !previous.isEmpty() && !previous.getUrl().equals(requested.getUrl())) LiveConfig.load(previous, new Callback());
                if (CatalogStore.contains(CatalogStore.LIVE, requested.getUrl())) SourceLineDialog.showLive(SettingActivity.this, requested.getUrl(), "先试的直播线路没有连上，请换一条。" + msg);
                else Notify.show(msg);
            }
        };
    }

    private Callback getCallback() {
        return new Callback() {
            @Override
            public void start() {
                Notify.progress(getActivity());
            }

            @Override
            public void success() {
                Notify.dismiss();
                setCacheText();
            }

            @Override
            public void error(String msg) {
                Notify.dismiss();
                Notify.show(msg);
            }
        };
    }

    @Override
    public void setSite(Site item) {
        VodConfig.get().setHome(item);
        refresh();
    }

    @Override
    public void setLive(Live item) {
        LiveConfig.get().setHome(item);
        refresh();
    }

    @Override
    public void setDoh(Doh doh) {
        OkHttp.dns().setDoh(doh);
        Setting.putDoh(doh.toString());
        refresh();
    }

    @Override
    public void setUa(String ua) {
        Setting.putUa(ua);
    }

    @Override
    public void setBuffer(int times) {
        PlayerSetting.putBuffer(times);
        refresh();
    }

    @Override
    public void setDanmakuApi(String url) {
        DanmakuSetting.putApiUrl(url);
        refresh();
    }

    /** From PreloadDialog's slider. */
    public void setPreload(int type, int value) {
        if (type == PreloadDialog.THREADS) PreloadSetting.putThreads(value);
        else if (type == PreloadDialog.SIZE) PreloadSetting.putSizeMb(value);
        else if (type == PreloadDialog.TIME) PreloadSetting.putTimeSeconds(value);
        refresh();
    }

    private void onCache() {
        FileUtil.clearCache(new Callback() {
            @Override
            public void success() {
                setCacheText();
            }
        });
    }

    private void onBackup() {
        PermissionUtil.requestFile(this, allGranted -> BackupManager.backup(new Callback() {
            @Override
            public void success() {
                Notify.show(R.string.backup_success);
            }

            @Override
            public void error() {
                Notify.show(R.string.backup_fail);
            }
        }));
    }

    private void onRestore() {
        PermissionUtil.requestFile(this, allGranted -> RestoreDialog.create().callback(new Callback() {
            @Override
            public void success() {
                Notify.show(R.string.restore_success);
                refresh();
                initConfig();
            }

            @Override
            public void error() {
                Notify.show(R.string.restore_fail);
            }
        }).show(this));
    }

    private void initConfig() {
        VodConfig.get().init().load(getCallback());
        LiveConfig.get().init().load();
        WallConfig.get().init().load();
    }

    @Subscribe(threadMode = ThreadMode.MAIN)
    public void onConfigEvent(ConfigEvent event) {
        if (event.type() != ConfigEvent.Type.COMMON) return;
        // Another load (a cast, a phone) in the place of the one asked for here: that one no longer answers.
        if (loading && !SourceManager.busy()) {
            loading = false;
            Notify.dismiss();
        }
        refresh();
    }

}
