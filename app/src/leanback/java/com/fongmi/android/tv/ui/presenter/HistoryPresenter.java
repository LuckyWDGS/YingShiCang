package com.fongmi.android.tv.ui.presenter;

import android.text.TextUtils;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;

import androidx.annotation.NonNull;
import androidx.leanback.widget.Presenter;

import com.bumptech.glide.Glide;
import com.fongmi.android.tv.bean.History;
import com.fongmi.android.tv.databinding.AdapterVodBinding;
import com.fongmi.android.tv.follow.FollowChecker;
import com.fongmi.android.tv.follow.SeasonList;
import com.fongmi.android.tv.utils.ImgUtil;
import com.fongmi.android.tv.utils.ResUtil;
import com.fongmi.android.tv.utils.PosterLabel;
import com.fongmi.android.tv.api.config.VodConfig;

import java.util.Set;

public class HistoryPresenter extends Presenter {

    private final OnClickListener listener;
    private int width, height;
    private boolean delete;
    // All titles of the history: a card says that there is another season only when none after it was watched.
    private Set<SeasonList.Title> watched = Set.of();

    public HistoryPresenter(OnClickListener listener) {
        this.listener = listener;
        setLayoutSize();
    }

    public interface OnClickListener {

        void onItemClick(History item);

        void onItemDelete(History item);

        boolean onLongClick();
    }

    // Home's five columns: 32dp at each side and 12dp between cards.
    private void setLayoutSize() {
        width = (ResUtil.getScreenWidth() - ResUtil.dp2px(64) - ResUtil.dp2px(12) * 4) / 5;
        height = (int) (width / 0.75f);
    }

    public boolean isDelete() {
        return delete;
    }

    public void setDelete(boolean delete) {
        this.delete = delete;
    }

    public void setWatched(Set<SeasonList.Title> watched) {
        this.watched = watched;
    }

    /** 有更新, 新出第2季, 已有第2季 or nothing. */
    public String getMark(History item) {
        return FollowChecker.mark(item.getKey(), watched, "");
    }

    private void setClickListener(View root, History item) {
        root.setOnLongClickListener(view -> listener.onLongClick());
        root.setOnClickListener(view -> {
            if (isDelete()) listener.onItemDelete(item);
            else listener.onItemClick(item);
        });
    }

    @NonNull
    @Override
    public Presenter.ViewHolder onCreateViewHolder(@NonNull ViewGroup parent) {
        ViewHolder holder = new ViewHolder(AdapterVodBinding.inflate(LayoutInflater.from(parent.getContext()), parent, false));
        holder.binding.getRoot().getLayoutParams().width = width;
        holder.binding.image.getLayoutParams().height = height;
        holder.binding.remark.setMaxWidth(width);
        holder.binding.remark.setEllipsize(TextUtils.TruncateAt.MARQUEE);
        holder.binding.remark.setMarqueeRepeatLimit(-1);
        // Long episode names scroll while the card is focused; leanback chains its own focus listener after this one.
        holder.binding.getRoot().setOnFocusChangeListener((view, focused) -> holder.binding.remark.setSelected(focused));
        return holder;
    }

    @Override
    public void onBindViewHolder(@NonNull Presenter.ViewHolder viewHolder, Object object) {
        History item = (History) object;
        boolean same = item.getVodName().equals(item.getVodRemarks());
        ViewHolder holder = (ViewHolder) viewHolder;
        setClickListener(holder.view, item);
        holder.binding.name.setText(item.getVodName());
        String source = PosterLabel.source(item.getCid() == VodConfig.getCid() ? item.getSiteName() : "", item.getSiteKey());
        source = FollowChecker.mark(item.getKey(), watched, source);
        String episode = same ? "" : PosterLabel.history(item.getVodRemarks());
        String watched = PosterLabel.watched(item.getPosition(), item.getDuration());
        if (!watched.isEmpty()) episode = episode.isEmpty() ? watched : episode + " · " + watched;
        holder.binding.site.setText(source);
        holder.binding.site.setMaxWidth(width);
        holder.binding.remark.setText(episode);
        holder.binding.site.setVisibility(source.isEmpty() ? View.GONE : View.VISIBLE);
        holder.binding.delete.setVisibility(!delete ? View.GONE : View.VISIBLE);
        holder.binding.remark.setVisibility(delete || episode.isEmpty() ? View.GONE : View.VISIBLE);
        holder.binding.remark.setSelected(holder.view.hasFocus());
        setProgress(holder, delete ? 0 : item.getPosition(), item.getDuration());
        holder.view.setContentDescription(item.getVodName() + (episode.isEmpty() ? "" : "，" + episode) + (source.isEmpty() ? "" : "，" + source));
        ImgUtil.load(item.getVodName(), item.getVodPic(), holder.binding.image);
    }

    /** A thin watched line along the poster's bottom edge; the episode badge sits just above it. */
    private void setProgress(ViewHolder holder, long position, long duration) {
        boolean show = duration > 0 && position > 0;
        holder.binding.progressTrack.setVisibility(show ? View.VISIBLE : View.GONE);
        holder.binding.progress.setVisibility(show ? View.VISIBLE : View.GONE);
        ((ViewGroup.MarginLayoutParams) holder.binding.remark.getLayoutParams()).bottomMargin = show ? ResUtil.dp2px(3) : 0;
        if (!show) return;
        holder.binding.progress.getLayoutParams().width = (int) (width * Math.min(1f, position / (float) duration));
        holder.binding.progress.requestLayout();
    }

    @Override
    public void onUnbindViewHolder(@NonNull Presenter.ViewHolder viewHolder) {
        ViewHolder holder = (ViewHolder) viewHolder;
        Glide.with(holder.binding.image).clear(holder.binding.image);
    }

    public static class ViewHolder extends Presenter.ViewHolder {

        private final AdapterVodBinding binding;

        public ViewHolder(@NonNull AdapterVodBinding binding) {
            super(binding.getRoot());
            this.binding = binding;
        }
    }
}
