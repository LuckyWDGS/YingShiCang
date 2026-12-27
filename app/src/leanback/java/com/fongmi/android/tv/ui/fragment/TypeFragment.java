package com.fongmi.android.tv.ui.fragment;

import android.annotation.SuppressLint;
import android.os.Bundle;
import android.view.Gravity;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.leanback.widget.ArrayObjectAdapter;
import androidx.leanback.widget.FocusHighlight;
import androidx.leanback.widget.HorizontalGridView;
import androidx.leanback.widget.ItemBridgeAdapter;
import androidx.leanback.widget.ListRow;
import androidx.lifecycle.ViewModelProvider;
import androidx.viewbinding.ViewBinding;

import com.fongmi.android.tv.Product;
import com.fongmi.android.tv.R;
import com.fongmi.android.tv.bean.Filter;
import com.fongmi.android.tv.bean.Result;
import com.fongmi.android.tv.bean.Site;
import com.fongmi.android.tv.bean.Style;
import com.fongmi.android.tv.bean.Value;
import com.fongmi.android.tv.bean.Vod;
import com.fongmi.android.tv.databinding.FragmentTypeBinding;
import com.fongmi.android.tv.model.SiteViewModel;
import com.fongmi.android.tv.ui.activity.CollectActivity;
import com.fongmi.android.tv.ui.activity.VideoActivity;
import com.fongmi.android.tv.ui.activity.VodActivity;
import com.fongmi.android.tv.ui.base.BaseFragment;
import com.fongmi.android.tv.ui.custom.CustomRowPresenter;
import com.fongmi.android.tv.ui.custom.CustomScroller;
import com.fongmi.android.tv.ui.custom.CustomSelector;
import com.fongmi.android.tv.ui.presenter.FilterPresenter;
import com.fongmi.android.tv.ui.presenter.VodPresenter;
import com.fongmi.android.tv.ui.source.SourcePage;
import com.fongmi.android.tv.utils.Notify;
import com.fongmi.android.tv.utils.NoticeFilter;
import com.fongmi.android.tv.utils.ResUtil;
import com.google.common.collect.Lists;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Objects;

/** One list of a source's page: a category, a folder opened from a card, or the source's first cards (首页). */
public class TypeFragment extends BaseFragment implements CustomScroller.Callback, VodPresenter.OnClickListener {

    static final int CATEGORY = 0;
    static final int FOLDER = 1;
    static final int HOME = 2;

    private HashMap<String, String> mExtends;
    private FragmentTypeBinding mBinding;
    private ArrayObjectAdapter mAdapter;
    private ArrayObjectAdapter mLast;
    private CustomScroller mScroller;
    private SiteViewModel mViewModel;
    private List<Filter> mFilters;
    // The page asked for, until its answer is here.
    private String mAsked;
    // What a refresh has taken away.
    private Cards mTaken;
    // What is said where cards would be; null while there are some.
    private String mStatus;
    // The remote was on a card, which is gone: it goes to the ones that come instead.
    private boolean mFocusCards;
    private boolean headerVisible;
    private boolean filterVisible;

    private record Cards(List<Object> rows, ArrayObjectAdapter last, CustomScroller.Place place) {
    }

    public static TypeFragment newInstance(String key, String typeId, Style style, HashMap<String, String> extend, boolean folder, int kind) {
        Bundle args = new Bundle();
        args.putInt("kind", kind);
        args.putString("key", key);
        args.putString("typeId", typeId);
        args.putBoolean("folder", folder);
        args.putParcelable("style", style);
        args.putSerializable("extend", extend);
        TypeFragment fragment = new TypeFragment();
        fragment.setArguments(args);
        return fragment;
    }

    private String getKey() {
        return getArguments().getString("key");
    }

    private String getTypeId() {
        return getArguments().getString("typeId");
    }

    private boolean isFolder() {
        return getArguments().getBoolean("folder");
    }

    private boolean isKind(int kind) {
        return getArguments().getInt("kind") == kind;
    }

    private Style getStyle() {
        return isFolder() ? Style.list() : getSite().getStyle(getArguments().getParcelable("style"));
    }

    private HashMap<String, String> getExtend() {
        return (HashMap<String, String>) getArguments().getSerializable("extend");
    }

    private List<Filter> getFilter() {
        return isKind(HOME) ? List.of() : getPage().getFilters(getTypeId()).stream().map(Filter::copy).toList();
    }

    private VodActivity getPage() {
        return (VodActivity) requireActivity();
    }

    private Site getSite() {
        return getPage().getSite();
    }

    private FolderFragment getParent() {
        return ((FolderFragment) getParentFragment());
    }

    @Override
    protected ViewBinding getBinding(@NonNull LayoutInflater inflater, @Nullable ViewGroup container) {
        return mBinding = FragmentTypeBinding.inflate(inflater, container, false);
    }

    @Override
    protected void initView() {
        mScroller = new CustomScroller(this);
        mExtends = new HashMap<>(getExtend());
        mFilters = getFilter();
        mFocusCards = isKind(FOLDER);
        setRecyclerView();
        setViewModel();
        setFilters();
        if (isKind(HOME)) showHomeCards();
        else getVideo();
    }

    @Override
    protected void initEvent() {
        mBinding.swipeLayout.setOnRefreshListener(() -> {
            // The line in the list says that it loads; the ring of the pull goes with the finger.
            mBinding.swipeLayout.setRefreshing(false);
            onRefresh();
        });
        mBinding.recycler.addOnScrollListener(mScroller);
    }

    @SuppressLint("RestrictedApi")
    private void setRecyclerView() {
        CustomSelector selector = new CustomSelector();
        selector.addPresenter(Vod.class, new VodPresenter(this, Style.list()));
        selector.addPresenter(ListRow.class, new CustomRowPresenter(16), VodPresenter.class);
        selector.addPresenter(ListRow.class, new CustomRowPresenter(8, FocusHighlight.ZOOM_FACTOR_NONE, HorizontalGridView.FOCUS_SCROLL_ALIGNED), FilterPresenter.class);
        mBinding.recycler.setAdapter(new ItemBridgeAdapter(mAdapter = new ArrayObjectAdapter(selector)));
        mBinding.recycler.setHeader(getActivity(), R.id.recycler);
        mBinding.recycler.setVerticalSpacing(ResUtil.dp2px(16));
    }

    private void setViewModel() {
        mViewModel = new ViewModelProvider(this).get(SiteViewModel.class);
        mViewModel.getResult().observe(getViewLifecycleOwner(), this::setAdapter);
        mViewModel.getAction().observe(getViewLifecycleOwner(), result -> Notify.show(result.getMsg()));
    }

    private void setFilters() {
        for (Filter filter : mFilters) {
            if (mExtends.containsKey(filter.getKey())) {
                filter.setSelected(mExtends.get(filter.getKey()));
            }
        }
    }

    private void setClick(ArrayObjectAdapter adapter, String key, Value item) {
        for (int i = 0; i < adapter.size(); i++) ((Value) adapter.get(i)).setSelected(item);
        adapter.notifyArrayItemRangeChanged(0, adapter.size());
        if (item.isSelected()) mExtends.put(key, item.getV());
        else mExtends.remove(key);
        mTaken = null;
        getVideo();
    }

    private void getVideo() {
        clearVideo();
        mScroller.reset();
        getVideo("1");
    }

    private void getVideo(String page) {
        mAsked = page;
        // Not while another configuration is being loaded: resume() asks, should this one stay.
        if (!getPage().isCurrent()) return;
        // A copy: the plugin reads it on another thread while the filters here can be changed again.
        mViewModel.categoryContent(getKey(), getTypeId(), page, true, new HashMap<>(mExtends));
    }

    /** What the list has at the source ends, as another configuration is being loaded. */
    void suspend() {
        if (mViewModel != null) mViewModel.cancelPage();
    }

    /** The configuration stayed after all: the list asks again for what it still waits for. */
    void resume() {
        if (mAsked != null && !mViewModel.isPageOpen()) getVideo(mAsked);
    }

    private void setAdapter(Result result) {
        if (!mViewModel.isCurrentPage(result)) return;
        mAsked = null;
        boolean first = mScroller.first();
        List<Vod> items = present(result.getList());
        mScroller.endLoading(result);
        if (first && items.isEmpty() && mTaken != null && (result == SiteViewModel.NO_ANSWER || result.hasMsg())) putBack(result);
        else if (first) setVideo(items, getEmptyText(result));
        else if (!items.isEmpty()) addVideo(items);
        mTaken = null;
        if (!items.isEmpty()) checkMore();
    }

    /** A refresh that failed: the cards from before are there again, and the reason is said, as on 首页 (VodActivity.keep). */
    private void putBack(Result result) {
        mAdapter.addAll(mAdapter.size(), mTaken.rows());
        mLast = mTaken.last();
        mScroller.setPlace(mTaken.place());
        setShown(null);
        Notify.show(hasReason(result) ? result.getMsg() : getString(R.string.source_list_no_answer));
    }

    /** The source's first cards as they came with its tabs; there is one page of them. */
    void showHomeCards() {
        if (mAdapter == null || !isKind(HOME)) return;
        clearVideo();
        setVideo(getPage().getHomeCards(), getString(R.string.source_list_empty));
    }

    private void setVideo(List<Vod> items, String empty) {
        if (!items.isEmpty()) addVideo(items);
        setShown(items.isEmpty() ? empty : null);
    }

    private void setShown(String status) {
        mStatus = status;
        setStatus();
        if (mFocusCards && mStatus == null && isShown() && !mBinding.recycler.hasFocus()) mBinding.recycler.requestFocus();
        mFocusCards = false;
    }

    private boolean isShown() {
        return !isHidden() && getParent().getUserVisibleHint();
    }

    // A list that ends in a comma has an empty place in it.
    private static List<Vod> present(List<Vod> items) {
        return items.stream().filter(Objects::nonNull).toList();
    }

    private String getEmptyText(Result result) {
        if (result == SiteViewModel.NO_ANSWER) return getString(R.string.source_list_no_answer);
        if (hasReason(result)) return result.getMsg();
        return getString(mExtends.isEmpty() ? R.string.source_list_empty : R.string.source_list_no_match);
    }

    private static boolean hasReason(Result result) {
        return result.hasMsg() && !NoticeFilter.unwanted(result.getMsg());
    }

    /**
     * The line in place of the cards, below the filters when they are open. Without those the list has nothing the remote
     * could rest on: it is out of the way, and the tabs are there to go back to.
     */
    private void setStatus() {
        boolean bare = mAdapter.size() == 0;
        if (bare && isShown()) mBinding.recycler.showHeader();
        mBinding.recycler.setVisibility(bare ? View.INVISIBLE : View.VISIBLE);
        FrameLayout.LayoutParams params = (FrameLayout.LayoutParams) mBinding.status.getLayoutParams();
        params.gravity = bare ? Gravity.CENTER : Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL;
        mBinding.status.setLayoutParams(params);
        mBinding.status.setText(mStatus);
        mBinding.status.setVisibility(mStatus == null ? View.GONE : View.VISIBLE);
    }

    private void addVideo(List<Vod> items) {
        Style style = items.get(0).getStyle(getStyle());
        if (style.isList()) mAdapter.addAll(mAdapter.size(), items);
        else addGrid(items, style);
    }

    private void checkMore() {
        if (mScroller.isDisable() || mAdapter.size() >= 5) return;
        mScroller.checkMore();
    }

    private boolean checkLastSize(List<Vod> items, Style style) {
        if (mLast == null || items.isEmpty()) return false;
        int size = Product.getColumn(style) - mLast.size();
        // Below nothing when this page's cards are wider than those of the one before.
        if (size <= 0) return false;
        size = Math.min(size, items.size());
        mLast.addAll(mLast.size(), items.subList(0, size));
        addGrid(items.subList(size, items.size()), style);
        return true;
    }

    private void addGrid(List<Vod> items, Style style) {
        if (checkLastSize(items, style)) return;
        List<ListRow> rows = new ArrayList<>();
        VodPresenter presenter = new VodPresenter(this, style);
        for (List<Vod> part : Lists.partition(items, Product.getColumn(style))) {
            mLast = new ArrayObjectAdapter(presenter);
            mLast.addAll(0, part);
            rows.add(new ListRow(mLast));
        }
        mAdapter.addAll(mAdapter.size(), rows);
    }

    private ListRow getRow(Filter filter) {
        FilterPresenter presenter = new FilterPresenter(filter.getKey());
        ArrayObjectAdapter adapter = new ArrayObjectAdapter(presenter);
        presenter.setOnClickListener((key, item) -> setClick(adapter, key, item));
        adapter.setItems(filter.getValue(), null);
        return new ListRow(adapter);
    }

    private void showFilter() {
        List<ListRow> rows = new ArrayList<>();
        for (Filter filter : mFilters) rows.add(getRow(filter));
        mBinding.recycler.postDelayed(() -> mBinding.recycler.scrollToPosition(0), 48);
        mAdapter.addAll(0, rows);
        mBinding.recycler.showHeader();
    }

    private void hideFilter() {
        // From among the rows that go, or the first cards below them, the remote comes to the top, where the tabs show.
        if (mBinding.recycler.getSelectedPosition() <= mFilters.size()) mBinding.recycler.showHeader();
        mAdapter.removeItems(0, mFilters.size());
    }

    boolean moveToTop() {
        return mBinding != null && mBinding.recycler.moveToTop();
    }

    public boolean hasFilter() {
        return mFilters != null && !mFilters.isEmpty();
    }

    public void toggleFilter(boolean visible) {
        if (!hasFilter() || filterVisible == visible) return;
        this.filterVisible = visible;
        if (visible) showFilter();
        else hideFilter();
        setStatus();
    }

    /**
     * The filters of a later answer in place of these, with the choices that can still be made. The cards stay, unless that
     * leaves the list with other choices than they came with.
     */
    void updateFilters() {
        if (mAdapter == null || isKind(HOME)) return;
        List<Filter> filters = getFilter();
        if (SourcePage.same(mFilters, filters)) return;
        HashMap<String, String> choices = SourcePage.choices(mExtends, mFilters, filters);
        boolean other = !choices.equals(mExtends), visible = filterVisible;
        toggleFilter(false);
        mFilters = filters;
        mExtends = choices;
        setFilters();
        toggleFilter(visible);
        if (!other) return;
        mTaken = null;
        getVideo();
    }

    private int getFilterSize() {
        return filterVisible ? mFilters.size() : 0;
    }

    /** Takes the cards away and says that others are on their way; the filters stay. */
    private void clearVideo() {
        mLast = null;
        boolean focused = mBinding.recycler.hasFocus();
        int filterSize = getFilterSize();
        if (mAdapter.size() > filterSize) mAdapter.removeItems(filterSize, mAdapter.size() - filterSize);
        // With filters open the remote stays among them, or goes to the tabs because the user takes it there.
        mFocusCards |= focused && mAdapter.size() == 0;
        mStatus = getString(R.string.source_list_loading);
        setStatus();
    }

    public void onRefresh() {
        if (mAdapter == null) return;
        if (isKind(HOME)) {
            clearVideo();
            getPage().refreshHome();
        } else {
            // Without cards the list is still waiting for a refresh, whose cards stay the ones to put back, or has had none.
            if (mStatus == null) mTaken = new Cards(new ArrayList<>(mAdapter.unmodifiableList().subList(getFilterSize(), mAdapter.size())), mLast, mScroller.getPlace());
            getVideo();
        }
    }

    @Override
    public void onItemClick(Vod item) {
        if (!getPage().canPress()) return;
        if (item.isAction()) {
            mViewModel.action(getKey(), item.getAction());
        } else if (item.isFolder()) {
            getParent().openFolder(item.getId(), mExtends);
            headerVisible = mBinding.recycler.isHeaderVisible();
        } else {
            if (getSite().isIndex()) CollectActivity.startForCard(requireActivity(), item.getName(), item.getYear(), false);
            else VideoActivity.start(requireActivity(), getKey(), item.getId(), item.getName(), item.getPic(), isFolder() ? item.getName() : null);
        }
    }

    @Override
    public boolean onLongClick(Vod item) {
        if (item.isAction() || item.isFolder()) return false;
        CollectActivity.startForCard(requireActivity(), item.getName(), item.getYear(), false);
        return true;
    }

    @Override
    public boolean onLoadMore(String page) {
        // Without cards the filters alone can be scrolled to their end: asking for more would take the place of the first page.
        if (isKind(HOME) || mStatus != null) return false;
        getVideo(page);
        return true;
    }

    @Override
    public void onHiddenChanged(boolean hidden) {
        super.onHiddenChanged(hidden);
        if (hidden) {
            mBinding.recycler.showHeader();
        } else {
            if (headerVisible) mBinding.recycler.showHeader();
            else mBinding.recycler.hideHeader();
            mBinding.recycler.requestFocus();
        }
    }

    @Override
    public void setUserVisibleHint(boolean isVisibleToUser) {
        super.setUserVisibleHint(isVisibleToUser);
        if (mBinding != null) mBinding.recycler.moveToTop();
    }
}
