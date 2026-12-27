package com.fongmi.android.tv.ui.fragment;

import android.os.Bundle;
import android.view.LayoutInflater;
import android.view.ViewGroup;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.fragment.app.FragmentTransaction;
import androidx.viewbinding.ViewBinding;

import com.fongmi.android.tv.R;
import com.fongmi.android.tv.bean.Class;
import com.fongmi.android.tv.bean.Filter;
import com.fongmi.android.tv.databinding.FragmentFolderBinding;
import com.fongmi.android.tv.ui.activity.VodActivity;
import com.fongmi.android.tv.ui.base.BaseFragment;
import com.fongmi.android.tv.ui.source.SourcePage;

import java.util.HashMap;
import java.util.List;
import java.util.Optional;

public class FolderFragment extends BaseFragment {

    private FragmentFolderBinding mBinding;
    private Class mType;

    /** With {@code home} the list is the source's first cards, which come with its tabs, instead of a category. */
    public static FolderFragment newInstance(String key, Class type, boolean home) {
        Bundle args = new Bundle();
        args.putString("key", key);
        args.putBoolean("home", home);
        args.putParcelable("type", type);
        FolderFragment fragment = new FolderFragment();
        fragment.setArguments(args);
        return fragment;
    }

    private String getKey() {
        return getArguments().getString("key");
    }

    public Class getType() {
        return getArguments().getParcelable("type");
    }

    private boolean isHome() {
        return getArguments().getBoolean("home");
    }

    private TypeFragment getChild() {
        return (TypeFragment) getChildFragmentManager().findFragmentById(R.id.container);
    }

    private VodActivity getParent() {
        return (VodActivity) getActivity();
    }

    @Override
    protected ViewBinding getBinding(@NonNull LayoutInflater inflater, @Nullable ViewGroup container) {
        return mBinding = FragmentFolderBinding.inflate(inflater, container, false);
    }

    @Override
    protected void initView() {
        mType = getType();
        getChildFragmentManager().beginTransaction().replace(R.id.container, TypeFragment.newInstance(getKey(), mType.getTypeId(), mType.getStyle(), getExtend(), mType.isFolder(), isHome() ? TypeFragment.HOME : TypeFragment.CATEGORY)).commitAllowingStateLoss();
    }

    private HashMap<String, String> getExtend() {
        HashMap<String, String> extend = new HashMap<>();
        for (Filter filter : SourcePage.filters(mType)) if (filter.getInit() != null) extend.put(filter.getKey(), filter.getInit());
        return extend;
    }

    public void openFolder(String typeId, HashMap<String, String> extend) {
        TypeFragment next = TypeFragment.newInstance(getKey(), typeId, mType.getStyle(), extend, mType.isFolder(), TypeFragment.FOLDER);
        FragmentTransaction ft = getChildFragmentManager().beginTransaction();
        Optional.ofNullable(getParent()).ifPresent(VodActivity::closeFilter);
        Optional.ofNullable(getChild()).ifPresent(ft::hide);
        ft.add(R.id.container, next);
        ft.addToBackStack(null);
        ft.commit();
    }

    /** Whether the list in front has filters to show; not while it is still being made. */
    public boolean hasFilter() {
        return Optional.ofNullable(getChild()).map(TypeFragment::hasFilter).orElse(false);
    }

    public void toggleFilter(boolean visible) {
        Optional.ofNullable(getChild()).ifPresent(f -> f.toggleFilter(visible));
    }

    public void onRefresh() {
        Optional.ofNullable(getChild()).ifPresent(TypeFragment::onRefresh);
    }

    /** The list in front and those below the folders opened from it. */
    private List<TypeFragment> getLists() {
        return getChildFragmentManager().getFragments().stream().filter(TypeFragment.class::isInstance).map(TypeFragment.class::cast).toList();
    }

    /** The source's first cards as VodActivity has them now. */
    public void showHomeCards() {
        getLists().forEach(TypeFragment::showHomeCards);
    }

    /** The category's filters as VodActivity has them now. */
    public void updateFilters() {
        getLists().forEach(TypeFragment::updateFilters);
        if (mType != null && mType.getFilter() && !hasFilter()) mType.setFilter(false);
    }

    public void suspend() {
        getLists().forEach(TypeFragment::suspend);
    }

    public void resume() {
        getLists().forEach(TypeFragment::resume);
    }

    public boolean moveToTop() {
        return isAdded() && Optional.ofNullable(getChild()).map(TypeFragment::moveToTop).orElse(false);
    }

    public boolean canBack() {
        return isAdded() && getChildFragmentManager().getBackStackEntryCount() > 0;
    }

    public void goBack() {
        getChildFragmentManager().popBackStack();
    }

    @Override
    public void setUserVisibleHint(boolean isVisibleToUser) {
        super.setUserVisibleHint(isVisibleToUser);
        if (mBinding != null && !isVisibleToUser) Optional.ofNullable(getChild()).ifPresent(f -> f.setUserVisibleHint(false));
    }
}
