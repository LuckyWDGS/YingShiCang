package com.fongmi.android.tv.ui.adapter;

import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;

import androidx.annotation.NonNull;
import androidx.recyclerview.widget.RecyclerView;

import com.fongmi.android.tv.bean.Danmaku;
import com.fongmi.android.tv.databinding.AdapterDanmakuPickBinding;
import com.fongmi.android.tv.databinding.AdapterDanmakuPickTextBinding;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/** 换弹幕: rows to press, and lines of text between them that the remote passes over. */
public class DanmakuPickAdapter extends RecyclerView.Adapter<RecyclerView.ViewHolder> {

    /** key tells a row again when the list is drawn anew; item is null for a row that is no danmaku. */
    public record Row(String key, String name, String note, boolean active, boolean text, Danmaku item) {

        public static Row text(String key, String text) {
            return new Row(key, text, "", false, true, null);
        }

        public static Row action(String key, String name, String note, boolean active) {
            return new Row(key, name, note, active, false, null);
        }
    }

    public interface Listener {

        void onRowClick(Row row);
    }

    private final Listener listener;
    private final Map<String, Long> ids = new HashMap<>();
    private List<Row> rows = new ArrayList<>();

    public DanmakuPickAdapter(Listener listener) {
        this.listener = listener;
        // The remote stays on its row while others arrive.
        setHasStableIds(true);
    }

    /** False when nothing is different. Another choice, with the same rows, redraws those it is about and no other. */
    public boolean setRows(List<Row> rows) {
        List<Row> before = this.rows;
        if (rows.equals(before)) return false;
        this.rows = rows;
        if (sameKeys(before, rows)) {
            for (int i = 0; i < rows.size(); i++) if (!rows.get(i).equals(before.get(i))) notifyItemChanged(i);
        } else {
            notifyDataSetChanged();
        }
        return true;
    }

    private static boolean sameKeys(List<Row> some, List<Row> others) {
        if (some.size() != others.size()) return false;
        for (int i = 0; i < some.size(); i++) if (!some.get(i).key().equals(others.get(i).key())) return false;
        return true;
    }

    /** The row that can be pressed at this place, else the next one above, else below. */
    public int getNearest(int position) {
        int start = Math.min(position, rows.size() - 1);
        for (int i = start; i >= 0; i--) if (!rows.get(i).text()) return i;
        for (int i = start + 1; i < rows.size(); i++) if (!rows.get(i).text()) return i;
        return 0;
    }

    /** The danmaku shown, else the first row that can be pressed. */
    public int getStart() {
        for (int i = 0; i < rows.size(); i++) if (rows.get(i).active() && rows.get(i).item() != null) return i;
        for (int i = 0; i < rows.size(); i++) if (!rows.get(i).text()) return i;
        return 0;
    }

    @Override
    public int getItemCount() {
        return rows.size();
    }

    @Override
    public long getItemId(int position) {
        return ids.computeIfAbsent(rows.get(position).key(), key -> (long) ids.size());
    }

    @Override
    public int getItemViewType(int position) {
        return rows.get(position).text() ? 0 : 1;
    }

    @NonNull
    @Override
    public RecyclerView.ViewHolder onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
        LayoutInflater inflater = LayoutInflater.from(parent.getContext());
        if (viewType == 0) return new TextHolder(AdapterDanmakuPickTextBinding.inflate(inflater, parent, false));
        RowHolder holder = new RowHolder(AdapterDanmakuPickBinding.inflate(inflater, parent, false));
        holder.itemView.setOnClickListener(view -> {
            int position = holder.getBindingAdapterPosition();
            if (position != RecyclerView.NO_POSITION) listener.onRowClick(rows.get(position));
        });
        return holder;
    }

    @Override
    public void onBindViewHolder(@NonNull RecyclerView.ViewHolder holder, int position) {
        Row row = rows.get(position);
        if (holder instanceof TextHolder text) {
            text.binding.text.setText(row.name());
        } else if (holder instanceof RowHolder action) {
            action.binding.name.setText(row.name());
            action.binding.note.setText(row.note());
            action.binding.note.setVisibility(row.note().isEmpty() ? View.GONE : View.VISIBLE);
            action.binding.active.setVisibility(row.active() ? View.VISIBLE : View.GONE);
            action.itemView.setSelected(row.active());
        }
    }

    private static class RowHolder extends RecyclerView.ViewHolder {

        private final AdapterDanmakuPickBinding binding;

        private RowHolder(AdapterDanmakuPickBinding binding) {
            super(binding.getRoot());
            this.binding = binding;
        }
    }

    private static class TextHolder extends RecyclerView.ViewHolder {

        private final AdapterDanmakuPickTextBinding binding;

        private TextHolder(AdapterDanmakuPickTextBinding binding) {
            super(binding.getRoot());
            this.binding = binding;
        }
    }
}
