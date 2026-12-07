package com.fongmi.android.tv.ui.activity;

import android.app.Activity;
import android.content.Intent;
import android.graphics.drawable.Drawable;
import android.os.Bundle;
import android.text.TextUtils;
import android.view.KeyEvent;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.LinearLayout;
import android.widget.TextView;

import androidx.core.content.ContextCompat;
import androidx.media3.common.DolbyVisionOutputPolicy;
import androidx.viewbinding.ViewBinding;

import com.fongmi.android.tv.BuildConfig;
import com.fongmi.android.tv.R;
import com.fongmi.android.tv.Updater;
import com.fongmi.android.tv.api.config.LiveConfig;
import com.fongmi.android.tv.api.config.VodConfig;
import com.fongmi.android.tv.api.config.WallConfig;
import com.fongmi.android.tv.bean.Config;
import com.fongmi.android.tv.bean.Live;
import com.fongmi.android.tv.bean.Site;
import com.fongmi.android.tv.cloudlogin.DriveLogins;
import com.fongmi.android.tv.databinding.ActivitySettingBinding;
import com.fongmi.android.tv.databinding.ItemSettingRowBinding;
import com.fongmi.android.tv.db.BackupManager;
import com.fongmi.android.tv.event.ConfigEvent;
import com.fongmi.android.tv.event.RefreshEvent;
import com.fongmi.android.tv.impl.BufferListener;
import com.fongmi.android.tv.impl.Callback;
import com.fongmi.android.tv.impl.ConfigListener;
import com.fongmi.android.tv.impl.DanmakuListener;
import com.fongmi.android.tv.impl.LiveListener;
import com.fongmi.android.tv.impl.SiteListener;
import com.fongmi.android.tv.impl.UaListener;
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
import com.fongmi.android.tv.ui.dialog.UaDialog;
import com.fongmi.android.tv.utils.FileUtil;
import com.fongmi.android.tv.utils.Notify;
import com.fongmi.android.tv.utils.PermissionUtil;
import com.fongmi.android.tv.utils.ResUtil;
import com.github.catvod.bean.Doh;
import com.github.catvod.net.OkHttp;

import org.greenrobot.eventbus.Subscribe;
import org.greenrobot.eventbus.ThreadMode;

import java.util.ArrayList;
import java.util.List;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;
import java.util.function.Supplier;

/**
 * Settings (user 2026-12-06): five tabs on the left, one column of rows on the right, and the second-level pages
 * (预载设置, 解码与高级) drawn in the same place. A row is a switch (开/关 tag), a choice (its value, OK goes to the
 * next one), a link (›) or plain information. No preference key or value changed with the layout.
 */
public class SettingActivity extends BaseActivity implements ConfigListener, SiteListener, LiveListener, DohDialog.Listener, UaListener, BufferListener, DanmakuListener {

    private static final int SOURCES = 0, PLAYBACK = 1, DANMAKU = 2, GENERAL = 3, ABOUT = 4, PRELOAD = 5, ADVANCED = 6;
    private static final int LINK = 0, TOGGLE = 1, CHOICE = 2, INFO = 3, GROUP = 4;

    private ActivitySettingBinding mBinding;
    private final Page[] pages = new Page[7];
    private View[] nav;
    private int page = -1;
    /** The row a second-level page was opened from; Back returns focus to it. */
    private Row opener;
    /** While a page is being swapped, focus passes over the first tab; that must not open it. */
    private boolean switching;
    private Row update;
    private String cache;
    private Drawable updateArrow;
    private boolean resumed;
    private final Runnable updateObserver = this::setUpdateText;

    private static class Page {
        final int title, hint, tab;
        final List<Row> rows = new ArrayList<>();
        ViewGroup group;

        Page(int title, int hint, int tab) {
            this.title = title;
            this.hint = hint;
            this.tab = tab;
        }
    }

    private static class Row {
        final int type, name, hint;
        Supplier<String> value, note;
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

    private Row toggle(int name, int hint, BooleanSupplier on, Consumer<Boolean> put) {
        Row row = new Row(TOGGLE, name, hint);
        row.on = on;
        row.click = () -> put.accept(!on.getAsBoolean());
        return row;
    }

    private Row info(int name, Supplier<String> note) {
        Row row = new Row(INFO, name, 0);
        row.note = note;
        return row;
    }

    private Row group(int name) {
        return new Row(GROUP, name, 0);
    }

    private String or(String text, int empty) {
        return text == null || text.isBlank() ? getString(empty) : text;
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
        Page sources = pages[SOURCES] = new Page(R.string.setting_home_sources, R.string.setting_home_sources_hint, SOURCES);
        sources.rows.add(link(R.string.setting_home_lines, R.string.setting_home_lines_hint, () -> or(VodConfig.get().getConfig().getName(), R.string.setting_home_unselected), () -> SourceLineDialog.showOn(this)));
        sources.rows.add(link(R.string.setting_home_vod_home, R.string.setting_home_vod_home_hint, () -> or(VodConfig.get().getHome().getName(), R.string.setting_home_unselected), () -> SiteDialog.create().action().show(this)));
        sources.rows.add(link(R.string.setting_home_live, R.string.setting_home_live_hint, () -> or(LiveConfig.getDesc(), R.string.setting_home_unset), () -> ConfigDialog.create().live().show(this)).hold(() -> ConfigDialog.create().live().edit().show(this)));
        sources.rows.add(link(R.string.setting_home_live_home, R.string.setting_home_live_home_hint, () -> or(LiveConfig.get().getHome().getName(), R.string.setting_home_unselected), () -> LiveDialog.create().action().show(this)));
        // The older dialog stays for what the line dialog cannot do: a local file as the configuration, and changing
        // the address of the one in use without losing its history (user 2026-12-06).
        sources.rows.add(link(R.string.setting_home_manual, R.string.setting_home_manual_hint, null, () -> ConfigDialog.create().vod().show(this)).hold(() -> ConfigDialog.create().vod().edit().show(this)));
        sources.rows.add(info(R.string.setting_drive, () -> DriveLogins.summary(DriveLogins.statuses()) + "\n" + getString(R.string.setting_home_drive_hint)));

        String[] engine = ResUtil.getStringArray(R.array.select_engine);
        String[] scale = ResUtil.getStringArray(R.array.select_scale);
        Page playback = pages[PLAYBACK] = new Page(R.string.setting_home_playback, R.string.setting_home_playback_hint, PLAYBACK);
        playback.rows.add(choice(R.string.player_engine, R.string.setting_home_engine_hint, () -> engine[PlayerSetting.getEngine()], () -> PlayerSetting.putEngine((PlayerSetting.getEngine() + 1) % engine.length)));
        playback.rows.add(choice(R.string.setting_home_scale, R.string.setting_home_scale_hint, () -> scale[PlayerSetting.getScale()], () -> PlayerSetting.putScale((PlayerSetting.getScale() + 1) % scale.length)));
        // Only Exo reads these two (ExoUtil); they are kept, not shown, while MPV is the engine.
        playback.rows.add(toggle(R.string.setting_home_quality, R.string.setting_home_quality_hint, PlayerSetting::isHighestQualityPreferred, PlayerSetting::putHighestQualityPreferred).when(this::exo));
        playback.rows.add(toggle(R.string.player_adblock, R.string.setting_home_adblock_hint, Setting::isAdblock, Setting::putAdblock).when(this::exo));
        playback.rows.add(toggle(R.string.player_background, R.string.setting_home_background_hint, PlayerSetting::isBackgroundOn, on -> PlayerSetting.putBackground(on ? 1 : 0)));
        playback.rows.add(toggle(R.string.setting_chapter_marker, R.string.setting_home_chapter_hint, PlayerSetting::isChapterMarker, PlayerSetting::putChapterMarker));
        Row preloadLink = link(R.string.player_preload_setting, R.string.setting_home_preload_hint, PreloadSetting::getEnabledText, null);
        preloadLink.click = () -> open(PRELOAD, preloadLink);
        playback.rows.add(preloadLink);
        Row advancedLink = link(R.string.setting_home_advanced, R.string.setting_home_advanced_hint, null, null);
        advancedLink.click = () -> open(ADVANCED, advancedLink);
        playback.rows.add(advancedLink);

        Page preload = pages[PRELOAD] = new Page(R.string.player_preload_setting, 0, PLAYBACK);
        preload.rows.add(choice(R.string.player_preload, R.string.setting_home_preload_on_hint, PreloadSetting::getEnabledText, () -> PreloadSetting.putEnabled(!(exo() ? PreloadSetting.isEnabledForShortDrama() : PreloadSetting.isEnabled()))));
        preload.rows.add(choice(R.string.player_preload_next, R.string.setting_home_preload_next_hint, PreloadSetting::getNextEpisodeText, () -> PreloadSetting.putNextEpisodeEnabled(!PreloadSetting.isNextEpisodeEnabledForShortDrama())).when(() -> PreloadSetting.isEnabledForShortDrama() && exo()));
        preload.rows.add(link(R.string.player_preload_threads, R.string.setting_home_preload_threads_hint, () -> getString(R.string.player_preload_threads_value, PreloadSetting.getThreads()), () -> PreloadDialog.show(this, PreloadDialog.THREADS)).when(() -> PreloadSetting.isEnabled() && exo()));
        preload.rows.add(link(R.string.player_preload_size, R.string.setting_home_preload_size_hint, () -> FileUtil.byteCountToDisplaySize(PreloadSetting.getSizeBytes()), () -> PreloadDialog.show(this, PreloadDialog.SIZE)).when(() -> PreloadSetting.isEnabled() && exo()));
        preload.rows.add(link(R.string.player_preload_time, R.string.setting_home_preload_time_hint, () -> getString(R.string.player_preload_time_value, PreloadSetting.getTimeSeconds()), () -> PreloadDialog.show(this, PreloadDialog.TIME)).when(PreloadSetting::isEnabled));

        String[] render = ResUtil.getStringArray(R.array.select_render);
        String[] dolby = ResUtil.getStringArray(R.array.select_dolby_vision_output);
        Page advanced = pages[ADVANCED] = new Page(R.string.setting_home_advanced, 0, PLAYBACK);
        advanced.rows.add(group(R.string.setting_home_group_decode));
        advanced.rows.add(toggle(R.string.player_video_decode, R.string.setting_home_video_decode_hint, DecodeSetting::isVideoPrefer, DecodeSetting::putVideoPrefer).when(this::exo));
        advanced.rows.add(toggle(R.string.player_audio_decode, R.string.setting_home_audio_decode_hint, DecodeSetting::isAudioPrefer, DecodeSetting::putAudioPrefer).when(this::exo));
        advanced.rows.add(toggle(R.string.player_audio_pass_through, R.string.setting_home_pass_through_hint, DecodeSetting::isAudioPassThrough, DecodeSetting::putAudioPassThrough));
        advanced.rows.add(toggle(R.string.setting_home_aac, R.string.setting_home_aac_hint, DecodeSetting::isPreferAAC, DecodeSetting::putPreferAAC).when(this::exo));
        advanced.rows.add(toggle(R.string.player_tunnel, R.string.setting_home_tunnel_hint, DecodeSetting::isTunnel, DecodeSetting::putTunnel).when(this::exo));
        advanced.rows.add(choice(R.string.player_dolby_vision_output, R.string.setting_home_dolby_hint, () -> dolby[DecodeSetting.getDolbyVisionOutputPolicy()], () -> DecodeSetting.putDolbyVisionOutputPolicy((DecodeSetting.getDolbyVisionOutputPolicy() + 1) % (DolbyVisionOutputPolicy.ASSUME_UNSUPPORTED + 1))));
        advanced.rows.add(group(R.string.setting_home_group_render));
        advanced.rows.add(choice(R.string.player_render, R.string.setting_home_render_hint, () -> render[PlayerSetting.getRender()], () -> PlayerSetting.putRender((PlayerSetting.getRender() + 1) % render.length)));
        advanced.rows.add(link(R.string.player_buffer, R.string.setting_home_buffer_hint, () -> getString(R.string.setting_home_buffer_value, PlayerSetting.getBuffer()), () -> BufferDialog.show(this)).when(this::exo));
        advanced.rows.add(group(R.string.setting_home_group_mpv).when(this::mpv));
        advanced.rows.add(toggle(R.string.player_mpv_gpu_next, R.string.setting_home_gpu_next_hint, PlayerSetting::isMpvGpuNext, PlayerSetting::putMpvGpuNext).when(this::mpv));
        advanced.rows.add(toggle(R.string.setting_home_vulkan, R.string.setting_home_vulkan_hint, PlayerSetting::isMpvVulkan, PlayerSetting::putMpvVulkan).when(() -> mpv() && MpvUtil.isVulkanSupported()));
        advanced.rows.add(link(R.string.player_mpv_conf, R.string.setting_home_mpv_conf_hint, null, () -> MpvConfDialog.show(this)).when(this::mpv));
        advanced.rows.add(group(R.string.setting_home_group_network));
        advanced.rows.add(link(R.string.player_ua, R.string.setting_home_ua_hint, null, () -> UaDialog.show(this)));

        Page danmaku = pages[DANMAKU] = new Page(R.string.setting_home_danmaku, R.string.setting_home_danmaku_hint, DANMAKU);
        danmaku.rows.add(toggle(R.string.danmaku_load, R.string.setting_home_danmaku_load_hint, DanmakuSetting::isLoad, DanmakuSetting::putLoad));
        danmaku.rows.add(link(R.string.setting_home_danmaku_api, R.string.setting_home_danmaku_api_hint, () -> getString(TextUtils.isEmpty(DanmakuSetting.getEffectiveApiUrl()) ? R.string.none : R.string.yes), () -> DanmakuApiDialog.show(this)).when(DanmakuSetting::isLoad));
        danmaku.rows.add(toggle(R.string.setting_home_danmaku_auto, R.string.setting_home_danmaku_auto_hint, DanmakuSetting::isAuto, DanmakuSetting::putAuto).when(this::danmakuApi));
        danmaku.rows.add(toggle(R.string.setting_home_danmaku_spider, R.string.setting_home_danmaku_spider_hint, DanmakuSetting::isSpiderFirst, DanmakuSetting::putSpiderFirst).when(() -> danmakuApi() && DanmakuSetting.isAuto()));

        String[] size = ResUtil.getStringArray(R.array.select_size);
        Page general = pages[GENERAL] = new Page(R.string.setting_home_general, R.string.setting_home_general_hint, GENERAL);
        general.rows.add(toggle(R.string.setting_follow, R.string.setting_home_follow_hint, Setting::isFollow, Setting::putFollow));
        general.rows.add(toggle(R.string.setting_incognito, R.string.setting_home_incognito_hint, Setting::isIncognito, Setting::putIncognito));
        general.rows.add(choice(R.string.setting_home_size, R.string.setting_home_size_hint, () -> size[Math.max(0, Math.min(size.length - 1, PlayerSetting.getSize()))], () -> {
            PlayerSetting.putSize((PlayerSetting.getSize() + 1) % size.length);
            RefreshEvent.size();
        }));
        general.rows.add(link(R.string.setting_home_doh, R.string.setting_home_doh_hint, this::getDohName, () -> DohDialog.create().index(getDohIndex()).show(this)));
        general.rows.add(choice(R.string.setting_home_cache, R.string.setting_home_cache_hint, () -> cache, this::onCache));
        general.rows.add(choice(R.string.setting_backup, R.string.setting_home_backup_hint, null, this::onBackup));
        general.rows.add(link(R.string.setting_restore, R.string.setting_home_restore_hint, null, this::onRestore));

        Page about = pages[ABOUT] = new Page(R.string.setting_home_about, R.string.setting_home_about_hint, ABOUT);
        about.rows.add(update = link(R.string.setting_update, R.string.setting_home_update_hint, () -> BuildConfig.VERSION_NAME, () -> Updater.create().force().start(this)));
        about.rows.add(link(R.string.setting_version, R.string.setting_home_diagnostics_hint, null, () -> startActivity(new Intent(this, MaintenanceActivity.class))));

        for (Page item : pages) inflate(item);
    }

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
                params.setMargins(ResUtil.dp2px(2), ResUtil.dp2px(6), 0, ResUtil.dp2px(8));
                item.group.addView(row.view = label, params);
                continue;
            }
            row.binding = ItemSettingRowBinding.inflate(inflater, item.group, false);
            row.view = row.binding.getRoot();
            row.binding.label.setText(row.name);
            row.binding.arrow.setVisibility(row.type == LINK ? View.VISIBLE : View.GONE);
            row.binding.toggle.setVisibility(row.type == TOGGLE ? View.VISIBLE : View.GONE);
            row.view.setClickable(row.click != null);
            if (row.click != null) row.view.setOnClickListener(view -> {
                row.click.run();
                refresh();
            });
            if (row.hold != null) row.view.setOnLongClickListener(view -> {
                row.hold.run();
                return true;
            });
            row.view.setOnKeyListener((view, code, event) -> onRowKey(item, row, code, event));
            item.group.addView(row.view);
        }
    }

    /** Values and which rows show, for every page: a change in one (the engine) decides rows in another. */
    private void refresh() {
        for (Page item : pages) {
            for (Row row : item.rows) {
                row.view.setVisibility(row.shown() ? View.VISIBLE : View.GONE);
                if (row.type == GROUP) continue;
                String hint = row.note != null ? row.note.get() : row.hint == 0 ? "" : getString(row.hint);
                row.binding.hint.setText(hint);
                row.binding.hint.setVisibility(hint.isEmpty() ? View.GONE : View.VISIBLE);
                row.binding.value.setVisibility(row.value == null ? View.GONE : View.VISIBLE);
                if (row.value != null) row.binding.value.setText(row.value.get());
                if (row.type != TOGGLE) continue;
                row.binding.toggle.setSelected(row.on.getAsBoolean());
                row.binding.toggle.setText(Setting.getSwitch(row.on.getAsBoolean()));
            }
        }
    }

    // ---- moving about ------------------------------------------------------------------------------------------

    private void initNav(Bundle saved) {
        nav = new View[]{mBinding.navSources, mBinding.navPlayback, mBinding.navDanmaku, mBinding.navGeneral, mBinding.navAbout};
        for (int i = 0; i < nav.length; i++) {
            final int tab = i;
            nav[i].setOnFocusChangeListener((view, focused) -> {
                if (focused && !switching && page != tab) show(tab);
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
        String parent = getString(pages[item.tab].title);
        mBinding.sectionTitle.setText(nested ? getString(R.string.setting_home_path, parent, getString(item.title)) : getString(item.title));
        mBinding.sectionHint.setText(nested ? getString(R.string.setting_home_back_hint, parent) : getString(item.hint));
        refresh();
        if (changed) mBinding.sectionScroll.scrollTo(0, 0);
    }

    /** Opens a page with focus on one of its rows. Hiding the focused row sends focus to the first tab for a moment. */
    private void open(int index, Row from) {
        if (index != pages[index].tab) opener = from;
        switching = true;
        show(index);
        focus(index == pages[index].tab && opener != null && pages[index].rows.contains(opener) ? opener : first(pages[index]));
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

    /** Up and Down stay among the rows, Left goes to the tab (leaving a second-level page), Right does nothing. */
    private boolean onRowKey(Page item, Row row, int code, KeyEvent event) {
        if (code != KeyEvent.KEYCODE_DPAD_UP && code != KeyEvent.KEYCODE_DPAD_DOWN && code != KeyEvent.KEYCODE_DPAD_LEFT && code != KeyEvent.KEYCODE_DPAD_RIGHT) return false;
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

    private void fitShortScreen() {
        // The TV UI also runs on wide phones; keep all five tabs and the key hint visible.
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
        Drawable dot = waiting ? ContextCompat.getDrawable(this, R.drawable.shape_update_dot) : null;
        if (dot != null) dot.setBounds(0, 0, ResUtil.dp2px(7), ResUtil.dp2px(7));
        mBinding.navAbout.setCompoundDrawablesRelative(null, null, dot, null);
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
                VodConfig.load(config, getCallback());
                break;
            case 1:
                LiveConfig.load(config, getCallback());
                break;
        }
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
        refresh();
    }

}
