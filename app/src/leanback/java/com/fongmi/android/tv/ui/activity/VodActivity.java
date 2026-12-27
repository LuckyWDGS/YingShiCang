package com.fongmi.android.tv.ui.activity;

import android.app.Activity;
import android.content.Intent;
import android.os.Bundle;
import android.text.TextUtils;
import android.os.SystemClock;
import android.view.KeyEvent;
import android.view.View;
import android.view.ViewGroup;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.fragment.app.Fragment;
import androidx.fragment.app.FragmentManager;
import androidx.fragment.app.FragmentStatePagerAdapter;
import androidx.fragment.app.FragmentTransaction;
import androidx.leanback.widget.OnChildViewHolderSelectedListener;
import androidx.lifecycle.ViewModelProvider;
import androidx.recyclerview.widget.RecyclerView;
import androidx.viewbinding.ViewBinding;
import androidx.viewpager.widget.ViewPager;

import com.fongmi.android.tv.App;
import com.fongmi.android.tv.R;
import com.fongmi.android.tv.api.SiteApi;
import com.fongmi.android.tv.api.config.VodConfig;
import com.fongmi.android.tv.api.loader.BaseLoader;
import com.fongmi.android.tv.api.loader.JarLoader;
import com.fongmi.android.tv.bean.Class;
import com.fongmi.android.tv.bean.Filter;
import com.fongmi.android.tv.bean.Result;
import com.fongmi.android.tv.bean.Site;
import com.fongmi.android.tv.bean.Vod;
import com.fongmi.android.tv.databinding.ActivityVodBinding;
import com.fongmi.android.tv.diagnostics.DiagnosticLog;
import com.fongmi.android.tv.event.ConfigEvent;
import com.fongmi.android.tv.event.RefreshEvent;
import com.fongmi.android.tv.model.SiteViewModel;
import com.fongmi.android.tv.source.SourceManager;
import com.fongmi.android.tv.ui.adapter.TypeAdapter;
import com.fongmi.android.tv.ui.base.BaseActivity;
import com.fongmi.android.tv.ui.fragment.FolderFragment;
import com.fongmi.android.tv.ui.source.SourcePage;
import com.fongmi.android.tv.ui.source.SourcePage.Outcome;
import com.fongmi.android.tv.utils.KeyUtil;
import com.fongmi.android.tv.utils.Notify;
import com.fongmi.android.tv.utils.NoticeFilter;
import com.fongmi.android.tv.utils.ResUtil;

import org.greenrobot.eventbus.Subscribe;
import org.greenrobot.eventbus.ThreadMode;

import java.util.Collections;
import java.util.List;
import java.util.Locale;

/**
 * A source's own page: its first cards, its categories with their folders, and what it has to set up (issue #103). Opened
 * from Home's source list with the source's key alone; it asks for the rest itself, also when Android brings it back.
 */
public class VodActivity extends BaseActivity implements TypeAdapter.OnClickListener {

    // VOD_LOADING comes before the load itself; after this one has begun, or none does.
    private static final long LOAD_BEGINS_MS = 2_000;

    private ActivityVodBinding mBinding;
    private SiteViewModel mViewModel;
    private TypeAdapter mAdapter;
    // What is on screen; null while there is nothing but a sentence.
    private SourcePage mPage;
    private View mOldView;
    // The source the page was made from (SourcePage.settled).
    private Site mSite = new Site();
    private long mStarted;
    // The configuration or the source is waited for.
    private boolean mAsked;

    public static void start(Activity activity, String key) {
        activity.startActivity(new Intent(activity, VodActivity.class).putExtra("key", key));
    }

    /** Only the categories in the result: what a link in a title's details or a folder among the search results names. */
    public static void start(Activity activity, String key, Result result) {
        if (result == null || result.getTypes().isEmpty()) return;
        Intent intent = new Intent(activity, VodActivity.class);
        intent.putExtra("key", key);
        intent.putExtra("result", result);
        intent.putExtra("config", VodConfig.getUrl());
        activity.startActivity(intent);
    }

    private String getKey() {
        return getIntent().getStringExtra("key");
    }

    /** Its categories are of one configuration: under another the page is that one's source's own. */
    private Result getResult() {
        return TextUtils.equals(getIntent().getStringExtra("config"), VodConfig.getUrl()) ? getIntent().getParcelableExtra("result") : null;
    }

    private Site findSite() {
        return VodConfig.get().getSite(getKey());
    }

    public Site getSite() {
        return mSite;
    }

    /** Whether the page's source can be asked: it is of the configuration in use, and no other is being loaded. */
    public boolean isCurrent() {
        return findSite() == mSite && VodConfig.get().isReady();
    }

    private Class getType() {
        int position = mBinding.pager.getCurrentItem();
        return position < mAdapter.getItemCount() ? mAdapter.get(position) : null;
    }

    private FolderFragment getFragment() {
        return mBinding.pager.getAdapter() instanceof PageAdapter adapter ? adapter.mCurrent : null;
    }

    private List<FolderFragment> getFolders() {
        return getSupportFragmentManager().getFragments().stream().filter(FolderFragment.class::isInstance).map(FolderFragment.class::cast).toList();
    }

    public List<Filter> getFilters(String typeId) {
        return mPage == null ? Collections.emptyList() : mPage.getFilters(typeId);
    }

    public List<Vod> getHomeCards() {
        return mPage == null ? Collections.emptyList() : mPage.getCards();
    }

    @Override
    protected ViewBinding getBinding() {
        return mBinding = ActivityVodBinding.inflate(getLayoutInflater());
    }

    /** Without the state saved: the lists it would bring back belong to an answer of the source's that is not there any more. */
    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(null);
    }

    @Override
    protected void onRestoreInstanceState(@NonNull Bundle savedInstanceState) {
        // The pager would look for those lists.
    }

    @Override
    protected void initView(Bundle savedInstanceState) {
        setRecyclerView();
        setViewModel();
        load();
    }

    @Override
    protected void initEvent() {
        mBinding.retry.setOnClickListener(view -> load());
        mBinding.pager.addOnPageChangeListener(new ViewPager.SimpleOnPageChangeListener() {
            @Override
            public void onPageSelected(int position) {
                mBinding.recycler.setSelectedPosition(position);
                mBinding.recycler.requestFocus();
            }
        });
        mBinding.recycler.addOnChildViewHolderSelectedListener(new OnChildViewHolderSelectedListener() {
            @Override
            public void onChildViewHolderSelected(@NonNull RecyclerView parent, @Nullable RecyclerView.ViewHolder child, int position, int subposition) {
                onChildSelected(child);
            }
        });
    }

    private void setRecyclerView() {
        // A ViewPager takes the remote itself when its list has nothing for it (loading, or empty): Down from the tabs then
        // went to where nothing shows it, and once the cards came Down did not reach them.
        mBinding.pager.setFocusable(false);
        mBinding.recycler.setHorizontalSpacing(ResUtil.dp2px(16));
        mBinding.recycler.setRowHeight(ViewGroup.LayoutParams.WRAP_CONTENT);
        mBinding.recycler.setAdapter(mAdapter = new TypeAdapter(this));
    }

    private void setViewModel() {
        mViewModel = new ViewModelProvider(this).get(SiteViewModel.class);
        mViewModel.getResult().observe(this, this::setResult);
    }

    /** From nothing: the configuration first, then the source. */
    private void load() {
        forget();
        // Begun again while it waited, it has waited since then (source_page's ms).
        if (!mAsked) mStarted = SystemClock.elapsedRealtime();
        mAsked = true;
        setStatus(getString(R.string.source_page_waiting), false);
        mViewModel.awaitConfig(() -> {
            if (isFinishing() || isDestroyed()) return;
            Site site = findSite();
            Outcome outcome = SourcePage.before(VodConfig.get().isReady(), !site.isEmpty());
            if (outcome != Outcome.OK) {
                showProblem(outcome, null);
                return;
            }
            mSite = site;
            if (getResult() != null) {
                mAsked = false;
                show(SourcePage.of(getResult()));
            } else {
                ask();
            }
        });
    }

    /** Nothing of a source is left, also of an answer that was not shown yet. */
    private void forget() {
        clear();
        mSite = new Site();
        mViewModel.cancelPage();
    }

    private void ask() {
        if (mPage == null) setStatus(getString(R.string.source_page_opening, mSite.getName()), false);
        mViewModel.homeContent(getKey());
    }

    /** 首页 again. The tabs come with the same answer: signing in or setting something up can change them. */
    public void refreshHome() {
        mAsked = true;
        mStarted = SystemClock.elapsedRealtime();
        if (isCurrent()) ask();
    }

    /**
     * Another configuration is being loaded: what this page has asked is void. The page itself stays, because this
     * configuration may (VodConfig.switchWithRollback).
     */
    private void suspend() {
        mViewModel.cancelPage();
        getFolders().forEach(FolderFragment::suspend);
        if (mPage == null && mAsked) setStatus(getString(R.string.source_page_waiting), false);
        App.post(mAwait, LOAD_BEGINS_MS);
    }

    /**
     * A load tells its end itself (onConfigEvent). Without one there is none to come: a Home that Android destroys behind
     * this page takes the configuration with it (EntryActivity.close). Then this has it loaded.
     */
    private final Runnable mAwait = () -> mViewModel.awaitConfig(this::settle);

    /** A load has ended, or has been waited for in vain. */
    private void settle() {
        if (isFinishing() || isDestroyed()) return;
        App.removeCallbacks(mAwait);
        switch (SourcePage.settled(!VodConfig.get().getSites().isEmpty(), SourceManager.busy(), mSite, findSite())) {
            case CHANGED -> load();
            case KEPT -> mViewModel.awaitConfig(this::resume);
            case SWITCHING -> {
                // The end of the switch says what becomes of the page.
            }
            case NO_CONFIG -> {
                // Not load(): that would have the configuration that has just failed loaded once more.
                forget();
                showProblem(Outcome.NO_CONFIG, null);
            }
        }
    }

    /** The configuration is the one before: what waited for an answer is asked again, the rest is as it was. */
    private void resume() {
        if (isFinishing() || isDestroyed() || !isCurrent()) return;
        if (mAsked && !mViewModel.isPageOpen()) ask();
        getFolders().forEach(FolderFragment::resume);
    }

    /** Whether a card can be pressed; if not, that is said. */
    public boolean canPress() {
        if (isCurrent()) return true;
        Notify.show(R.string.source_page_waiting);
        return false;
    }

    private void setResult(Result result) {
        if (!mViewModel.isCurrentPage(result)) return;
        Site site = getSite();
        SourcePage page = SourcePage.of(result, getString(R.string.source_page_home));
        boolean skipped = page.isEmpty() && BaseLoader.get().knownLethal(site.getKey(), site.getApi(), site.getExt(), site.getJar());
        Outcome outcome = page.outcome(result != SiteViewModel.NO_ANSWER, skipped, page.isEmpty() && site.knownMissing());
        log(outcome, page);
        if (outcome == Outcome.OK) show(page);
        else if (mPage == null) showProblem(outcome, result);
        else keep(result);
    }

    private void show(SourcePage page) {
        SourcePage refreshed = mPage == null ? null : mPage.refreshed(page);
        if (refreshed != null) {
            mPage = refreshed;
            showHomeCards();
            getFolders().forEach(FolderFragment::updateFilters);
            for (Class tab : refreshed.getRefiltered()) mAdapter.notifyItemChanged(mAdapter.indexOf(tab));
            return;
        }
        clear();
        mPage = page;
        mAdapter.addAll(page.getTabs());
        mBinding.pager.setAdapter(new PageAdapter(getSupportFragmentManager()));
        mBinding.pager.setVisibility(View.VISIBLE);
        mBinding.recycler.setVisibility(View.VISIBLE);
        mBinding.recycler.setSelectedPosition(0);
        mBinding.recycler.requestFocus();
        mBinding.status.setVisibility(View.GONE);
    }

    /** A refresh that brought nothing: what was there stays. */
    private void keep(Result result) {
        Notify.show(getMessage(result.hasMsg() ? Outcome.EMPTY : Outcome.NO_ANSWER, result));
        showHomeCards();
    }

    private void showHomeCards() {
        getFolders().forEach(FolderFragment::showHomeCards);
    }

    private void showProblem(Outcome outcome, Result result) {
        if (outcome == Outcome.NO_CONFIG || outcome == Outcome.NO_SITE) log(outcome, null);
        setStatus(getMessage(outcome, result), true);
        mBinding.retry.requestFocus();
    }

    private void setStatus(String text, boolean retry) {
        mBinding.statusText.setText(text);
        mBinding.retry.setVisibility(retry ? View.VISIBLE : View.GONE);
        mBinding.status.setVisibility(View.VISIBLE);
    }

    private String getMessage(Outcome outcome, Result result) {
        String name = getSite().getName();
        return switch (outcome) {
            case NO_CONFIG -> getString(R.string.source_page_no_config);
            case NO_SITE -> getString(R.string.source_page_no_site);
            case SKIPPED -> JarLoader.LETHAL_MESSAGE;
            case MISSING -> getString(R.string.source_page_missing, name);
            case NO_ANSWER -> getString(R.string.source_page_no_answer, name);
            // The source's own words say more than ours, when it has some.
            default -> result != null && result.hasMsg() && !NoticeFilter.unwanted(result.getMsg()) ? result.getMsg() : getString(R.string.source_page_empty, name);
        };
    }

    /** One line for each time a source is asked: counts and the plugin's class, no names. */
    private void log(Outcome outcome, SourcePage page) {
        if (!mAsked) return;
        mAsked = false;
        List<Vod> cards = page == null ? Collections.emptyList() : page.getCards();
        log(outcome.name().toLowerCase(Locale.ROOT) + " types=" + (page == null ? 0 : page.getTabs().size() - (cards.isEmpty() ? 0 : 1)) + " cards=" + cards.size()
                + " actions=" + cards.stream().filter(Vod::isAction).count() + " folders=" + cards.stream().filter(Vod::isFolder).count());
    }

    private void log(String outcome) {
        DiagnosticLog.write(this, "source_page", "api=" + SiteApi.apiLabel(getSite().getApi()) + " ms=" + (SystemClock.elapsedRealtime() - mStarted) + " outcome=" + outcome);
    }

    /** Takes the tabs and their lists away: PageAdapter keeps every list once made, and they do not go with it. */
    private void clear() {
        App.removeCallbacks(mRunnable);
        if (mOldView != null) mOldView.setSelected(false);
        mOldView = null;
        mPage = null;
        mBinding.pager.setAdapter(null);
        mBinding.pager.setVisibility(View.GONE);
        mBinding.recycler.setVisibility(View.GONE);
        mAdapter.addAll(Collections.emptyList());
        FragmentTransaction remove = getSupportFragmentManager().beginTransaction();
        getFolders().forEach(remove::remove);
        remove.commitNowAllowingStateLoss();
    }

    private void onChildSelected(@Nullable RecyclerView.ViewHolder child) {
        if (mOldView != null) mOldView.setSelected(false);
        if ((mOldView = child != null ? child.itemView : null) == null) return;
        mOldView.setSelected(true);
        App.post(mRunnable, 100);
    }

    private final Runnable mRunnable = new Runnable() {
        @Override
        public void run() {
            mBinding.pager.setCurrentItem(mBinding.recycler.getSelectedPosition());
        }
    };

    /** Goes to a tab whose list is not the one shown: the remote has only just moved to it, or it was touched. */
    private boolean open(Class item) {
        int position = mAdapter.indexOf(item);
        if (position < 0 || position == mBinding.pager.getCurrentItem()) return false;
        App.removeCallbacks(mRunnable);
        mBinding.pager.setCurrentItem(position);
        return true;
    }

    private boolean isFilterVisible() {
        Class item = getType();
        return item != null && item.getFilter();
    }

    /** Opens or closes the filters of the list shown; without any nothing opens, and Back has nothing to close. */
    private void updateFilter() {
        Class item = getType();
        FolderFragment fragment = getFragment();
        if (item == null || fragment == null || !item.getFilter() && !fragment.hasFilter()) return;
        item.setFilter(!item.getFilter());
        fragment.toggleFilter(item.getFilter());
        mAdapter.notifyItemRangeChanged(mAdapter.indexOf(item), 1);
    }

    /** MENU is for the tab the remote is on, also when it has only just got there and the list before still shows. */
    private void onMenu() {
        int position = mBinding.recycler.getSelectedPosition();
        if (position >= 0 && position < mAdapter.getItemCount()) open(mAdapter.get(position));
        updateFilter();
    }

    public void closeFilter() {
        if (isFilterVisible()) updateFilter();
    }

    @Subscribe(threadMode = ThreadMode.MAIN)
    public void onRefreshEvent(RefreshEvent event) {
        FolderFragment fragment = getFragment();
        if (event.getType() == RefreshEvent.Type.CATEGORY && fragment != null) fragment.onRefresh();
    }

    @Subscribe(threadMode = ThreadMode.MAIN)
    public void onConfigEvent(ConfigEvent event) {
        if (event.type() == ConfigEvent.Type.VOD_LOADING) suspend();
        // Posted: a switch that failed puts the configuration before back in a message of its own, which this can overtake.
        else if (event.isVod()) App.post(this::settle);
    }

    @Override
    public void onItemClick(Class item) {
        if (!open(item)) updateFilter();
    }

    @Override
    public void onRefresh(Class item) {
        if (!open(item) && getFragment() != null) getFragment().onRefresh();
    }

    @Override
    public boolean dispatchKeyEvent(KeyEvent event) {
        com.fongmi.android.tv.diagnostics.ExternalControl.key(this, event);
        if (KeyUtil.isMenuKey(event)) onMenu();
        return super.dispatchKeyEvent(event);
    }

    @Override
    protected void onBackInvoked() {
        FolderFragment fragment = getFragment();
        // First to the top, as the list does with the key itself; with Android 13's way back it never sees that key.
        if (fragment != null && fragment.moveToTop()) return;
        if (isFilterVisible()) updateFilter();
        else if (fragment != null && fragment.canBack()) fragment.goBack();
        else super.onBackInvoked();
    }

    @Override
    protected void onStart() {
        super.onStart();
        // The tab the remote was on when the page was left, if its list was still to come.
        if (mPage != null) App.post(mRunnable, 100);
    }

    @Override
    protected void onStop() {
        // No list can be made any more once the page's state is saved.
        App.removeCallbacks(mRunnable);
        super.onStop();
    }

    @Override
    protected void onDestroy() {
        App.removeCallbacks(mRunnable, mAwait);
        if (mAsked && isFinishing()) log("left");
        super.onDestroy();
    }

    class PageAdapter extends FragmentStatePagerAdapter {

        private FolderFragment mCurrent;

        public PageAdapter(@NonNull FragmentManager fm) {
            super(fm);
        }

        @NonNull
        @Override
        public Fragment getItem(int position) {
            Class type = mAdapter.get(position);
            return FolderFragment.newInstance(getKey(), type, mPage.isHome(type));
        }

        @Override
        public int getCount() {
            return mAdapter.getItemCount();
        }

        @Override
        public void setPrimaryItem(@NonNull ViewGroup container, int position, @NonNull Object object) {
            super.setPrimaryItem(container, position, object);
            mCurrent = (FolderFragment) object;
        }

        @Override
        public void destroyItem(@NonNull ViewGroup container, int position, @NonNull Object object) {
        }
    }
}
