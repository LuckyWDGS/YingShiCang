package com.fongmi.android.tv.ui.custom;

import android.app.Activity;
import android.content.Context;
import android.content.SharedPreferences;
import android.graphics.drawable.Drawable;
import android.os.SystemClock;
import android.view.KeyEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewTreeObserver;
import android.widget.FrameLayout;
import android.widget.HorizontalScrollView;
import android.widget.LinearLayout;
import android.widget.TextView;
import androidx.leanback.widget.ItemBridgeAdapter;
import com.fongmi.android.tv.App;
import com.fongmi.android.tv.R;
import com.fongmi.android.tv.api.config.VodConfig;
import com.fongmi.android.tv.bean.Site;
import com.fongmi.android.tv.bean.Vod;
import com.fongmi.android.tv.databinding.ActivityHomeBinding;
import com.fongmi.android.tv.discovery.DiscoveryCatalog;
import com.fongmi.android.tv.diagnostics.DiagnosticLog;
import com.fongmi.android.tv.discovery.AiDramaCatalog;
import com.fongmi.android.tv.discovery.AiDramaNotice;
import com.fongmi.android.tv.discovery.AiDramaRunner;
import com.fongmi.android.tv.discovery.FilterHint;
import com.fongmi.android.tv.discovery.FilterMemory;
import com.fongmi.android.tv.discovery.FilterRows;
import com.fongmi.android.tv.discovery.RecallTime;
import com.fongmi.android.tv.discovery.SourceDiscoveryRunner;
import com.fongmi.android.tv.discovery.SourceEmptyNotice;
import com.fongmi.android.tv.discovery.SourceFilterReach;
import com.fongmi.android.tv.discovery.SourcePageCursor;
import com.fongmi.android.tv.discovery.DiscoveryScanBudget;
import com.fongmi.android.tv.utils.KeyUtil;
import com.fongmi.android.tv.utils.Notify;
import com.fongmi.android.tv.utils.PressGuard;
import com.fongmi.android.tv.utils.ResUtil;
import com.fongmi.android.tv.utils.Util;
import com.github.catvod.net.NetTrace;
import com.github.catvod.net.OkHttp;
import java.io.IOException;
import java.util.*;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;
import okhttp3.Call;
import okhttp3.Callback;
import okhttp3.Headers;
import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.Response;

public final class HomeDiscovery {
    private static final int AI_DRAMA = 8;
    private static final int HISTORY = 9;
    private static final int MAX_AUTO_RETRIES = 2;
    private static final long AUTO_RETRY_DELAY_MS = 700L;
    private record Choice(String label, String value) {}
    private record FilterGroup(String key, String label, List<Choice> options) {}
    /** A row of the open panel. The two form rows of 电视筛选 stand in one place; the one not in force is GONE. */
    private record FilterRow(HorizontalScrollView strip, List<TextView> chips) {
        private boolean shown() { return strip.getVisibility() == View.VISIBLE; }
        private TextView selected() {
            for (TextView chip : chips) if (chip.isSelected()) return chip;
            return null;
        }
        private void reveal() {
            View target = strip.hasFocus() ? strip.findFocus() : selected();
            if (target == null) return;
            strip.scrollTo(FilterRows.scroll(target.getLeft(), target.getRight(), strip.getWidth()), 0);
            // A glide that the closing of the panel cut short went on to its end with the next drawing, away from here. The
            // first call puts one that stays here in its place, the second ends that at once: while it ran, a tap on an
            // option was taken for a drag.
            strip.smoothScrollBy(0, 0);
            strip.smoothScrollBy(0, 0);
        }
    }
    private final Activity activity;
    private final ActivityHomeBinding binding;
    private final Consumer<List<Vod>> render;
    private final Runnable showHistory;
    private final SharedPreferences preferences;
    private final OkHttpClient client;
    private final List<Call> requests = new ArrayList<>();
    private final List<Vod> items = new ArrayList<>();
    private final List<TextView> tabs = new ArrayList<>();
    private final Map<String, FilterRow> options = new LinkedHashMap<>();
    private List<FilterGroup> displayedGroups = List.of();
    private final Map<Integer, DiscoveryCatalog.State> states = new HashMap<>();
    private final Map<Integer, List<FilterGroup>> catalogGroups = new HashMap<>();
    // 电影筛选 / 电视筛选 list only the choices some source can be asked for (SourceFilterReach). What was found
    // last (reach) is taken over (shownReach) only while the panel is closed, so its rows never change under
    // the remote.
    private final Map<Integer, Set<String>> reach = new HashMap<>();
    private final Map<Integer, Set<String>> shownReach = new HashMap<>();
    private final Map<Integer, List<FilterGroup>> sourceGroups = new HashMap<>();
    private int reachKnown, reachEpoch;
    private List<AiDramaCatalog.Group> declaredAiGroups = List.of();
    private List<FilterGroup> aiGroups = List.of();
    private final SourceDiscoveryRunner.MetadataCache sourceCache = new SourceDiscoveryRunner.MetadataCache();
    private SourceDiscoveryRunner sourceRunner;
    private final AiDramaRunner.MetadataCache aiDramaCache = new AiDramaRunner.MetadataCache();
    private AiDramaRunner aiDramaRunner;
    // Shown while the 短剧漫剧 source is asked again after a round without an answer, else empty.
    private String askingAgain = "";
    private final Map<Integer, SourcePageCursor> providerCursors = new HashMap<>();
    private final DiscoveryScanBudget scanBudget = new DiscoveryScanBudget();
    private final String[] names = {"主页", "热播电影", "热播剧集", "热播综艺", "电影筛选", "电视筛选", "电影榜单", "电视剧榜单", "短剧漫剧"};
    // Filter controls are deliberately lazy.  Category switches happen often and the
    // panel is closed after the first click, so constructing every row there only adds
    // layout work before the user has asked to see it.
    private int filterViewTab = -1;
    private int active, generation, page;
    private boolean busy, failed, pendingRefresh, more = true;
    private boolean activeScreen = true;
    private Runnable autoRetry;
    /** What goes on when the page is in sight again (goOn). */
    private Runnable onReturn;
    private Runnable statusAction;
    private Runnable continueAction;

    public HomeDiscovery(Activity activity, ActivityHomeBinding binding, Consumer<List<Vod>> render, Runnable showHistory) {
        this.activity = activity;
        this.binding = binding;
        this.render = render;
        this.showHistory = showHistory;
        preferences = activity.getSharedPreferences("discovery_filters", Context.MODE_PRIVATE);
        // Its own dispatcher: queued plugin/background requests on the shared one (5 per host,
        // 64 in all) must never hold the category lists back after a few tab switches.
        okhttp3.Dispatcher dispatcher = new okhttp3.Dispatcher();
        dispatcher.setMaxRequestsPerHost(8);
        client = OkHttp.client().newBuilder().dispatcher(dispatcher).connectTimeout(10, TimeUnit.SECONDS)
                .readTimeout(15, TimeUnit.SECONDS).callTimeout(20, TimeUnit.SECONDS).build();
        binding.discoveryAction.setOnClickListener(v -> {
            Runnable action = statusAction;
            if (action != null && !busy) action.run();
        });
        binding.discoveryContinue.setOnClickListener(v -> {
            Runnable action = continueAction;
            if (action != null && !busy) action.run();
        });
        // Nine 20sp entries share one row (user 2026-10-23: 16sp was small on a TV). Each keeps
        // its own label width and the spare width is spread evenly; equal shares clipped 4-char
        // labels with the filter indicator. The row's 24dp gutter plus 6dp padding lines the
        // labels up with the 32dp card gutter.
        tabs.add(binding.home);
        binding.home.setOnClickListener(v -> selectHome());
        for (int i = 1; i < names.length; i++) {
            int index = i;
            TextView view = button(names[i]);
            view.setTextSize(TAB_TEXT_SP);
            view.setSingleLine(true);
            view.setBackgroundResource(R.drawable.home_category);
            view.setTextColor(androidx.core.content.ContextCompat.getColorStateList(activity, R.color.home_category_text));
            view.setLayoutParams(new LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, ResUtil.dp2px(44), 1f));
            view.setPadding(ResUtil.dp2px(6), 0, ResUtil.dp2px(6), 0);
            tabs.add(view);
            binding.categories.addView(view);
            view.setOnClickListener(v -> {
                boolean opens = index != active;
                select(index);
                // The second half of a press sent twice would open the filters of the tab the first one opened.
                if (opens && !v.isInTouchMode()) guardKey();
            });
        }
        wireCategoryFocus();
        // The filter indicator is a fixed end drawable, hidden unless the tab is open: as an inline text
        // span it changed the tab's width each time it appeared or flipped, so the row jumped on OK and
        // a full row clipped it. Every tab, 主页 included, reserves the same end space, so the labels
        // sit at equal gaps (user 2026-10-24: 主页 was closer to its neighbour than the others).
        for (TextView tab : tabs) {
            tab.setOnKeyListener((view, key, event) -> tabKey(view, event));
            tab.setCompoundDrawablePadding(ResUtil.dp2px(3));
            tab.setCompoundDrawableTintList(androidx.core.content.ContextCompat.getColorStateList(activity, R.color.home_category_text));
        }
        binding.categories.addOnLayoutChangeListener((v, left, top, right, bottom, oldLeft, oldTop, oldRight, oldBottom) -> {
            if (right - left != oldRight - oldLeft) fitBeforeDraw();
        });
        LinearLayout.LayoutParams homeParams = (LinearLayout.LayoutParams) binding.home.getLayoutParams();
        homeParams.weight = 1f;
        binding.home.setLayoutParams(homeParams);
        // Remote focus resting on a tab opens it, without pressing OK (user 2026-10-23). Focus
        // arriving from elsewhere (cards, shortcuts, title) stays on the tab it reached: moving it
        // on to the open tab afterwards flashed the reached tab first (user 2026-10-24, Up from 设置
        // lit 短剧漫剧 and then jumped to 主页). OK on the open tab still toggles filters.
        binding.categories.getViewTreeObserver().addOnGlobalFocusChangeListener((oldFocus, newFocus) -> {
            binding.categories.removeCallbacks(focusSelect);
            tabPending = false;
            leaveOption();
            Notify.withdraw();
            if (panelOpen()) updatePanelHint();
            if (inCards(newFocus)) settleCards();
            if (newFocus == null || oldFocus == null || newFocus.isInTouchMode() || parkingFocus) return;
            if (!tabs.contains(newFocus)) { followOptionFocus(oldFocus, newFocus); return; }
            if (tabs.indexOf(newFocus) != active) openTabLater();
        });
        // A panel opened by a finger or an air mouse has no focus. A remote's first key then gives it to the default focus
        // (updateOptionSelections), but up to Android 8.1 to the view at the top left, 主页. Posted: that search is to use
        // the key up, which an option focused right here would get as well.
        binding.categories.getViewTreeObserver().addOnTouchModeChangeListener(touch -> {
            if (!touch && panelOpen()) binding.categories.post(() -> {
                TextView option = panelOpen() && !binding.filterPanel.hasFocus() ? firstOption() : null;
                if (option != null) option.requestFocus();
            });
        });
        select(0);
    }

    /** Keep horizontal focus inside the category row. Android's geometric fallback otherwise
     * picks a shortcut or a card when the first/last tab is reached. */
    private void wireCategoryFocus() {
        if (tabs.isEmpty()) return;
        for (int i = 0; i < tabs.size(); i++) {
            TextView tab = tabs.get(i);
            tab.setNextFocusLeftId(tabs.get((i + tabs.size() - 1) % tabs.size()).getId());
            tab.setNextFocusRightId(tabs.get((i + 1) % tabs.size()).getId());
        }
    }

    private static final int FILTER_INDICATOR_DP = 10;
    private static final float TAB_TEXT_SP = 20;

    /**
     * Whether the open tab has rows to filter by right now. 短剧漫剧 gets its rows from its source: until they are there, and
     * for good on a configuration without such a source, there is no arrow and no key or tap opens an empty panel.
     */
    private boolean canFilter() {
        return !filterGroups().isEmpty();
    }

    /**
     * Nine tabs must fit one row whatever the device font: a TV with wider system glyphs or a larger
     * font scale overflowed the 20sp row, and LinearLayout then squeezed the tabs and clipped the
     * indicator. Shrink every label by the same factor only as far as needed.
     */
    // Fitting after a posted frame showed the labels at 20sp first and shrank them a frame later (user
    // 2026-10-25: the text changed size on entering Home); now the frame that would show them is skipped.
    private void fitBeforeDraw() {
        if (fitPending) return;
        fitPending = true;
        binding.categories.getViewTreeObserver().addOnPreDrawListener(new android.view.ViewTreeObserver.OnPreDrawListener() {
            @Override
            public boolean onPreDraw() {
                binding.categories.getViewTreeObserver().removeOnPreDrawListener(this);
                fitPending = false;
                return !fitTabs();
            }
        });
    }

    private boolean fitPending;

    /** True when the label size changed, so the coming frame would still show the old one. */
    private boolean fitTabs() {
        int available = binding.categories.getWidth() - binding.categories.getPaddingLeft() - binding.categories.getPaddingRight();
        if (available <= 0) return false;
        float base = android.util.TypedValue.applyDimension(android.util.TypedValue.COMPLEX_UNIT_SP, TAB_TEXT_SP,
                activity.getResources().getDisplayMetrics());
        android.text.TextPaint paint = new android.text.TextPaint(tabs.get(0).getPaint());
        paint.setTextSize(base);
        float text = 0, fixed = 0;
        for (int i = 0; i < tabs.size(); i++) {
            TextView tab = tabs.get(i);
            text += paint.measureText(names[i]);
            fixed += tab.getPaddingLeft() + tab.getPaddingRight();
            fixed += ResUtil.dp2px(FILTER_INDICATOR_DP) + tab.getCompoundDrawablePadding();
        }
        // A little slack for glyph rounding, so the row is never exactly full.
        float scale = Math.min(1f, (available - fixed - ResUtil.dp2px(8)) / text);
        float size = base * Math.max(.75f, scale);
        boolean changed = false;
        for (TextView tab : tabs) {
            if (Math.abs(tab.getTextSize() - size) <= .5f) continue;
            tab.setTextSize(android.util.TypedValue.COMPLEX_UNIT_PX, size);
            changed = true;
        }
        return changed;
    }
    // Skips tabs passed over while the remote key is held, so only the resting tab loads.
    private static final long FOCUS_SELECT_MS = 250;
    private final Runnable focusSelect = this::selectFocusedTab;

    private final Runnable optionSelect = this::selectFocusedOption;

    // The remote has moved to an option that is taken when its 250ms are over.
    private boolean optionPending;

    private void takeOptionLater() {
        optionPending = binding.categories.postDelayed(optionSelect, FOCUS_SELECT_MS);
    }

    private void leaveOption() {
        binding.categories.removeCallbacks(optionSelect);
        optionPending = false;
    }

    private FilterRow optionRow(View view) {
        for (FilterRow row : options.values()) if (row.chips.contains(view)) return row;
        return null;
    }

    /** The rows on screen, from top to bottom. */
    private List<FilterRow> shownRows() {
        return options.values().stream().filter(FilterRow::shown).toList();
    }

    /** Where the remote enters the panel: the option in force in its first row. */
    private TextView firstOption() {
        List<FilterRow> rows = shownRows();
        if (rows.isEmpty()) return null;
        TextView selected = rows.get(0).selected();
        return selected != null || rows.get(0).chips.isEmpty() ? selected : rows.get(0).chips.get(0);
    }

    /**
     * Filter options follow focus like the tabs (user 2026-10-23): Left/Right within a row applies
     * the option after the same pause; moving into a row from another row or the tab lands on that
     * row's selected option, so passing through never changes a filter. Up/Down between rows go
     * straight to that option (optionKey); the redirect here only covers other ways in, e.g. a mouse
     * wheel, and would flash the first-reached option.
     */
    private void followOptionFocus(View oldFocus, View newFocus) {
        FilterRow row = optionRow(newFocus);
        if (row == null || newFocus.isSelected()) return;
        if (row.chips.contains(oldFocus)) { takeOptionLater(); return; }
        TextView selected = row.selected();
        if (selected != null) binding.categories.post(() -> { if (newFocus.isFocused()) selected.requestFocus(); });
    }

    /**
     * OK on an option takes it, whether or not the 250ms have passed, and closes the panel to show the result (user
     * 2026-12-23); a tap only takes it, so that several can be picked in a row. Up/Down lands on the selected
     * option of the neighbouring row directly.
     */
    private boolean optionKey(View view, int key, KeyEvent event) {
        if (KeyUtil.isEnterKey(event)) {
            // The press is the view's own business, but from here on the release takes the option. Were the 250ms to end
            // first, a new type of 短剧漫剧 would build the rows anew and the release would find a view that was never
            // pressed: the choice changed and the panel stayed open (2026-12-23).
            if (event.getAction() == KeyEvent.ACTION_DOWN) leaveOption();
            // A release that did not start here is nobody's.
            if (event.getAction() != KeyEvent.ACTION_UP || !view.isPressed()) return false;
            view.setPressed(false);
            if (event.isCanceled()) {
                if (!view.isSelected()) takeOptionLater();
                return true;
            }
            view.performClick();
            closeFilters();
            guardKey();
            return true;
        }
        if (key != KeyEvent.KEYCODE_DPAD_UP && key != KeyEvent.KEYCODE_DPAD_DOWN) return false;
        boolean up = key == KeyEvent.KEYCODE_DPAD_UP;
        // The rows below 类型 are those of the type in force: a Down before the 250ms are over takes the type first, or it
        // would lead into the forms, or the topics of 短剧漫剧, of the one before (2026-12-23). Only then: a type given back
        // for want of cards keeps the focus, and a Down from it must not ask for it again.
        if (!up && event.getAction() == KeyEvent.ACTION_DOWN && optionPending && rulesOthers(optionRow(view))) {
            view.callOnClick();
            // 短剧漫剧 has built its rows anew: on from the option that took this one's place.
            View now = binding.filterPanel.findFocus();
            if (optionRow(now) != null) view = now;
        }
        List<FilterRow> rows = shownRows();
        int index = rows.indexOf(optionRow(view));
        if (index < 0) return false;
        if (up && index == 0) {
            if (event.getAction() == KeyEvent.ACTION_DOWN) {
                focusCurrentTab();
                view.playSoundEffect(android.view.SoundEffectConstants.NAVIGATION_UP);
            }
            return true;
        }
        // Nothing below the last row: the panel may lie over a list scrolled far down, whose cards must not take the focus.
        if (!up && index == rows.size() - 1) return true;
        TextView target = rows.get(index + (up ? -1 : 1)).selected();
        if (target == null) return false;
        if (event.getAction() == KeyEvent.ACTION_DOWN) {
            target.requestFocus();
            view.playSoundEffect(up ? android.view.SoundEffectConstants.NAVIGATION_UP : android.view.SoundEffectConstants.NAVIGATION_DOWN);
        }
        return true;
    }

    /** 类型, on whose choice the rows below can depend: alike on every configuration, also on one without forms. */
    private boolean rulesOthers(FilterRow row) {
        return row != null && row == options.get(active == AI_DRAMA ? AiDramaCatalog.CATEGORY : isSourceFilter() ? FilterRows.TYPE : "");
    }

    private void selectFocusedOption() {
        optionPending = false;
        View focused = binding.filterPanel.findFocus();
        if (optionRow(focused) != null && !focused.isSelected() && activeScreen) focused.performClick();
    }

    // A tab has the focus and opens when its 250ms are over.
    private boolean tabPending;

    private void openTabLater() {
        tabPending = binding.categories.postDelayed(focusSelect, FOCUS_SELECT_MS);
    }

    /**
     * OK on a tab only just reached: from the press on its release opens the tab. Were the 250ms to end first, the release
     * found it open and opened its filters as well, with the remote in them (2026-12-23, LDPlayer).
     */
    private boolean tabKey(View tab, KeyEvent event) {
        if (!KeyUtil.isEnterKey(event)) return false;
        if (event.getAction() == KeyEvent.ACTION_DOWN && tabPending) {
            binding.categories.removeCallbacks(focusSelect);
            tabPending = false;
        } else if (event.getAction() == KeyEvent.ACTION_UP && event.isCanceled() && tab.isFocused() && tabs.indexOf(tab) != active) openTabLater();
        return false;
    }

    private void selectFocusedTab() {
        tabPending = false;
        int index = tabs.indexOf(binding.categories.findFocus());
        if (index >= 0 && index != active && activeScreen) select(index);
    }

    /**
     * Down, before it moves the focus. On a tab only just reached, its 250ms still running, that tab is meant, as with
     * MENU: the key led into the cards of the tab before, which then stayed open, also with the panel over them. And
     * cards put in anew stand on screen as they were until the next frame: one about to go got the focus and took it
     * along, and it fell to 主页. They are laid out first (both seen on LDPlayer, 2026-12-23).
     */
    public boolean down(KeyEvent event) {
        if (!KeyUtil.isActionDown(event) || !KeyUtil.isDownKey(event)) return false;
        if (tabPending) {
            binding.categories.removeCallbacks(focusSelect);
            selectFocusedTab();
            return true;
        }
        // A scroll by nothing lays out what waits, at once.
        if (binding.recycler.hasPendingAdapterUpdates() && binding.recycler.isShown() && !binding.recycler.hasFocus()) binding.recycler.scrollBy(0, 0);
        return false;
    }

    /**
     * Up from the cards to the tab row lands on the open tab. Landing on the tab above a card opened that
     * tab and dropped the list being browsed (found 2026-10-24 after 2.1.0 let focus stay where it
     * landed). Decided before focus moves, so nothing flashes; the Home shortcuts and the title still
     * land on the tab above them.
     */
    public boolean upFromCards(KeyEvent event) {
        if (event.getAction() != KeyEvent.ACTION_DOWN || event.getKeyCode() != KeyEvent.KEYCODE_DPAD_UP) return false;
        View focused = activity.getCurrentFocus();
        if (focused == null || focused.isInTouchMode() || binding.recycler.canScrollVertically(-1)) return false;
        boolean inCards = false;
        for (android.view.ViewParent parent = focused.getParent(); parent != null; parent = parent.getParent()) if (parent == binding.recycler) inCards = true;
        if (!inCards) return false;
        View next = android.view.FocusFinder.getInstance().findNextFocus((android.view.ViewGroup) binding.getRoot(), focused, View.FOCUS_UP);
        // A non-focusable section header inside RecyclerView can make its
        // focusSearch return the current card even at the top. Route the known
        // outside target directly instead of getting stuck beneath that header.
        if (tabs.contains(next)) focusCurrentTab();
        else if (next != null && next.getParent() == binding.actions) next.requestFocus();
        else return false;
        focused.playSoundEffect(android.view.SoundEffectConstants.NAVIGATION_UP);
        return true;
    }

    public boolean isHistory() { return active == HISTORY; }
    public boolean isHome() { return active == 0; }
    /** Whether the remote is where the start of the app put it: on 主页, which is open, and not gone to another tab or a shortcut. */
    public boolean restsOnHome() {
        View tab = binding.categories.findFocus();
        return isHome() && (tab == null || tab == binding.home) && !binding.actions.hasFocus();
    }
    public boolean isAiDrama() { return active == AI_DRAMA; }
    private boolean isSourceFilter() { return active == 4 || active == 5; }

    private boolean inCards(View view) {
        for (View current = view; current != null; current = current.getParent() instanceof View parent ? parent : null)
            if (current == binding.recycler) return true;
        return false;
    }
    public boolean isCurrentSource(Vod item) {
        return active == AI_DRAMA ? aiDramaRunner != null && aiDramaRunner.owns(item)
                : isSourceFilter() && sourceRunner != null && sourceRunner.owns(item);
    }
    public void configChanged() {
        cancel(); sourceCache.clear(); aiDramaCache.clear();
        reach.clear(); shownReach.clear(); sourceGroups.clear(); reachKnown = 0; reachEpoch++;
        // Each configuration has its own choices for these two; they are read again, without the adult scope.
        MEMORY.loaded(VodConfig.getDiscoveryRevision());
        states.remove(4); states.remove(5);
        // The cards go, and with the remote among them the focus would fall to 主页: a load that ends after the user went on.
        if (active > 0 && active < tabs.size() && binding.recycler.hasFocus() && !binding.recycler.isInTouchMode()) focusCurrentTab();
        items.clear(); showCards();
        pendingRefresh = false; more = false; failed = false;
        updateOptions(); status("");
    }
    public void configReady() {
        if (isHistory()) { showHistory.run(); status(""); return; }
        updateOptions(); load(0);
    }
    public void home() { select(0); }
    public void history() {
        // The box goes to the first card at once: the second half of a double press would start that film.
        // Shorter than elsewhere: 上, 确定, 确定 goes on with the film seen last, and that second 确定 is meant.
        if (!binding.categories.isInTouchMode()) guard.arm(lastKey, lastKeyTime, HISTORY_GUARD_MS);
        select(HISTORY);
    }

    private List<FilterGroup> filterGroups() {
        if (active == AI_DRAMA) {
            List<AiDramaCatalog.Group> declared = aiDramaRunner == null ? List.of() : aiDramaRunner.groups();
            if (!declaredAiGroups.equals(declared)) {
                declaredAiGroups = declared;
                aiGroups = declared.stream().map(group -> new FilterGroup(group.key, group.label, group.options.stream()
                        .map(option -> new Choice(option.label, option.value)).toList())).toList();
            }
            return aiGroups;
        }
        if (isSourceFilter()) return sourceGroups();
        return catalogGroups.computeIfAbsent(active, tab -> DiscoveryCatalog.groups(tab).stream().filter(group -> !group.key.equals("content"))
                .map(group -> new FilterGroup(group.key, group.label, group.options.stream()
                        .map(option -> new Choice(option.label, option.value)).toList())).toList());
    }

    /** The rows of 电影筛选 / 电视筛选 with the choices within reach; a row left with its first choice alone is not listed. */
    private List<FilterGroup> sourceGroups() {
        List<FilterGroup> cached = sourceGroups.get(active);
        if (cached != null) return cached;
        Set<String> known = shownReach.get(active);
        if (known == null) known = SourceFilterReach.early(active, sourceRunner == null ? List.of() : sourceRunner.metadata());
        List<FilterGroup> rows = new ArrayList<>();
        for (DiscoveryCatalog.Group group : DiscoveryCatalog.groups(active)) {
            if (group.key.equals("content")) continue;
            String selected = state().value(group.key);
            List<Choice> choices = new ArrayList<>();
            for (int i = 0; i < group.options.size(); i++) {
                DiscoveryCatalog.Option option = group.options.get(i);
                if (SourceFilterReach.listed(known, group.key, i, option.value, selected)) choices.add(new Choice(option.label, option.value));
            }
            if (choices.size() > 1) rows.add(new FilterGroup(group.key, group.label, choices));
        }
        sourceGroups.put(active, rows);
        return rows;
    }

    /**
     * Takes over what the last finished round found, and drops a choice that was listed only for being in force and no
     * longer is. Only called with the panel closed.
     */
    private void adoptReach() {
        if (!isSourceFilter()) return;
        shownReach.put(active, reach.get(active));
        sourceGroups.remove(active);
    }

    private static final java.util.concurrent.ExecutorService REACH = java.util.concurrent.Executors.newSingleThreadExecutor(
            com.fongmi.android.tv.utils.BackgroundThreads.factory("discovery-reach"));

    /** After a round: works out again, off the main thread, which choices can be asked for once more sources have answered. */
    private void updateReach() {
        if (sourceRunner == null) return;
        List<List<com.fongmi.android.tv.discovery.SourceDiscoveryPlanner.Category>> known = sourceRunner.metadata();
        // Under 短剧 the source of 短剧漫剧 is not asked: the forms it alone may offer stay listed until it is.
        boolean leftOut = sourceRunner.leftOut();
        int size = leftOut ? -known.size() : known.size();
        if (size == 0 || size == reachKnown) return;
        reachKnown = size;
        int epoch = reachEpoch;
        REACH.execute(() -> {
            long start = SystemClock.elapsedRealtime();
            Set<String> movie = SourceFilterReach.of(4, known), tv = SourceFilterReach.of(5, known);
            if (leftOut) tv.addAll(SourceFilterReach.earlyForms(known));
            App.post(() -> {
                if (epoch != reachEpoch || activity.isDestroyed()) return;
                reach.put(4, movie); reach.put(5, tv);
                DiagnosticLog.write(activity, "filter_reach", "sources=" + known.size() + " movie=" + movie.size() + " tv=" + tv.size()
                        + " ms=" + (SystemClock.elapsedRealtime() - start));
            });
        });
    }

    /**
     * A pick ended with nothing: back to the choices before it, saying which pick it was (user 2026-12-11). False when there
     * is no pick or it was what the tab had been on. One made before the choices of the last time had shown anything goes
     * back to everything.
     */
    private boolean revertPick() {
        String slot = slot(), pick = MEMORY.pick(slot);
        if (pick == null) return false;
        String picked = MEMORY.open(slot), everything = everything();
        MEMORY.unpicked(slot);
        if (MEMORY.open(slot).equals(picked)) return false;
        boolean all = MEMORY.onTrial(slot, narrows(MEMORY.open(slot)));
        if (all) MEMORY.aside(slot, everything, "", false, true);
        DiagnosticLog.write(activity, "filter_revert", "tab=" + names[active] + (all ? " to=all" : ""));
        reopen();
        Notify.show("「" + pick + "」暂时没有内容，" + (all ? "先显示全部" : "已回到之前的筛选"));
        load(0);
        return true;
    }

    private long roundStart, roundFirst;
    private String roundTab, roundKind;
    // Last provider failure of the current round (class + keyword or HTTP status), for diagnostics only.
    private volatile String roundError;

    private String selectedValue(String key) {
        if (active != AI_DRAMA) return state().value(key);
        AiDramaCatalog.State selected = aiDramaRunner == null ? null : aiDramaRunner.state();
        return selected == null ? "" : selected.value(key);
    }

    // 短剧漫剧, 电影筛选 and 电视筛选 open on the choices made last (user 2026-12-26); the rules are in FilterMemory. The
    // other tabs have fixed lists, whose every choice has cards: theirs are kept as they are picked.
    private static final FilterMemory MEMORY = new FilterMemory(new FilterMemory.Store() {
        private final SharedPreferences store = App.get().getSharedPreferences("discovery_filters", Context.MODE_PRIVATE);

        @Override
        public String get(String key) {
            return store.getString(key, null);
        }

        @Override
        public void put(String key, String value) {
            store.edit().putString(key, value).apply();
        }

        @Override
        public String shared(String choice) {
            return DiscoveryCatalog.withoutShortDrama(choice);
        }
    });
    // The line that says the choices of the last time are in force: once an app start.
    private static boolean recallSaid;
    private final RecallTime recall = new RecallTime();
    private final Runnable recallLate = this::recallLate;

    /** The open tab's place in the memory: of its own for each configuration, whose address is not written down. */
    private String slot() {
        String hash = com.github.catvod.utils.Crypto.md5(String.valueOf(VodConfig.getUrl()));
        return FilterMemory.slot(active == AI_DRAMA ? "ai_drama" : "tab_" + active, hash.substring(0, Math.min(12, hash.length())));
    }

    private DiscoveryCatalog.State state() {
        return states.computeIfAbsent(active, tab -> {
            DiscoveryCatalog.State value = new DiscoveryCatalog.State(tab);
            if (!isSourceFilter()) { value.restore(preferences.getString("tab_" + tab, "")); return value; }
            value.restore(MEMORY.open(slot()));
            if (value.narrowed()) knowsFilters();
            return value;
        });
    }

    private void persist() {
        preferences.edit().putString("tab_" + active, state().serialize()).apply();
    }

    /** Whoever has chosen something has found the panel: no line about how to open it, which would also stand in the way of the other. */
    private void knowsFilters() {
        if (!preferences.getBoolean(HINT_USED, false)) preferences.edit().putBoolean(HINT_USED, true).apply();
    }

    /** What 短剧漫剧 opens on: nothing of another source's. */
    private String openAiDrama() {
        Site site = AiDramaRunner.site(VodConfig.get());
        String before = AiDramaRunner.legacy(site, preferences.getString("ai_drama", ""));
        if (!before.isEmpty()) preferences.edit().putString("ai_drama", before).apply();
        String saved = MEMORY.open(slot());
        if (!AiDramaCatalog.from(saved, AiDramaRunner.owner(site))) {
            if (site != null && AiDramaCatalog.narrows(saved)) logMemory("scope", "");
            return "";
        }
        if (AiDramaCatalog.narrows(saved)) knowsFilters();
        return saved;
    }

    private AiDramaCatalog.State aiState() {
        return aiDramaRunner == null ? null : aiDramaRunner.state();
    }

    /** The choices in force, as they are kept. */
    private String choice() {
        if (active != AI_DRAMA) return state().serialize();
        AiDramaCatalog.State state = aiState();
        return state == null ? aiOpened : state.serialize();
    }

    // What the runner of 短剧漫剧 was given to open on: it has no state of its own before its source has answered.
    private String aiOpened = "";

    private String choiceLabels() {
        if (active != AI_DRAMA) return state().labels();
        AiDramaCatalog.State state = aiState();
        return state == null || !state.missing().isEmpty() ? AiDramaCatalog.labels(aiOpened) : state.labels();
    }

    private boolean onTrial() {
        AiDramaCatalog.State state = active == AI_DRAMA ? aiState() : null;
        return MEMORY.onTrial(slot(), active != AI_DRAMA ? state().narrowed() : state == null ? AiDramaCatalog.narrows(aiOpened) : state.narrowed());
    }

    /** Whether a choice as it is kept leaves anything out on the open tab. */
    private boolean narrows(String saved) {
        if (active == AI_DRAMA) return AiDramaCatalog.narrows(saved) && AiDramaCatalog.from(saved, AiDramaRunner.owner(AiDramaRunner.site(VodConfig.get())));
        DiscoveryCatalog.State state = new DiscoveryCatalog.State(active);
        state.restore(saved);
        return state.narrowed();
    }

    /** The choices in force without what they leave out. */
    private String everything() {
        if (active == AI_DRAMA) return AiDramaCatalog.typeOnly(MEMORY.open(slot()));
        DiscoveryCatalog.State state = state().snapshot();
        state.clear();
        return state.serialize();
    }

    /** The user picked an option of a row; name is what it says. */
    private void choose(String key, String name) {
        if (key.equals("sort")) MEMORY.sorted(slot(), choice());
        else MEMORY.picked(slot(), choice(), name);
        if (!onTrial()) recall.stop();
    }

    /**
     * The user pressed an option already in force. While everything is shown in place of the choices of the last time, 全部
     * is in force without having been picked, and picking it is how the user says it shall stay so, once it has cards.
     */
    private void confirm(String key, String value) {
        List<FilterGroup> groups = filterGroups();
        boolean all = !key.equals("sort") && !key.equals(AiDramaCatalog.CATEGORY) && groups.stream()
                .anyMatch(group -> group.key.equals(key) && !group.options.isEmpty() && group.options.get(0).value.equals(value));
        if (all && MEMORY.confirmed(slot(), choice(), !items.isEmpty())) logMemory("saved", "asked");
    }

    /** The first cards of a round: what that says about the choices. */
    private void cardsCame() {
        if (roundFirst >= 0) return;
        roundFirst = SystemClock.elapsedRealtime() - roundStart;
        if (active != AI_DRAMA && !isSourceFilter()) return;
        String labels = choiceLabels(), slot = slot();
        AiDramaCatalog.State ai = active == AI_DRAMA ? aiState() : null;
        // The source is there and what was picked in it no longer: its cards are those of everything.
        if (ai != null && !ai.missing().isEmpty() && !MEMORY.isAside(slot)) {
            MEMORY.aside(slot, ai.serialize(), ai.missingLabels(), true, false);
            logMemory("aside", "gone");
        }
        FilterMemory.Shown shown = MEMORY.shown(slot, choice());
        switch (shown) {
            case SAVED -> logMemory("saved", "");
            case USED -> {
                boolean narrowed = ai == null ? state().narrowed() : ai.narrowed();
                if (!narrowed) return;
                logMemory("used", "");
                if (!recallSaid && activeScreen && Notify.offer("已按上次的筛选显示：" + labels)) recallSaid = true;
            }
            case ASIDE -> Notify.show(MEMORY.notice(slot, shown));
            case DROPPED -> {
                logMemory("dropped", "");
                Notify.show(MEMORY.notice(slot, shown));
            }
        }
    }

    /** What was kept shows nothing: everything instead, and what was kept stays kept. */
    private void giveWay(String why, boolean clean) {
        // Past its time it was slow, whatever it came to in the end.
        boolean late = recall.left(SystemClock.uptimeMillis()) == 0;
        MEMORY.aside(slot(), everything(), choiceLabels(), clean && !late, false);
        logMemory("aside", why);
        reopen();
        load(0);
    }

    /** Everything has no cards either: it is not the choice's fault, which is in its place again when the user asks once more. */
    private void takeBack() {
        MEMORY.back(slot());
        logMemory("back", "");
        reopen();
        // No load follows that could bring the topics of 短剧漫剧: its old rows would take no pick, and Down would lead to them
        // and not to 重试.
        if (!canFilter()) updateOptions();
    }

    /** The tab goes on with what the memory now has in force. */
    private void reopen() {
        cancel();
        if (active == AI_DRAMA) openAiRunner();
        else {
            states.remove(active);
            // The rows an open panel keeps may lack the choice now in force (短剧, before any source has answered).
            if (isSourceFilter() && !isListed()) sourceGroups.remove(active);
        }
        // An open panel stays, with the rows it has until 短剧漫剧 has its topics again: closed under the remote, it left it on
        // the tab, and the next Right, meant for an option, opened 主页.
        if (canFilter() || !panelOpen()) updateOptions();
    }

    /** Whether the rows made for the open tab have every choice now in force. */
    private boolean isListed() {
        List<FilterGroup> rows = sourceGroups.get(active);
        if (rows == null) return true;
        for (DiscoveryCatalog.Group group : DiscoveryCatalog.groups(active)) {
            String chosen = state().value(group.key);
            if (group.key.equals("content") || group.options.isEmpty() || group.options.get(0).value.equals(chosen)) continue;
            if (rows.stream().noneMatch(row -> row.key.equals(group.key) && row.options.stream().anyMatch(choice -> choice.value.equals(chosen)))) return false;
        }
        return true;
    }

    /** With each round: the first one under what was kept starts the time the user waits for its cards at most. */
    private void startRecall() {
        if (onTrial() && recall.start(SystemClock.uptimeMillis())) recallLate();
    }

    /**
     * Shows everything when the time is over, whether a round is under way, one is about to follow or a retry waits, and
     * comes again for what is left of it. Home coming back asks too. 短剧漫剧 waits for its one source, which everything
     * would have to come from as well.
     */
    private void recallLate() {
        if (!activeScreen || !recall.running() || !isSourceFilter() || !items.isEmpty() || VodConfig.get().getSites().isEmpty() || !onTrial()) return;
        long left = recall.left(SystemClock.uptimeMillis());
        if (left > 0) App.post(recallLate, left);
        else giveWay("late", false);
    }

    /** Never says what was chosen. */
    private void logMemory(String did, String why) {
        long ms = recall.running() ? recall.spent(SystemClock.uptimeMillis()) : SystemClock.elapsedRealtime() - roundStart;
        DiagnosticLog.write(activity, "filter_memory", "tab=" + names[active] + " did=" + did + (why.isEmpty() ? "" : " why=" + why)
                + " misses=" + MEMORY.misses(slot()) + (did.equals("scope") ? "" : " ms=" + ms));
    }

    private TextView button(String label) {
        TextView view = new TextView(activity);
        view.setId(View.generateViewId());
        view.setText(label);
        view.setTextColor(ResUtil.getColor(com.fongmi.android.tv.R.color.tv_theme_text));
        view.setTextSize(14);
        view.setGravity(android.view.Gravity.CENTER);
        view.setFocusable(true);
        view.setFocusableInTouchMode(false);
        view.setBackgroundResource(R.drawable.discovery_filter_control);
        view.setPadding(ResUtil.dp2px(12), 0, ResUtil.dp2px(12), 0);
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(-2, ResUtil.dp2px(34));
        params.setMarginEnd(ResUtil.dp2px(6));
        view.setLayoutParams(params);
        return view;
    }

    /**
     * OK on 主页 while it is open reloaded the whole page each time, 55 times in 30s on a TV whose user
     * kept the key down (2026-11-23). It now only goes back to the top; a page that is empty or failed
     * still loads again.
     */
    private void selectHome() {
        if (active != 0) { select(0); return; }
        if (busy) return;
        if (items.isEmpty() || failed) select(0);
        else binding.recycler.scrollToPosition(0);
    }

    private void select(int index) {
        if (active == index && index > 0 && index < names.length) {
            // A finger's tap comes with no key to guard.
            if (toggleFilters(null, false) && !binding.categories.isInTouchMode()) guardKey();
            return;
        }
        Notify.withdraw();
        cancel();
        if (isSourceFilter()) state().select("content", "");
        active = index;
        page = 0;
        scanBudget.reset();
        more = true;
        failed = false;
        pendingRefresh = false;
        boolean headerFocused = binding.actions.hasFocus() || binding.toolbar.hasFocus();
        if (headerFocused && !isHome()) focusCurrentTab();
        setHeadersExpanded(isHome(), activeScreen);
        for (int i = 0; i < binding.actions.getChildCount(); i++) {
            View action = binding.actions.getChildAt(i);
            action.setSelected(isHistory() && Integer.valueOf(R.string.home_recent).equals(action.getTag()));
        }
        binding.recycler.scrollToPosition(0);
        showFilters(false);
        status("");
        if (isHistory()) { showHistory.run(); return; }
        items.clear();
        // Provider/source loads clear their own first page; AI enters its runner directly.
        if (active == AI_DRAMA) showCards();
        load(0);
    }

    private static final long HEADER_SLIDE_MS = 220;

    /**
     * Shows the Home-only header rows (title/weather/clock and the shortcuts) on 主页 and hides them on the
     * other tabs. The rows used to grow or shrink frame by frame, which laid the whole page out, cards
     * included, on every frame of the 280ms change; on the user's TV that stuttered each time the remote
     * left or reached 主页 (2026-10-25). Now the page is laid out once at its final size and the rows
     * below slide from where they were to where they are, a translation the render thread draws cheaply.
     */
    private void setHeadersExpanded(boolean expanded, boolean animate) {
        ViewGroup column = (ViewGroup) binding.topHeader.getParent();
        boolean changed = binding.topHeader.getVisibility() != (expanded ? View.VISIBLE : View.GONE)
                || binding.shortcutHeader.getVisibility() != (expanded ? View.VISIBLE : View.GONE);
        endHeaderSlide();
        int[] before = new int[column.getChildCount()];
        for (int i = 0; i < before.length; i++) before[i] = column.getChildAt(i).getTop();
        binding.topHeader.setExpanded(expanded, false);
        binding.shortcutHeader.setExpanded(expanded, false);
        if (!changed || !animate || !column.isLaidOut()) return;
        column.getViewTreeObserver().addOnPreDrawListener(new android.view.ViewTreeObserver.OnPreDrawListener() {
            @Override
            public boolean onPreDraw() {
                column.getViewTreeObserver().removeOnPreDrawListener(this);
                android.view.animation.Interpolator ease = new android.view.animation.PathInterpolator(0.2f, 0f, 0f, 1f);
                for (int i = 0; i < before.length && i < column.getChildCount(); i++) {
                    View child = column.getChildAt(i);
                    if (child.getVisibility() != View.VISIBLE) continue;
                    if (child == binding.topHeader || child == binding.shortcutHeader) {
                        child.setAlpha(0f);
                        child.animate().alpha(1f).setDuration(HEADER_SLIDE_MS).setInterpolator(ease).start();
                    }
                    int offset = before[i] - child.getTop();
                    if (offset == 0) continue;
                    child.setTranslationY(offset);
                    child.animate().translationY(0f).setDuration(HEADER_SLIDE_MS).setInterpolator(ease).start();
                }
                return true;
            }
        });
    }

    private void endHeaderSlide() {
        ViewGroup column = (ViewGroup) binding.topHeader.getParent();
        for (int i = 0; i < column.getChildCount(); i++) {
            View child = column.getChildAt(i);
            child.animate().cancel();
            child.setTranslationY(0f);
            if (child == binding.topHeader || child == binding.shortcutHeader) child.setAlpha(1f);
        }
    }

    private void updateTabs() {
        boolean open = panelOpen(), rows = canFilter();
        for (int i = 0; i < tabs.size(); i++) {
            TextView tab = tabs.get(i);
            boolean filterable = i == active && rows, expanded = filterable && open;
            tab.setSelected(i == active);
            // Every change below relays the tab out; on a slow TV re-applying all of it to nine tabs on
            // each switch was part of the lag (2026-10-25), so only a changed state is applied.
            String state = filterable + "/" + expanded;
            if (state.equals(tab.getTag(R.id.home_category_state))) continue;
            boolean first = tab.getTag(R.id.home_category_state) == null;
            tab.setTag(R.id.home_category_state, state);
            if (first) {
                tab.setSingleLine(true);
                tab.setMaxLines(1);
                tab.setIncludeFontPadding(true);
                tab.setLineSpacing(0, 1);
                tab.setPadding(tab.getPaddingLeft(), tab.getPaddingTop(), tab.getPaddingRight(), 0);
                tab.setText(names[i]);
            }
            // Same size open or closed, up or down, filterable or not; only visibility and direction change.
            Drawable indicator = androidx.core.content.ContextCompat.getDrawable(activity,
                    expanded ? R.drawable.home_filter_chevron_up : R.drawable.home_filter_chevron_down).mutate();
            int size = ResUtil.dp2px(FILTER_INDICATOR_DP);
            indicator.setBounds(0, 0, size, size);
            indicator.setAlpha(filterable ? 255 : 0);
            tab.setCompoundDrawablesRelative(null, null, indicator, null);
            // The arrow fades in on the tab that just opened instead of popping up (user 2026-10-25).
            if (filterable && !first && !Boolean.TRUE.equals(tab.getTag(R.id.home_category_arrow))) fadeIn(tab, indicator);
            tab.setTag(R.id.home_category_arrow, filterable);
            int background = filterable ? R.drawable.home_category : R.drawable.home_category_plain;
            if (!Integer.valueOf(background).equals(tab.getTag(R.id.home_category_background))) {
                // An inset background would hand its inset to the padding; keep the tab's own.
                int left = tab.getPaddingLeft(), top = tab.getPaddingTop(), right = tab.getPaddingRight(), bottom = tab.getPaddingBottom();
                tab.setBackgroundResource(background);
                tab.setPadding(left, top, right, bottom);
                tab.setTag(R.id.home_category_background, background);
            }
            tab.setContentDescription(filterable ? names[i] + "，" + (expanded ? "点击收起筛选" : "点击展开筛选") : names[i]);
        }
    }

    private static void fadeIn(TextView tab, Drawable indicator) {
        android.animation.ValueAnimator fade = android.animation.ValueAnimator.ofInt(0, 255);
        fade.setDuration(180);
        fade.addUpdateListener(animation -> {
            indicator.setAlpha((int) animation.getAnimatedValue());
            tab.invalidate();
        });
        fade.start();
    }

    private boolean panelOpen() {
        return binding.filterPanel.getVisibility() == View.VISIBLE;
    }

    private void showFilters(boolean visible) {
        boolean opening = visible && !panelOpen();
        if (opening) adoptReach();
        boolean filterable = visible && canFilter();
        if (filterable) { ensureFilters(); updateOptionSelections(); sizePanel(); }
        // The focus first: a panel hidden with the focus inside hands it to 主页, which opens 250ms later.
        else if (binding.filterPanel.hasFocus()) focusCurrentTab();
        binding.filterPanel.setVisibility(filterable ? View.VISIBLE : View.GONE);
        if (opening && filterable) { binding.filterPanel.scrollTo(0, 0); revealBeforeDraw(options.values()); }
        if (!filterable) { returnCard = null; returnItem = null; }
        updateTabs();
        updateDownFocus();
        if (!visible) binding.recycler.post(this::loadNearEnd);
    }

    /** All rows, but no more than 70% of the window: on a phone the open tab, which closes the panel again, stays in reach. */
    private void sizePanel() {
        int window = binding.getRoot().getHeight();
        if (window <= 0) window = activity.getResources().getDisplayMetrics().heightPixels;
        int rows = FilterRows.count(displayedGroups.stream().map(FilterGroup::key).toList());
        int height = Math.min(ResUtil.dp2px(FilterRows.height(rows)), (int) (window * 0.7f));
        if (binding.filterPanel.getLayoutParams().height == height) return;
        binding.filterPanel.getLayoutParams().height = height;
        binding.filterPanel.requestLayout();
    }

    // The card that had the focus when MENU opened the panel over it, the film it showed and the list that was in.
    private View returnCard;
    private Object returnItem;
    private int returnGeneration;

    /**
     * OK or a tap on the open tab, and MENU: opens the panel, or closes it. The remote then stands on the option in
     * force in the first row (user 2026-12-23); a finger needs no focus. False when there is nothing to filter by (yet).
     */
    private boolean toggleFilters(View card, boolean menu) {
        if (panelOpen()) return closeFilters(menu);
        if (!canFilter()) return false;
        preferences.edit().putBoolean(HINT_USED, true).apply();
        Notify.withdraw();
        showFilters(true);
        returnCard = card; returnItem = cardItem(card); returnGeneration = generation;
        TextView option = firstOption();
        // MENU can come while the screen is in touch mode, from a remote app on a phone, and has to end that first.
        if (option != null && menu) option.requestFocusFromTouch();
        else if (option != null && !option.isInTouchMode()) option.requestFocus();
        return true;
    }

    /** MENU opens and closes the panel on every tab that has one, from deep in the cards too. False on 主页 and 历史: the source list. */
    public boolean menu() {
        // The focus has only just reached another tab and its 250ms are still running: that tab is meant.
        if (tabPending) { binding.categories.removeCallbacks(focusSelect); selectFocusedTab(); }
        if (isHome() || isHistory()) return false;
        if (toggleFilters(activity.getCurrentFocus(), true)) guardKey();
        return true;
    }

    /** The film a view among the cards shows, null for any other view and for a card already taken out of the list. */
    private Object cardItem(View view) {
        return view != null && binding.recycler.findContainingViewHolder(view) instanceof ItemBridgeAdapter.ViewHolder holder
                && holder.getBindingAdapterPosition() != androidx.recyclerview.widget.RecyclerView.NO_POSITION ? holder.getItem() : null;
    }

    // One press on some remotes arrives as two, and the second would undo the first or open the film under the panel.
    private final PressGuard guard = new PressGuard();
    private static final long HISTORY_GUARD_MS = 200;
    private int lastKey;
    private long lastKeyTime;

    /** Hears of every key first; true for a press to leave out. */
    public boolean repeated(KeyEvent event) {
        lastKey = KeyUtil.isEnterKey(event) ? KeyEvent.KEYCODE_DPAD_CENTER : event.getKeyCode();
        lastKeyTime = event.getEventTime();
        return guard.drops(lastKey, KeyUtil.isActionDown(event), event.getRepeatCount(), lastKeyTime);
    }

    /** The key just pressed has opened or closed the panel. */
    private void guardKey() {
        if (lastKey == KeyEvent.KEYCODE_DPAD_CENTER || lastKey == KeyEvent.KEYCODE_MENU) guard.arm(lastKey, lastKeyTime);
    }

    private static final String HINT_USED = "hint_used", HINT_COUNT = "hint_count";
    private static boolean hintSaid;
    private TextView panelHint;

    /** Speaks to whoever is using the panel now: a panel opened by a finger can go on with the remote. */
    private void updatePanelHint() {
        String words = FilterHint.open(names[active], binding.filterPanel.isInTouchMode());
        if (!words.contentEquals(panelHint.getText())) panelHint.setText(words);
    }

    /** Once the cards are there, with the remote still on the tab or, by touch, the cards not yet moved: how to open the panel. */
    private void offerHint() {
        // While Home starts the cards can be there without being seen yet.
        if (hintSaid || !activeScreen || items.isEmpty() || !binding.recycler.isShown() || panelOpen() || !canFilter()) return;
        boolean touch = binding.categories.isInTouchMode();
        if (touch ? binding.recycler.canScrollVertically(-1) : !tabs.get(active).isFocused()) return;
        int count = preferences.getInt(HINT_COUNT, 0);
        if (!FilterHint.due(preferences.getBoolean(HINT_USED, false), count) || !Notify.offer(FilterHint.closed(names[active], touch))) return;
        hintSaid = true;
        preferences.edit().putInt(HINT_COUNT, count + 1).apply();
    }

    public void shortcutsChanged() {
        updateDownFocus();
    }

    private void updateDownFocus() {
        // Inactive tabs must not keep links to hidden filters or rebuilt shortcuts.
        for (TextView tab : tabs) tab.setNextFocusDownId(View.NO_ID);
        if (active < tabs.size()) {
            TextView option = panelOpen() ? firstOption() : null;
            int next = option == null ? View.NO_ID : option.getId();
            if (next == View.NO_ID && binding.discoveryAction.getVisibility() == View.VISIBLE)
                next = binding.discoveryAction.getId();
            int shortcut = isHome() && binding.shortcutHeader.getVisibility() == View.VISIBLE && binding.actions.getChildCount() > 0
                    ? binding.actions.getChildAt(0).getId() : View.NO_ID;
            if (next == View.NO_ID) next = shortcut;
            // Without cards the empty grid itself took the focus, which nothing on screen showed, and the first card to
            // arrive then counted as one the user had gone to (2026-12-23). Down stays where it is until there are some.
            boolean empty = items.isEmpty();
            if (next == View.NO_ID && empty) next = tabs.get(active).getId();
            tabs.get(active).setNextFocusDownId(next);
            binding.discoveryAction.setNextFocusUpId(tabs.get(active).getId());
            binding.discoveryAction.setNextFocusDownId(!empty ? binding.recycler.getId() : shortcut != View.NO_ID ? shortcut : binding.discoveryAction.getId());
            binding.discoveryContinue.setNextFocusUpId(tabs.get(active).getId());
            binding.discoveryContinue.setNextFocusDownId(!empty ? binding.recycler.getId() : shortcut != View.NO_ID ? shortcut : binding.discoveryContinue.getId());
            binding.discoveryAction.setNextFocusRightId(binding.discoveryContinue.getVisibility() == View.VISIBLE
                    ? binding.discoveryContinue.getId() : View.NO_ID);
            binding.discoveryContinue.setNextFocusLeftId(binding.discoveryAction.getId());
        }
    }

    /**
     * Back, MENU and OK end alike (user 2026-12-23): opened by MENU from a card and nothing picked since, the focus goes
     * back to that card, if it still shows the same film; else to the open tab, from where Down leads into the list.
     */
    public boolean closeFilters() {
        return closeFilters(false);
    }

    /** menu: MENU is a remote's key also when a finger opened the panel, and leaves the focus somewhere; a finger needs none. */
    private boolean closeFilters(boolean menu) {
        if (!panelOpen()) return false;
        boolean touch = binding.filterPanel.isInTouchMode();
        if (!touch || menu) {
            boolean same = returnItem != null && returnGeneration == generation && returnItem == cardItem(returnCard);
            // The finger may have touched the panel meanwhile: the key ends touch mode first.
            if (!same || !returnCard.requestFocusFromTouch()) {
                if (touch) tabs.get(active).requestFocusFromTouch();
                else focusCurrentTab();
            }
        }
        showFilters(false);
        return true;
    }

    private void filters() {
        binding.filters.removeAllViews();
        options.clear();
        displayedGroups = List.of();
        formLabel = formNote = null;
        filterViewTab = active;
        if (isHome() || isHistory()) return;
        List<FilterGroup> groups = filterGroups();
        displayedGroups = groups;
        LinearLayout header = new LinearLayout(activity);
        header.setGravity(android.view.Gravity.CENTER_VERTICAL);
        TextView title = new TextView(activity);
        title.setText(names[active]);
        title.setTextColor(ResUtil.getColor(com.fongmi.android.tv.R.color.tv_theme_text));
        title.setTextSize(16);
        title.setTypeface(null, android.graphics.Typeface.BOLD);
        title.setGravity(android.view.Gravity.CENTER_VERTICAL);
        header.addView(title, new LinearLayout.LayoutParams(0, ResUtil.dp2px(38), 1));
        panelHint = text("", R.color.tv_theme_filter_hint);
        header.addView(panelHint, new LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, ResUtil.dp2px(38)));
        binding.filters.addView(header);
        FrameLayout forms = null;
        for (FilterGroup group : groups) {
            boolean form = FilterRows.isForm(group.key);
            FrameLayout place = form && forms != null ? forms : addRow(form ? FilterRows.FORM_LABEL : group.label);
            if (form && forms == null) {
                forms = place;
                formLabel = (TextView) ((ViewGroup) place.getParent()).getChildAt(0);
                formNote = text("", R.color.tv_theme_filter_note);
                formNote.setBackgroundResource(R.drawable.discovery_filter_note);
                formNote.setPadding(ResUtil.dp2px(12), 0, ResUtil.dp2px(12), 0);
                place.addView(formNote, new FrameLayout.LayoutParams(FrameLayout.LayoutParams.WRAP_CONTENT, ResUtil.dp2px(30), android.view.Gravity.CENTER_VERTICAL));
            }
            HorizontalScrollView scroll = new HorizontalScrollView(activity);
            scroll.setHorizontalScrollBarEnabled(false);
            scroll.setClipToPadding(false);
            scroll.setFocusable(false);
            LinearLayout values = new LinearLayout(activity);
            values.setGravity(android.view.Gravity.CENTER_VERTICAL);
            scroll.addView(values);
            // The updates right after this choose which of the form rows shows.
            if (form) scroll.setVisibility(View.GONE);
            place.addView(scroll, new FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT));
            List<TextView> controls = new ArrayList<>();
            for (Choice option : group.options) {
                TextView view = option(option.label);
                view.setTag(option.value);
                view.setContentDescription(group.label + "：" + option.label);
                view.setOnClickListener(v -> {
                    if (active == AI_DRAMA) {
                        if (aiDramaRunner == null) return;
                        if (!aiDramaRunner.select(group.key, option.value)) { confirm(group.key, option.value); return; }
                        generation++;
                        cancelAutoRetry();
                        busy = false; failed = false; more = true; scanBudget.reset();
                        choose(group.key, option.label);
                        updateOptions();
                        binding.recycler.scrollToPosition(0);
                        // As on the other tabs: a card of the choice before must not be there to be opened (2026-12-23).
                        items.clear(); showCards();
                        loadAiDrama(false);
                        return;
                    }
                    if (!state().select(group.key, option.value)) { if (isSourceFilter()) confirm(group.key, option.value); return; }
                    if (isSourceFilter()) choose(group.key, option.label);
                    else persist();
                    updateOptions();
                    load(0);
                });
                values.addView(view);
                controls.add(view);
            }
            // Keep horizontal D-pad navigation within a row, including its scroll viewport.
            for (int i = 0; i < controls.size(); i++) {
                TextView view = controls.get(i);
                view.setNextFocusLeftId(controls.get(Math.max(0, i - 1)).getId());
                view.setNextFocusRightId(controls.get(Math.min(controls.size() - 1, i + 1)).getId());
                // A tall ScrollView searches for Up targets inside itself first, so the first row
                // routes Up explicitly back to the category above the panel (optionKey).
                if (options.isEmpty()) view.setNextFocusUpId(tabs.get(active).getId());
                view.setOnKeyListener(this::optionKey);
            }
            options.put(group.key, new FilterRow(scroll, controls));
        }
    }

    /** A row of the panel: its name, and beside it the place for its options. */
    private FrameLayout addRow(String name) {
        LinearLayout row = new LinearLayout(activity);
        row.setGravity(android.view.Gravity.CENTER_VERTICAL);
        row.addView(text(name, R.color.tv_theme_text), new LinearLayout.LayoutParams(ResUtil.dp2px(58), ResUtil.dp2px(40)));
        FrameLayout place = new FrameLayout(activity);
        row.addView(place, new LinearLayout.LayoutParams(0, ResUtil.dp2px(40), 1));
        binding.filters.addView(row);
        return place;
    }

    private TextView text(String text, int color) {
        TextView view = new TextView(activity);
        view.setText(text);
        view.setTextColor(ResUtil.getColor(color));
        view.setTextSize(13);
        view.setSingleLine(true);
        view.setGravity(android.view.Gravity.CENTER_VERTICAL);
        return view;
    }

    /** One choice of a row. The one in force is bold, which is wider for digits and Latin letters: that width is there from the start, so no neighbour moves. */
    private TextView option(String label) {
        TextView view = button(label);
        view.setTextColor(androidx.core.content.ContextCompat.getColorStateList(activity, R.color.discovery_filter_text));
        android.text.TextPaint bold = new android.text.TextPaint(view.getPaint());
        bold.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
        view.setMinWidth((int) Math.ceil(bold.measureText(label)) + view.getPaddingLeft() + view.getPaddingRight());
        return view;
    }

    private final List<FilterRow> unrevealed = new ArrayList<>();

    /**
     * Brings rows to where the option in force can be seen, once, before they are first drawn: before their layout there
     * is nothing to scroll. Afterwards only the user moves a row (2026-12-23: a pick in one row must not move the
     * others back).
     */
    private void revealBeforeDraw(Collection<FilterRow> rows) {
        boolean waiting = !unrevealed.isEmpty();
        unrevealed.addAll(rows);
        if (waiting || rows.isEmpty()) return;
        binding.filterPanel.getViewTreeObserver().addOnPreDrawListener(new ViewTreeObserver.OnPreDrawListener() {
            @Override
            public boolean onPreDraw() {
                binding.filterPanel.getViewTreeObserver().removeOnPreDrawListener(this);
                unrevealed.forEach(FilterRow::reveal);
                unrevealed.clear();
                return true;
            }
        });
    }

    // The 形式 place of 电视筛选: the name on its left and the grey line it holds while no forms apply; null on other tabs.
    private TextView formLabel, formNote;

    /**
     * Puts the forms of the type in force into the 形式 place, or the grey line. The new row is shown first, then takes
     * the focus from the old one, and only then does the old one go: a view hidden with the focus hands it to 主页,
     * which opens 250ms later. Every way of changing the type comes through here: a pick, an opening of the panel,
     * and the return to the earlier choices after a pick without cards.
     */
    private void updateForms() {
        if (formNote == null) return;
        String type = selectedValue(FilterRows.TYPE);
        FilterRow next = options.get(FilterRows.formOf(type));
        if (next != null && !next.shown()) {
            next.strip.setVisibility(View.VISIBLE);
            revealBeforeDraw(List.of(next));
        }
        for (Map.Entry<String, FilterRow> entry : options.entrySet()) {
            FilterRow row = entry.getValue();
            if (!FilterRows.isForm(entry.getKey()) || row == next) continue;
            if (row.strip.hasFocus()) {
                FilterRow target = next != null ? next : options.get(FilterRows.TYPE);
                if (target != null && target.selected() != null) target.selected().requestFocus();
            }
            row.strip.setVisibility(View.GONE);
        }
        formNote.setText(FilterRows.note(type));
        formNote.setVisibility(next == null ? View.VISIBLE : View.GONE);
        formLabel.setTextColor(ResUtil.getColor(next == null ? R.color.tv_theme_filter_label_off : R.color.tv_theme_text));
    }

    private void ensureFilters() {
        if (isHome() || isHistory()) return;
        // Native discovery groups are static.  AI groups can arrive later, so the
        // active-tab marker is also checked to avoid reusing a stale tab's controls.
        if (filterViewTab == active && displayedGroups.equals(filterGroups())) return;
        filters();
    }

    private void rebuildFiltersPreservingFocus() {
        String focusKey = null;
        Object focusValue = null;
        boolean pending = optionPending, pressed = false;
        for (var group : options.entrySet()) for (TextView view : group.getValue().chips) {
            if (!view.hasFocus() || view.isInTouchMode()) continue;
            focusKey = group.getKey(); focusValue = view.getTag(); pressed = view.isPressed();
        }
        // Hold the focus on the tab meanwhile: the rows it stands in are about to go.
        if (focusKey != null) focusCurrentTab();
        filters(); showFilters(true);
        revealBeforeDraw(options.values());
        FilterRow row = focusKey == null ? null : options.get(focusKey);
        if (row == null || !row.shown()) return;
        TextView same = null;
        for (TextView view : row.chips) if (Objects.equals(view.getTag(), focusValue)) same = view;
        TextView target = same != null ? same : row.selected();
        if (target == null) return;
        parkingFocus = true;
        try { target.requestFocus(); } finally { parkingFocus = false; }
        // The option is no longer offered: the release of OK is not for the one that stands in for it.
        if (same == null) return;
        // The remote had only just reached this option: it is still taken after its pause, or by the release of OK.
        if (pending && !target.isSelected()) takeOptionLater();
        target.setPressed(pressed);
    }

    /** After a change of the choices or of the rows themselves: the open panel, or only the arrow on the tab. */
    private void updateOptions() {
        // Metadata may arrive while the panel is closed.  Defer its rows until the
        // next explicit expand instead of doing hidden UI work for every response.
        if (!panelOpen()) updateTabs();
        else if (canFilter() && (filterViewTab != active || !displayedGroups.equals(filterGroups()))) rebuildFiltersPreservingFocus();
        else showFilters(true);
    }

    private void updateOptionSelections() {
        if (filterViewTab != active) return;
        for (Map.Entry<String, FilterRow> group : options.entrySet()) {
            String selected = selectedValue(group.getKey());
            for (TextView view : group.getValue().chips) {
                boolean chosen = selected.equals(view.getTag());
                if (chosen == view.isSelected()) continue;
                view.setSelected(chosen);
                view.setTypeface(null, chosen ? android.graphics.Typeface.BOLD : android.graphics.Typeface.NORMAL);
            }
        }
        updateForms();
        // A panel opened by a finger has no focus: a remote's first key starts on this option instead of on 主页 (Android 9
        // and later; before, the touch mode listener sees to it).
        TextView first = firstOption();
        if (first != null) Util.focusByDefault(first);
        updatePanelHint();
    }

    private void status(String text) {
        status(text, "", null);
    }

    private void status(String text, String label, Runnable action) {
        status(text, label, action, null);
    }

    private void status(String text, String label, Runnable action, Runnable resume) {
        boolean losingFocus = binding.discoveryAction.hasFocus() && action == null
                || binding.discoveryContinue.hasFocus() && resume == null;
        statusAction = action;
        continueAction = resume;
        binding.discoveryStatus.setText(text);
        binding.discoveryAction.setText(label);
        binding.discoveryAction.setVisibility(action == null ? View.GONE : View.VISIBLE);
        binding.discoveryContinue.setText("继续查找");
        binding.discoveryContinue.setVisibility(resume == null ? View.GONE : View.VISIBLE);
        binding.discoveryStatusRow.setVisibility(text.isEmpty() && action == null ? View.GONE : View.VISIBLE);
        if (losingFocus && !binding.discoveryAction.isInTouchMode()) focusCurrentTab();
        updateDownFocus();
    }

    private void outcome(String message, Runnable retry, Runnable resume) {
        if (failed) status(message, "重试", () -> {
            cancelAutoRetry(); scanBudget.reset(); retry.run();
        }, scanBudget.paused() && more ? () -> { cancelAutoRetry(); scanBudget.reset(); resume.run(); } : null);
        else if (scanBudget.paused()) status(items.isEmpty() ? "暂未找到符合条件的内容" : "暂未找到更多符合条件的内容",
                "继续查找", () -> { scanBudget.reset(); resume.run(); });
        else status(message);
    }

    private void load(int targetPage) {
        load(targetPage, 0);
    }

    private void load(int targetPage, int retryAttempt) {
        if (active == AI_DRAMA) { loadAiDrama(false, retryAttempt); return; }
        if (isSourceFilter()) { loadSource(targetPage == 0, false); return; }
        cancel();
        int token = generation;
        busy = true;
        failed = false;
        if (targetPage == 0) {
            scanBudget.reset();
            pendingRefresh = true;
            providerCursors.clear();
            items.clear(); showCards();
        }
        // Normal refresh/paging is intentionally silent; the cards themselves
        // provide progress and empty/error states remain available when needed.
        status("");
        List<DiscoveryCatalog.Request> specs = DiscoveryCatalog.requests(state(), targetPage);
        List<DiscoveryCatalog.Page> batches = new ArrayList<>(Collections.nCopies(specs.size(), null));
        requestProvider(specs, batches, targetPage, retryAttempt, token);
    }

    private void requestProvider(List<DiscoveryCatalog.Request> specs, List<DiscoveryCatalog.Page> batches,
                                 int targetPage, int retryAttempt, int token) {
        busy = true;
        status("");
        int before = items.size();
        roundError = null;
        beginRound("douban");
        int[] remaining = {(int) batches.stream().filter(Objects::isNull).count()};
        for (int i = 0; i < specs.size(); i++) {
            // Keep successful responses and only reissue the failed provider slots.
            if (batches.get(i) != null) continue;
            int slot = i;
            fetch(specs.get(i).effective(), result -> App.post(() -> {
                if (token != generation || activity.isDestroyed() || activity.isFinishing()) return;
                batches.set(slot, result);
                if (--remaining[0] != 0) return;
                finish(specs, batches, targetPage, retryAttempt, token, before);
            }));
        }
    }

    /** One provider page; a Douban refusal of the web endpoint retries once from the mobile API. */
    private void fetch(DiscoveryCatalog.Request spec, Consumer<DiscoveryCatalog.Page> complete) {
        Call call = client.newCall(new Request.Builder().url(spec.url).headers(Headers.of(spec.headers)).build());
        requests.add(call);
        call.enqueue(new Callback() {
            @Override public void onFailure(Call call, IOException error) {
                roundError = NetTrace.reason(error);
                complete.accept(null);
            }
            @Override public void onResponse(Call call, Response response) {
                try (response) {
                    if (DiscoveryCatalog.refused(response.code()) && spec.fallback != null) {
                        DiscoveryCatalog.webRefused();
                        App.post(() -> { if (!call.isCanceled()) fetch(spec.fallback, complete); });
                        return;
                    }
                    if (!response.isSuccessful() || response.body() == null) {
                        roundError = "HTTP" + response.code();
                        throw new IOException("Unavailable");
                    }
                    complete.accept(DiscoveryCatalog.parse(response.body().string()));
                } catch (Exception error) {
                    if (roundError == null) roundError = NetTrace.reason(error);
                    complete.accept(null);
                }
            }
        });
    }

    private void openAiRunner() {
        scanBudget.reset();
        askingAgain = "";
        aiOpened = openAiDrama();
        aiDramaRunner = new AiDramaRunner(client, aiDramaCache, aiOpened);
    }

    private void loadAiDrama(boolean retry) {
        loadAiDrama(retry, 0);
    }

    private void loadAiDrama(boolean retry, int retryAttempt) {
        if (aiDramaRunner == null) {
            openAiRunner();
            // A successful metadata cache can restore real choices synchronously: the tab gets its arrow at once.
            updateOptions();
        }
        int token = generation;
        busy = true; failed = false; pendingRefresh = false;
        status(retry ? askingAgain : "");
        int before = items.size();
        beginRound("ai");
        startRecall();
        aiDramaRunner.load(retry, batch -> {
            if (token != generation || active != AI_DRAMA || activity.isDestroyed() || activity.isFinishing()) return;
            if (aiDramaRunner == null || !aiDramaRunner.current()) { configChanged(); configReady(); return; }
            updateOptions();
            items.clear(); items.addAll(batch.items());
            showCards();
            if (items.size() > before) cardsCame();
            binding.recycler.setContentDescription("片单，共" + items.size() + "部");
            more = batch.more();
            if (!batch.finished()) {
                if (!askingAgain.isEmpty() && !items.isEmpty()) { askingAgain = ""; status(""); }
                return;
            }
            String cause = aiDramaRunner.failure();
            if (AiDramaRunner.NO_SITE.equals(cause)) {
                // Not a failure to retry: this configuration has no such source. A phone opened the tab on one
                // and got 短剧漫剧加载失败 with automatic retries 52 times (2026-11-21).
                // Nor is it said of one that is not there yet, or not loaded.
                boolean configured = !android.text.TextUtils.isEmpty(VodConfig.getUrl()), sites = !VodConfig.get().getSites().isEmpty();
                logRound(before, sites ? AiDramaRunner.NO_SITE : SourceEmptyNotice.outcome(configured, sites));
                busy = false; failed = false; more = false;
                cancelAutoRetry();
                status(SourceEmptyNotice.text(configured, sites, "当前配置没有短剧漫剧片源"));
                return;
            }
            logRound(before, batch.failed() ? "failed" + (cause.isEmpty() ? "" : ":" + cause) + (aiDramaRunner.network().isEmpty() ? "" : " " + aiDramaRunner.network())
                    : batch.metadataFailed() ? "metadata_failed" : null);
            busy = false; failed = batch.failed() || batch.metadataFailed();
            scanBudget.accept(before, items.size(), more);
            boolean unanswered = batch.failed() && items.isEmpty() && aiDramaRunner.unanswered();
            // A pick without cards stays on the page it was made on, which says so. One the tab was opened on again goes back.
            if (items.isEmpty() && !failed && !more && aiOpened.equals(MEMORY.open(slot())) && revertPick()) return;
            if (items.isEmpty() && (failed || !more || scanBudget.paused()) && onTrial()) {
                giveWay(batch.failed() ? "failed" : batch.metadataFailed() ? "topics" : "empty", batch.complete());
                if (batch.failed()) { askingAgain = AiDramaNotice.retrying(unanswered); status(askingAgain); }
                return;
            }
            askingAgain = AiDramaNotice.retrying(unanswered);
            if (failed) scheduleAutoRetry(token, retryAttempt, () -> loadAiDrama(true, retryAttempt + 1));
            else cancelAutoRetry();
            boolean scanMore = more && !failed && !scanBudget.paused();
            // A pause is no end: 继续查找 goes on from the page it came to.
            boolean back = items.isEmpty() && autoRetry == null && (failed || !more) && MEMORY.isAside(slot());
            String message = batch.failed() ? items.isEmpty() ? AiDramaNotice.failed(unanswered) : "加载更多失败，已保留当前片单"
                    : batch.metadataFailed() ? items.isEmpty() ? "题材筛选加载失败" : "题材筛选加载失败，已保留当前片单"
                    : items.isEmpty() ? more ? "暂未找到符合条件的短剧漫剧" : "暂无符合条件的短剧漫剧" : "";
            // A failure that will be retried automatically stays silent: showing it for the
            // ~0.7s backoff only flashed "加载失败" before the retry cleared it. One without an answer
            // may take its whole time again, and says so.
            if (failed && autoRetry != null) status(askingAgain);
            else if (back) {
                boolean trouble = failed;
                takeBack();
                failed = trouble;
                outcome(message, () -> loadAiDrama(false, 0), () -> loadAiDrama(false, 0));
            } else outcome(scanMore && items.isEmpty() ? "" : message,
                    () -> loadAiDrama(true, 0), () -> loadAiDrama(false, 0));
            if (scanMore) goOn(token, () -> loadAiDrama(false));
        });
    }

    /**
     * The round after one that found nothing, or not enough to fill the page. Out of sight it waits for the page to come
     * back: it was dropped, and a page left empty in the background stayed empty without a word (2026-12-26, found in review).
     */
    private void goOn(int token, Runnable round) {
        binding.recycler.post(() -> {
            if (token != generation || busy) return;
            if (!activeScreen) onReturn = () -> goOn(token, round);
            // Another round can have come in between, a source's retry for one, and have ended the looking.
            else if (!more || scanBudget.paused()) return;
            else if (items.isEmpty()) round.run();
            else loadNearEnd();
        });
    }

    private void loadSource(boolean reset, boolean retry) {
        loadSource(reset, retry, false);
    }

    private void loadSource(boolean reset, boolean retry, boolean manual) {
        if (reset) {
            cancel();
            items.clear(); showCards();
            page = 0; more = true; scanBudget.reset();
            sourceRunner = new SourceDiscoveryRunner(state(), client, sourceCache);
        }
        if (sourceRunner == null || !sourceRunner.current()) { configChanged(); return; }
        int token = generation;
        busy = true; failed = false; pendingRefresh = false;
        // Load silently; reserve the status row for actionable failures.
        status("");
        int before = items.size();
        beginRound("source");
        startRecall();
        Consumer<SourceDiscoveryRunner.Batch> callback = batch -> {
            if (token != generation || activity.isDestroyed() || activity.isFinishing()) return;
            if (sourceRunner == null || !sourceRunner.current()) { configChanged(); configReady(); return; }
            items.clear(); items.addAll(batch.items());
            showCards();
            binding.recycler.setContentDescription("片单，共" + items.size() + "部");
            more = batch.more();
            if (items.size() > before) cardsCame();
            if (!batch.finished()) return;
            updateReach();
            // No source at all (no configuration yet, or one still loading) is not "nothing matches".
            boolean configured = !android.text.TextUtils.isEmpty(VodConfig.getUrl());
            boolean sites = !VodConfig.get().getSites().isEmpty();
            String noSource = SourceEmptyNotice.text(configured, sites);
            boolean narrowed = noSource == null && state().narrowed();
            logRound(before, batch.failed() ? "partial_failed" : noSource != null ? SourceEmptyNotice.outcome(configured, sites)
                    : narrowed && items.isEmpty() ? "filtered_empty" : null);
            busy = false; failed = batch.failed(); page++;
            if (failed) scheduleAutoRetry(token, sourceRunner.retryAttempt(), () -> loadSource(false, true));
            else cancelAutoRetry();
            // Nothing, and nothing more to look through: not a page to leave the user on after a pick. An empty round with
            // pages left is followed by another, and a failed one by its retries.
            if (items.isEmpty() && noSource == null && !failed && !more && revertPick()) return;
            boolean adult = !state().value("content").isEmpty();
            // Retrying an unchanged failed cursor did not scan a healthy page.
            // Only actual page rounds consume its empty-result budget; recovery
            // with new visible cards still resets that budget.
            if (!retry || items.size() > before) scanBudget.accept(before, items.size(), more);
            boolean recalling = items.isEmpty() && noSource == null && onTrial();
            if (recalling && scanBudget.over(more, autoRetry != null)) {
                giveWay(failed ? "failed" : "empty", batch.complete());
                return;
            }
            boolean scanMore = more && !scanBudget.paused();
            String message = items.isEmpty() ? "暂无符合条件的站源内容" : "";
            if (batch.unsupported() > 0) message = items.isEmpty() ? "站源未提供符合所选条件的分类或标签" : "部分站源不支持所选筛选条件";
            if (failed) message = "部分站源加载失败";
            if (adult && items.isEmpty()) {
                message = more ? "暂未找到符合条件的18+内容" : failed ? "已加载站源暂无符合条件的18+内容" : "当前站源暂无符合条件的18+内容";
                if (failed) message += "，部分站源加载失败";
                // Keep intermediate empty rounds silent, then let the user continue
                // without scanning hundreds of source pages in the background.
                if (scanMore) message = "";
            }
            if (!failed && noSource != null && items.isEmpty()) message = noSource;
            // A pause is no end: 继续查找 goes on from the pages it came to.
            if (items.isEmpty() && noSource == null && !more && autoRetry == null && MEMORY.isAside(slot())) {
                boolean trouble = failed;
                takeBack();
                failed = trouble;
                outcome(message, () -> load(0), () -> load(0));
                return;
            }
            // Still looking under what was kept: a round or a retry follows, or everything takes its place.
            if (recalling) status("");
            else if (failed && !items.isEmpty()) {
                // Partial failures stay silent while usable cards remain.
                // Keep the independent scan-pause recovery reachable.
                if (scanBudget.paused() && more) status("暂未找到更多符合条件的内容", "继续查找", () -> {
                    cancelAutoRetry(); scanBudget.reset(); settleCards(); loadSource(false, false);
                });
                else status("");
            } else outcome(scanMore && !failed && items.isEmpty() ? "" : message,
                    () -> loadSource(false, true, true), () -> { settleCards(); loadSource(false, false); });
            if (scanMore) goOn(token, () -> loadSource(false, false));
        };
        if (manual) sourceRunner.retryFailed(callback);
        else sourceRunner.next(retry, callback);
    }

    private void finish(List<DiscoveryCatalog.Request> specs, List<DiscoveryCatalog.Page> batches, int targetPage,
                        int retryAttempt, int token, int before) {
        requests.clear();
        busy = false;
        failed = batches.contains(null);
        if (failed) scheduleAutoRetry(token, retryAttempt, () -> requestProvider(specs, batches, targetPage, retryAttempt + 1, token));
        else cancelAutoRetry();
        List<Vod> next = targetPage == 0 ? new ArrayList<>() : new ArrayList<>(items);
        Set<String> ids = new HashSet<>();
        for (Vod item : next) ids.add(item.getId());
        int count = batches.stream().filter(Objects::nonNull).mapToInt(batch -> batch.entries.size()).max().orElse(0);
        for (int i = 0; i < count; i++) for (DiscoveryCatalog.Page batch : batches)
            if (batch != null && i < batch.entries.size()) {
                DiscoveryCatalog.Entry entry = batch.entries.get(i);
                if (ids.add(entry.id)) next.add(entry.toVod());
            }
        items.clear();
        items.addAll(next);
        if (!failed) page = targetPage;
        pendingRefresh = false;
        more = false;
        for (int i = 0; i < batches.size(); i++) if (!failed && batches.get(i) != null) {
            SourcePageCursor cursor = providerCursors.computeIfAbsent(i, slot -> new SourcePageCursor());
            cursor.accept(batches.get(i).rawIds, 0);
            if (!cursor.exhausted() && batches.get(i).hasMore(specs.get(i))) more = true;
        }
        // Visible emptiness after adult/promo filtering says nothing about raw provider pages.
        binding.recycler.setContentDescription("片单，共" + items.size() + "部");
        showCards();
        logRound(targetPage == 0 ? 0 : before, failed ? "failed:" + roundError : null);
        if (targetPage == 0) binding.recycler.scrollToPosition(0);
        String message = items.isEmpty() ? "暂无符合条件的片单" : "";
        if (failed) message = items.isEmpty() ? message + "，部分片单加载失败" : "部分片单加载失败";
        scanBudget.accept(before, items.size(), more);
        outcome(isHome() && !failed ? "" : message,
                () -> requestProvider(specs, batches, targetPage, 0, token), () -> load(page + 1));
        // Fill short viewports and keep auto-pagination usable after layout finishes.
        int nextToken = generation;
        if (more && !failed && !scanBudget.paused()) binding.recycler.post(() -> {
            if (busy || nextToken != generation || !activeScreen) return;
            if (items.isEmpty()) load(page + 1);
            else loadNearEnd();
        });
    }

    /** Draws the cards. Whether there are any decides where Down leads and whether the hint has something to speak of. */
    private void showCards() {
        render.accept(new ArrayList<>(items));
        updateDownFocus();
        offerHint();
    }

    /**
     * The user is in the cards: 电影筛选 / 电视筛选 reorder them as sources answer only until then. Only what the user does
     * counts, moving into the cards, scrolling them, 继续查找: closing the panel and pages the app fetches by itself also
     * fixed the order, and the films of slower sources then came last whatever the sort said (2026-12-23).
     */
    private void settleCards() {
        if (isSourceFilter() && sourceRunner != null && !items.isEmpty()) sourceRunner.settle();
    }

    private void beginRound(String kind) {
        roundStart = SystemClock.elapsedRealtime();
        roundFirst = -1;
        roundTab = names[active];
        roundKind = kind;
    }

    /** One line per load round: which tab, how long, how many cards; never titles or URLs. */
    private void logRound(int before, String failure) {
        int added = Math.max(0, items.size() - before);
        writeRound(failure != null ? failure : items.isEmpty() ? "empty" : "ok", added);
    }

    private void writeRound(String outcome, int added) {
        if (roundTab == null) return;
        DiagnosticLog.write(activity, "category_load", "tab=" + roundTab + " kind=" + roundKind + " ms=" + (SystemClock.elapsedRealtime() - roundStart)
                + " first=" + roundFirst + " items=" + items.size() + " added=" + added + " outcome=" + outcome);
        roundTab = null;
    }

    // History has no tab, so focus parks on 主页 without opening it: opening 历史 hides the shortcut that
    // had focus, and the parked focus then opened 主页 250ms later (user 2026-10-31: history flashed and
    // went back to Home).
    private boolean parkingFocus;

    public void focusCurrentTab() {
        View target = isHistory() ? tabs.get(0) : tabs.get(active);
        if (target == null) return;
        parkingFocus = true;
        try { target.requestFocus(); } finally { parkingFocus = false; }
    }

    /**
     * The cards were scrolled down: the user is looking at them (touch scrolling moves no focus). Said at once: a batch
     * already on its way to the screen would otherwise still have been laid out anew. What may change the list,
     * loadNearEnd, has to wait until the scroll is over with.
     */
    public void cardsScrolled() {
        settleCards();
        Notify.withdraw();
    }

    public void loadNearEnd() {
        if (!activeScreen || busy || scanBudget.paused() || (failed && !isSourceFilter()) || pendingRefresh || !more || isHistory() || items.isEmpty()
                || panelOpen()) return;
        var layout = (androidx.recyclerview.widget.GridLayoutManager) binding.recycler.getLayoutManager();
        if (layout != null && layout.findLastVisibleItemPosition() >= layout.getItemCount() - 10) load(page + 1);
    }

    public void cancel() {
        // A round left unfinished (tab switched, screen left) is what "keeps spinning" looks like.
        if (busy) writeRound("cancelled", 0);
        generation++;
        cancelAutoRetry();
        App.removeCallbacks(recallLate);
        recall.stop();
        onReturn = null;
        statusAction = null;
        continueAction = null;
        if (aiDramaRunner != null) aiDramaRunner.cancel();
        aiDramaRunner = null;
        if (sourceRunner != null) sourceRunner.cancel();
        sourceRunner = null;
        for (Call call : requests) call.cancel();
        requests.clear();
        busy = false;
    }

    private void scheduleAutoRetry(int token, int attempt, Runnable operation) {
        if (autoRetry != null || attempt >= MAX_AUTO_RETRIES || token != generation || activity.isDestroyed() || activity.isFinishing()) return;
        long delay = AUTO_RETRY_DELAY_MS * (attempt + 1L);
        final Runnable[] holder = new Runnable[1];
        holder[0] = () -> {
            if (autoRetry != holder[0] || token != generation || activity.isDestroyed() || activity.isFinishing()) return;
            if (!activeScreen) return;
            // Healthy source paging may finish during backoff. Never invalidate an
            // in-flight round just to retry a different source.
            if (busy) { App.post(holder[0], 200); return; }
            autoRetry = null;
            operation.run();
        };
        autoRetry = holder[0];
        if (activeScreen) App.post(holder[0], delay);
    }

    public void setActive(boolean value) {
        activeScreen = value;
        if (!value) {
            Notify.withdraw();
            binding.topHeader.finishAnimation();
            binding.shortcutHeader.finishAnimation();
            endHeaderSlide();
        }
        if (autoRetry != null) {
            App.removeCallbacks(autoRetry);
            if (value) App.post(autoRetry, AUTO_RETRY_DELAY_MS);
        }
        if (value && onReturn != null) {
            Runnable next = onReturn;
            onReturn = null;
            next.run();
        }
        recallLate();
    }

    private void cancelAutoRetry() {
        if (autoRetry != null) {
            App.removeCallbacks(autoRetry);
            autoRetry = null;
        }
    }
}
