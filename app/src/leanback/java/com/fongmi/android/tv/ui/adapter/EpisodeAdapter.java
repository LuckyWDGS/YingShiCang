package com.fongmi.android.tv.ui.adapter;

import android.graphics.Paint;
import android.text.TextUtils;
import android.view.LayoutInflater;
import android.view.ViewGroup;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.recyclerview.widget.RecyclerView;

import com.fongmi.android.tv.bean.Episode;
import com.fongmi.android.tv.databinding.AdapterEpisodeBinding;
import com.fongmi.android.tv.ui.custom.EpisodeGridView;
import com.fongmi.android.tv.ui.episode.DetailRows;
import com.fongmi.android.tv.ui.episode.EpisodeRanges;
import com.fongmi.android.tv.utils.ResUtil;

import java.util.ArrayList;
import java.util.List;

/**
 * The episodes of the open line. A long line is shown a range at a time (EpisodeRanges): the grid holds
 * the range on screen, while the playing episode and its neighbours are looked up in the whole line.
 */
public class EpisodeAdapter extends RecyclerView.Adapter<EpisodeAdapter.ViewHolder> {

    // Focus links touch only the first/last row, so they rebind partially.
    private static final Object PAYLOAD_FOCUS = new Object();

    private final OnClickListener mListener;
    // The whole line, in the order shown.
    private final List<Episode> mAll;
    // The range on screen: all of a short line.
    private final List<Episode> mItems;
    private final int maxWidth;
    private int columnCount = EpisodeGridView.DEFAULT_COLUMN_COUNT;
    private EpisodeRanges ranges = EpisodeRanges.of(0);
    private int range;
    private int nextFocusDown;
    private int nextFocusUp;
    private int selectedIndex = RecyclerView.NO_POSITION;

    public EpisodeAdapter(OnClickListener listener) {
        mListener = listener;
        mAll = new ArrayList<>();
        mItems = new ArrayList<>();
        maxWidth = ResUtil.getScreenWidth() - ResUtil.dp2px(48);
    }

    /** Shows the line, opened on the range of the playing episode. */
    public void addAll(List<Episode> items) {
        mAll.clear();
        mAll.addAll(items);
        ranges = EpisodeRanges.of(mAll.size());
        range = getPlayingRange();
        showItems();
    }

    public void clear() {
        mAll.clear();
        ranges = EpisodeRanges.of(0);
        range = 0;
        showItems();
    }

    private void showItems() {
        mItems.clear();
        mItems.addAll(mAll.subList(ranges.start(range), ranges.end(range)));
        selectedIndex = findSelected();
        notifyDataSetChanged();
    }

    public EpisodeRanges getRanges() {
        return ranges;
    }

    /** The range on screen. */
    public int getRange() {
        return range;
    }

    public int getPlayingRange() {
        return ranges.rangeOf(playingIndex());
    }

    /** Puts another range on screen; false when it is there already. */
    public boolean showRange(int next) {
        if (next < 0 || next >= Math.max(1, ranges.ranges()) || next == range) return false;
        range = next;
        showItems();
        return true;
    }

    /**
     * Fully rebinds the previously and newly playing cards after the shared Episode flags change.
     * A selection-only partial rebind left the playing card's label scrolled out of view (blank cell).
     */
    public void refreshSelection() {
        int current = findSelected();
        if (selectedIndex != current && selectedIndex != RecyclerView.NO_POSITION && selectedIndex < mItems.size()) notifyItemChanged(selectedIndex);
        if (current != RecyclerView.NO_POSITION) notifyItemChanged(current);
        selectedIndex = current;
    }

    /** Whether the card at this place is the one drawn as playing; after another episode was chosen, still the one before. */
    public boolean isDrawnPlaying(int place) {
        return place != RecyclerView.NO_POSITION && place == selectedIndex;
    }

    private int findSelected() {
        for (int i = 0; i < mItems.size(); i++) if (mItems.get(i).isSelected()) return i;
        return RecyclerView.NO_POSITION;
    }

    private int playingIndex() {
        for (int i = 0; i < mAll.size(); i++) if (mAll.get(i).isSelected()) return i;
        return RecyclerView.NO_POSITION;
    }

    /** The episode on the card at this place; null when there is no such card. */
    public Episode get(int place) {
        return place >= 0 && place < mItems.size() ? mItems.get(place) : null;
    }

    /** The range this episode is in; -1 when the line does not have it. */
    public int rangeOf(Episode item) {
        return DetailRows.range(mAll, item, ranges);
    }

    /** Where the remote goes that was on this episode's card, at this place, before the cards were put in anew. */
    public int placeOf(Episode item, int place) {
        return DetailRows.place(mItems, item, place);
    }

    /** The playing card's place in the range on screen; its first card when the episode plays in another range. */
    public int getPosition() {
        return Math.max(0, findSelected());
    }

    public Episode getActivated() {
        return mAll.isEmpty() ? new Episode() : mAll.get(Math.max(0, playingIndex()));
    }

    public Episode getNext() {
        return mAll.get(Math.min(mAll.size() - 1, Math.max(0, playingIndex()) + 1));
    }

    public Episode getPrev() {
        return mAll.get(Math.max(0, Math.max(0, playingIndex()) - 1));
    }

    public void setNextFocusDown(int nextFocusDown) {
        if (this.nextFocusDown == nextFocusDown) return;
        this.nextFocusDown = nextFocusDown;
        if (mItems.isEmpty()) return;
        int lastRow = (mItems.size() - 1) / columnCount * columnCount;
        notifyItemRangeChanged(lastRow, mItems.size() - lastRow, PAYLOAD_FOCUS);
    }

    public void setNextFocusUp(int nextFocusUp) {
        if (this.nextFocusUp == nextFocusUp) return;
        this.nextFocusUp = nextFocusUp;
        notifyItemRangeChanged(0, Math.min(columnCount, mItems.size()), PAYLOAD_FOCUS);
    }

    public void setColumnCount(int columnCount) {
        this.columnCount = Math.max(2, Math.min(EpisodeGridView.DEFAULT_COLUMN_COUNT, columnCount));
    }

    /**
     * Six, four or two columns: the most whose cards show every label whole (user 2026-11-29: a long label
     * in three columns was cut and had to be focused to be read, so those lists now get two). The widths are
     * measured, where the lengths in characters used before took a Chinese label for half its width.
     * A card shows the size line above the name, each on its own line, so the wider of the two counts.
     */
    public static int columnsFor(List<Episode> items, int gridWidth) {
        Paint name = new Paint(), size = new Paint();
        name.setTextSize(ResUtil.sp2px(16));
        size.setTextSize(ResUtil.sp2px(12));
        float widest = 0;
        for (Episode item : items) {
            if (item == null) continue;
            String desc = item.getDesc(), text = item.getName();
            if (desc.isEmpty() || text.isEmpty()) widest = Math.max(widest, name.measureText(desc.isEmpty() ? text : desc));
            else widest = Math.max(widest, Math.max(name.measureText(text), size.measureText(desc)));
        }
        // 2dp to spare: the card's own text may lay out a pixel wider than the measure here.
        return EpisodeRanges.columns((int) Math.ceil(widest) + ResUtil.dp2px(2), gridWidth, ResUtil.dp2px(EpisodeGridView.GAP), ResUtil.dp2px(24));
    }

    @Override
    public int getItemCount() {
        return mItems.size();
    }

    @NonNull
    @Override
    public ViewHolder onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
        return new ViewHolder(AdapterEpisodeBinding.inflate(LayoutInflater.from(parent.getContext()), parent, false));
    }

    @Override
    public void onBindViewHolder(@NonNull ViewHolder holder, int position) {
        holder.stopMarquee();
        Episode item = mItems.get(position);
        String desc = item.getDesc();
        String name = item.getName();
        if (desc.isEmpty()) {
            holder.binding.size.setVisibility(android.view.View.GONE);
            holder.binding.name.setText(name);
        } else if (name.isEmpty()) {
            holder.binding.size.setVisibility(android.view.View.GONE);
            holder.binding.name.setText(desc);
        } else {
            holder.binding.size.setVisibility(android.view.View.VISIBLE);
            holder.binding.size.setText(desc);
            holder.binding.name.setText(name);
        }
        // setMaxWidth relays the card out even when unchanged; binds run for every row a fast scroll reveals.
        if (holder.binding.name.getMaxWidth() != maxWidth) holder.binding.name.setMaxWidth(maxWidth);
        bindFocus(holder, position);
        holder.binding.getRoot().setOnClickListener(v -> mListener.onItemClick(item));
        bindSelection(holder, item);
    }

    @Override
    public void onBindViewHolder(@NonNull ViewHolder holder, int position, @NonNull List<Object> payloads) {
        if (payloads.isEmpty()) {
            onBindViewHolder(holder, position);
            return;
        }
        for (Object payload : payloads) {
            if (payload == PAYLOAD_FOCUS) bindFocus(holder, position);
        }
    }

    private void bindFocus(ViewHolder holder, int position) {
        holder.binding.getRoot().setNextFocusUpId(position < columnCount ? nextFocusUp : android.view.View.NO_ID);
        holder.binding.getRoot().setNextFocusDownId(position / columnCount == (mItems.size() - 1) / columnCount ? nextFocusDown : android.view.View.NO_ID);
    }

    private void bindSelection(ViewHolder holder, Episode item) {
        holder.binding.getRoot().setSelected(item.isSelected());
        // Selection propagates to the children; updateMarquee then decides which text scrolls.
        holder.updateMarquee();
    }

    @Override
    public void onViewAttachedToWindow(@NonNull ViewHolder holder) {
        super.onViewAttachedToWindow(holder);
        holder.updateMarquee();
    }

    @Override
    public void onViewDetachedFromWindow(@NonNull ViewHolder holder) {
        holder.stopMarquee();
        super.onViewDetachedFromWindow(holder);
    }

    @Override
    public void onViewRecycled(@NonNull ViewHolder holder) {
        holder.stopMarquee();
        super.onViewRecycled(holder);
    }

    public interface OnClickListener {

        void onItemClick(Episode item);
    }

    public static class ViewHolder extends RecyclerView.ViewHolder {

        private static final int PLAYING_PASSES = 3;

        private final AdapterEpisodeBinding binding;
        ViewHolder(@NonNull AdapterEpisodeBinding binding) {
            super(binding.getRoot());
            this.binding = binding;
            itemView.setOnFocusChangeListener((view, focused) -> updateMarquee());
        }

        private void updateMarquee() {
            // The focused card and the playing card scroll a label too long to fit; touch
            // users never focus a card, so the playing one is how they read it. Recycled and
            // off-screen cards stop (detach/recycle reset it).
            // Focus scrolls until it moves; the playing card alone scrolls a few passes, then rests
            // (an endless marquee keeps redrawing beside the preview video on low-end boxes).
            boolean focused = itemView.hasFocus();
            boolean active = focused || itemView.isSelected();
            int repeat = focused ? -1 : PLAYING_PASSES;
            setMarquee(binding.name, active, repeat);
            setMarquee(binding.size, active, repeat);
        }

        private void stopMarquee() {
            setMarquee(binding.name, false, 0);
            setMarquee(binding.size, false, 0);
        }

        /**
         * A single-line label scrolls horizontally: its text sits in the middle of a line a million
         * pixels wide and the view's scroll brings it into sight. Resetting that scroll left cards
         * revealed while the list scrolled up blank until focused (user 2026-10-24, measured on
         * LDPlayer: scrollX 0 against text at x 524176). A resting label does not scroll at all, so
         * its line is the card's width and scroll 0 is right.
         */
        private void setMarquee(TextView text, boolean active, int repeat) {
            if (active) {
                // A changed pass limit only applies to a restarted marquee.
                if (text.getMarqueeRepeatLimit() != repeat) {
                    text.setSelected(false);
                    text.setMarqueeRepeatLimit(repeat);
                }
                text.setHorizontallyScrolling(true);
                text.setEllipsize(TextUtils.TruncateAt.MARQUEE);
                text.setSelected(true);
            } else {
                text.setSelected(false);
                text.setHorizontallyScrolling(false);
                text.setEllipsize(TextUtils.TruncateAt.END);
                text.scrollTo(0, 0);
            }
        }
    }
}
