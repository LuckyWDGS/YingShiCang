package com.fongmi.android.tv.ui.adapter;

import android.view.KeyEvent;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;

import androidx.annotation.NonNull;
import androidx.recyclerview.widget.RecyclerView;

import com.fongmi.android.tv.databinding.AdapterEpisodeRangeBinding;

import java.util.ArrayList;
import java.util.List;

/** The row of ranges above the episode grid of a long line: 1-30, 31-60 … The row of seasons is drawn by it too. */
public class EpisodeRangeAdapter extends RecyclerView.Adapter<EpisodeRangeAdapter.ViewHolder> {

    // A state change rebinds the same view, so the range keeps the remote's focus.
    private static final Object PAYLOAD_STATE = new Object();

    private final Listener mListener;
    private final List<String> mItems;
    private int shown;
    private int playing = RecyclerView.NO_POSITION;
    private int nextFocusUp;

    public EpisodeRangeAdapter(Listener listener) {
        mListener = listener;
        mItems = new ArrayList<>();
    }

    public void setItems(List<String> items, int shown, int playing) {
        boolean same = mItems.equals(items);
        mItems.clear();
        mItems.addAll(items);
        this.shown = shown;
        this.playing = playing;
        if (same) notifyItemRangeChanged(0, mItems.size(), PAYLOAD_STATE);
        else notifyDataSetChanged();
    }

    /** The range on screen. */
    public void setShown(int shown) {
        if (this.shown == shown) return;
        int old = this.shown;
        this.shown = shown;
        changed(old);
        changed(shown);
    }

    /** The range of the episode playing. */
    public void setPlaying(int playing) {
        if (this.playing == playing) return;
        int old = this.playing;
        this.playing = playing;
        changed(old);
        changed(playing);
    }

    public void setNextFocusUp(int nextFocusUp) {
        if (this.nextFocusUp == nextFocusUp) return;
        this.nextFocusUp = nextFocusUp;
        notifyItemRangeChanged(0, mItems.size(), PAYLOAD_STATE);
    }

    private void changed(int position) {
        if (position >= 0 && position < mItems.size()) notifyItemChanged(position, PAYLOAD_STATE);
    }

    @Override
    public int getItemCount() {
        return mItems.size();
    }

    @NonNull
    @Override
    public ViewHolder onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
        ViewHolder holder = new ViewHolder(AdapterEpisodeRangeBinding.inflate(LayoutInflater.from(parent.getContext()), parent, false));
        holder.itemView.setOnClickListener(view -> {
            int position = holder.getBindingAdapterPosition();
            if (position != RecyclerView.NO_POSITION) mListener.onRangeClick(position);
        });
        // Down goes to the cards of the range the remote is on, which may not be on screen yet.
        holder.itemView.setOnKeyListener((view, code, event) -> {
            int position = holder.getBindingAdapterPosition();
            if (code != KeyEvent.KEYCODE_DPAD_DOWN || position == RecyclerView.NO_POSITION) return false;
            return event.getAction() != KeyEvent.ACTION_DOWN || mListener.onRangeDown(position);
        });
        holder.itemView.setOnFocusChangeListener((view, focused) -> {
            if (!focused) mListener.onRangeLeft();
        });
        return holder;
    }

    @Override
    public void onBindViewHolder(@NonNull ViewHolder holder, int position) {
        holder.binding.text.setText(mItems.get(position));
        bindState(holder, position);
    }

    @Override
    public void onBindViewHolder(@NonNull ViewHolder holder, int position, @NonNull List<Object> payloads) {
        if (payloads.isEmpty()) onBindViewHolder(holder, position);
        else bindState(holder, position);
    }

    private void bindState(ViewHolder holder, int position) {
        holder.binding.text.setSelected(position == shown);
        holder.binding.text.setActivated(position == playing);
        holder.binding.text.setNextFocusUpId(nextFocusUp == 0 ? View.NO_ID : nextFocusUp);
    }

    public interface Listener {

        /** OK on a range. */
        void onRangeClick(int range);

        /** Down from a range; true when the cards took the remote. */
        boolean onRangeDown(int range);

        /** A range lost the remote, to another range or to something else. */
        void onRangeLeft();
    }

    public static class ViewHolder extends RecyclerView.ViewHolder {

        private final AdapterEpisodeRangeBinding binding;

        ViewHolder(@NonNull AdapterEpisodeRangeBinding binding) {
            super(binding.getRoot());
            this.binding = binding;
        }
    }
}
