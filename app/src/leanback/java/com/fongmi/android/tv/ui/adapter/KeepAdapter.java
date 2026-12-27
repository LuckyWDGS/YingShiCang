package com.fongmi.android.tv.ui.adapter;

import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;

import androidx.annotation.NonNull;
import androidx.recyclerview.widget.RecyclerView;

import com.fongmi.android.tv.Product;
import com.fongmi.android.tv.bean.Keep;
import com.fongmi.android.tv.databinding.AdapterVodBinding;
import com.fongmi.android.tv.follow.FollowChecker;
import com.fongmi.android.tv.follow.SeasonList;
import com.fongmi.android.tv.utils.ImgUtil;
import com.fongmi.android.tv.utils.ResUtil;

public class KeepAdapter extends BaseDiffAdapter<Keep, KeepAdapter.ViewHolder> {

    private final OnClickListener listener;
    private int width, height;
    private boolean delete;
    // What the cards were last drawn with (有更新, 新出第2季, 第12集 · 20:19).
    private final java.util.Map<String, String> updatedShown = new java.util.HashMap<>();
    // The history: a favorite says that there is another season only when none after it was watched.
    private java.util.Set<SeasonList.Title> watched = java.util.Set.of();
    // Where each was left, by its key (KeepShelf).
    private java.util.Map<String, String> progress = java.util.Map.of();

    public KeepAdapter(OnClickListener listener) {
        this.listener = listener;
        setLayoutSize();
    }

    public interface OnClickListener {

        void onItemClick(Keep item);

        void onItemDelete(Keep item);

        boolean onLongClick();
    }

    private void setLayoutSize() {
        int space = ResUtil.dp2px(48) + ResUtil.dp2px(16 * (Product.getColumn() - 1));
        int base = ResUtil.getScreenWidth() - space;
        width = base / Product.getColumn();
        height = (int) (width / 0.75f);
    }

    public boolean isDelete() {
        return delete;
    }

    public void setDelete(boolean delete) {
        this.delete = delete;
        notifyItemRangeChanged(0, getItemCount());
    }

    /**
     * Neither a mark nor the episode is part of a favorite's row, so the list comparison leaves a card whose row did not
     * change as it was drawn (the title opened from this page kept its mark until the page was opened
     * again). Rebinds the cards that say something else than they were last drawn with.
     */
    public void redrawUpdated() {
        for (int i = 0; i < getItemCount(); i++) {
            Keep item = getItem(i);
            if (!said(item).equals(updatedShown.getOrDefault(item.getKey(), ""))) notifyItemChanged(i);
        }
    }

    public void setWatched(java.util.Set<SeasonList.Title> watched) {
        this.watched = watched;
    }

    public void setProgress(java.util.Map<String, String> progress) {
        this.progress = progress;
    }

    public boolean isNews(Keep item) {
        return FollowChecker.news(item.getKey(), watched);
    }

    private String said(Keep item) {
        return getMark(item, "") + "\n" + progress.getOrDefault(item.getKey(), "");
    }

    private String getMark(Keep item, String source) {
        return FollowChecker.mark(item.getKey(), watched, source);
    }

    private void setClickListener(View root, Keep item) {
        root.setOnLongClickListener(view -> listener.onLongClick());
        root.setOnClickListener(view -> {
            if (isDelete()) listener.onItemDelete(item);
            else listener.onItemClick(item);
        });
    }

    @NonNull
    @Override
    public ViewHolder onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
        ViewHolder holder = new ViewHolder(AdapterVodBinding.inflate(LayoutInflater.from(parent.getContext()), parent, false));
        holder.binding.getRoot().getLayoutParams().width = width;
        holder.binding.image.getLayoutParams().height = height;
        // A long episode's name scrolls while its card has the remote, as on the history's cards.
        holder.binding.remark.setMaxWidth(width);
        holder.binding.remark.setEllipsize(android.text.TextUtils.TruncateAt.MARQUEE);
        holder.binding.remark.setMarqueeRepeatLimit(-1);
        return holder;
    }

    @Override
    public void onBindViewHolder(@NonNull ViewHolder holder, int position) {
        Keep item = getItem(position);
        setClickListener(holder.itemView, item);
        holder.binding.name.setText(item.getVodName());
        String episode = progress.getOrDefault(item.getKey(), "");
        holder.binding.remark.setText(episode);
        holder.binding.remark.setVisibility(delete || episode.isEmpty() ? View.GONE : View.VISIBLE);
        holder.binding.remark.setSelected(holder.itemView.hasFocus());
        holder.binding.site.setVisibility(View.VISIBLE);
        updatedShown.put(item.getKey(), said(item));
        holder.binding.site.setText(getMark(item, item.getSiteName()));
        holder.binding.delete.setVisibility(!delete ? View.GONE : View.VISIBLE);
        ImgUtil.load(item.getVodName(), item.getVodPic(), holder.binding.image);
    }

    public class ViewHolder extends RecyclerView.ViewHolder {

        private final AdapterVodBinding binding;

        public ViewHolder(@NonNull AdapterVodBinding binding) {
            super(binding.getRoot());
            this.binding = binding;
            setFocusListener();
        }

        private void setFocusListener() {
            itemView.setOnFocusChangeListener((v, hasFocus) -> {
                if (hasFocus) {
                    v.animate().scaleX(1.1f).scaleY(1.1f).setDuration(150).start();
                    v.setTranslationZ(10f);
                    v.setSelected(true);
                } else {
                    v.animate().scaleX(1f).scaleY(1f).setDuration(150).start();
                    v.setTranslationZ(0f);
                    v.setSelected(false);
                }
            });
        }
    }
}
