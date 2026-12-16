package com.servermanagerportal.mediaplayer;

import android.content.Context;
import android.graphics.Color;
import android.graphics.Outline;
import android.graphics.Typeface;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewOutlineProvider;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.recyclerview.widget.GridLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.List;

/** Native phone poster grid (Library browse): touch scrolling, tap to open, reports when the end is near. */
final class NativePhoneGridView extends FrameLayout {

    interface Listener {
        void onOpen(String key);
        void onLongPress(String key);
        void onNearEnd();
        /** How far the grid has scrolled (px, capped at the collapse distance): the page's header slides away by the same amount. */
        void onScrollOffset(int px);
    }

    private static final class Item {
        String key = "";
        String img = "";
        String title = "";
        String sub = "";
        String note = "";
        float progress;
        boolean watched;
        String tick = "";
    }

    private final Listener listener;
    private final NativeHomeImages images;
    private final float d;
    private final RecyclerView list;
    private final GridLayoutManager lm;
    private final Adapter adapter = new Adapter();
    private List<Item> items = new ArrayList<>();
    private boolean square;
    private int cols = 3;
    private int nearEndFor = -1;
    /** Distance (px) the grid may slide up over the page's header as it scrolls. */
    private int collapse;
    private int lastOffset;

    NativePhoneGridView(Context context, NativeHomeImages images, Listener listener) {
        super(context);
        this.images = images;
        this.listener = listener;
        d = context.getResources().getDisplayMetrics().density;
        setBackgroundColor(NativeTheme.page);
        lm = new GridLayoutManager(context, 3);
        list = new RecyclerView(context);
        list.setLayoutManager(lm);
        list.setAdapter(adapter);
        NativePhoneTheme.addListener(() -> adapter.notifyDataSetChanged());
        list.setHasFixedSize(false);
        list.setClipToPadding(false);
        list.setPadding(dp(10), dp(4), dp(10), dp(24));
        list.setOverScrollMode(View.OVER_SCROLL_NEVER);
        list.addOnScrollListener(new RecyclerView.OnScrollListener() {
            @Override
            public void onScrolled(@NonNull RecyclerView rv, int dx, int dy) {
                applyCollapse();
                int total = adapter.getItemCount();
                if (total == 0 || dy <= 0) return;
                if (lm.findLastVisibleItemPosition() >= total - cols * 3 && nearEndFor != total) {
                    nearEndFor = total;
                    listener.onNearEnd();
                }
            }
        });
        addView(list, new LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT));
    }

    private int dp(float v) {
        return Math.round(v * d);
    }

    /** The poster size slider moved: the saved size decides the columns again. */
    void applySavedColumns() {
        int saved = PhoneGridSize.columns(getContext());
        if (saved <= 0 || saved == cols) return;
        cols = saved;
        lm.setSpanCount(cols);
        adapter.notifyDataSetChanged();
    }

    void setCollapse(int px) {
        collapse = Math.max(0, px);
        list.setPadding(dp(10), dp(4), dp(10), dp(24) + collapse);
        applyCollapse();
    }

    private void applyCollapse() {
        int offset = collapse <= 0 ? 0 : Math.min(collapse, Math.max(0, list.computeVerticalScrollOffset()));
        setTranslationY(-offset);
        if (offset != lastOffset) {
            lastOffset = offset;
            listener.onScrollOffset(offset);
        }
    }

    /** Bind the page's items. `reset` (a different library / sort) starts at the top; otherwise appended titles keep the scroll. */
    void bind(String json, boolean reset) throws Exception {
        JSONObject root = new JSONObject(json);
        boolean sq = root.optBoolean("square", false);
        JSONArray arr = root.optJSONArray("items");
        List<Item> next = new ArrayList<>();
        if (arr != null) {
            for (int i = 0; i < arr.length(); i++) {
                JSONObject o = arr.getJSONObject(i);
                Item it = new Item();
                it.key = o.optString("key");
                it.img = o.optString("img");
                it.title = o.optString("title");
                it.sub = o.optString("sub");
                it.note = o.optString("note");
                it.progress = (float) o.optDouble("progress", 0);
                it.watched = o.optBoolean("watched", false);
                it.tick = o.optString("tick", "");
                next.add(it);
            }
        }
        boolean prefix = !reset && sq == square && !items.isEmpty() && next.size() >= items.size();
        for (int i = 0; prefix && i < items.size(); i++) {
            if (!next.get(i).key.equals(items.get(i).key)) prefix = false;
        }
        if (prefix && next.size() == items.size()) return;
        boolean append = prefix && next.size() > items.size();
        int before = items.size();
        square = sq;
        items = next;
        int widthDp = Math.round(getWidth() / d);
        int saved = PhoneGridSize.columns(getContext());
        cols = saved > 0 ? saved : Math.max(2, Math.min(6, (widthDp > 0 ? widthDp : 360) / 118));
        lm.setSpanCount(cols);
        if (append) {
            adapter.notifyItemRangeInserted(before, next.size() - before);
        } else {
            nearEndFor = -1;
            adapter.notifyDataSetChanged();
            list.scrollToPosition(0);
        }
    }

    /** Puts item [pos] at the top (the A-Z jump: the page also holds the titles just before the letter). */
    void scrollToItem(int pos) {
        if (pos > 0) for (int ms : new int[]{200, 700, 1500}) list.postDelayed(() -> lm.scrollToPositionWithOffset(pos, 0), ms);
    }

    private final class Adapter extends RecyclerView.Adapter<Holder> {
        @NonNull
        @Override
        public Holder onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
            return new Holder(new Cell(parent.getContext()));
        }

        @Override
        public void onBindViewHolder(@NonNull Holder holder, int position) {
            holder.cell.bind(items.get(position));
        }

        @Override
        public int getItemCount() {
            return items.size();
        }
    }

    private static final class Holder extends RecyclerView.ViewHolder {
        final Cell cell;

        Holder(Cell c) {
            super(c);
            cell = c;
        }
    }

    private final class Cell extends LinearLayout {
        private final FrameLayout frame;
        private final ImageView image;
        private final View bar;
        private final TextView title;
        private final TextView sub;
        private final TextView note;

        Cell(Context context) {
            super(context);
            setOrientation(VERTICAL);
            setLayoutParams(new RecyclerView.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
            setPadding(dp(4), dp(4), dp(4), dp(10));
            frame = new FrameLayout(context);
            image = new ImageView(context);
            image.setScaleType(ImageView.ScaleType.CENTER_CROP);
            image.setBackgroundColor(0xFF161B24);
            frame.addView(image, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
            bar = new View(context);
                        frame.addView(bar, new FrameLayout.LayoutParams(0, dp(3), Gravity.BOTTOM | Gravity.START));
            frame.setClipToOutline(true);
            frame.setOutlineProvider(new ViewOutlineProvider() {
                @Override
                public void getOutline(View v, Outline outline) {
                    outline.setRoundRect(0, 0, v.getWidth(), v.getHeight(), NativePhoneTheme.radiusPx(v.getWidth(), v.getHeight()));
                }
            });
            addView(frame, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0));
            title = new TextView(context);
            title.setTextColor(Color.WHITE);
            title.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
            title.setTypeface(Typeface.DEFAULT_BOLD);
            title.setSingleLine(true);
            title.setEllipsize(android.text.TextUtils.TruncateAt.END);
            title.setPadding(dp(2), dp(6), dp(2), 0);
            addView(title);
            sub = new TextView(context);
            sub.setTextColor(0xFF8D96A5);
            sub.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
            sub.setSingleLine(true);
            sub.setEllipsize(android.text.TextUtils.TruncateAt.END);
            sub.setPadding(dp(2), 0, dp(2), 0);
            addView(sub);
            note = new TextView(context);
            note.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
            note.setSingleLine(true);
            note.setEllipsize(android.text.TextUtils.TruncateAt.END);
            note.setPadding(dp(2), 0, dp(2), 0);
            addView(note);
        }

        private View tickView;

        void bind(final Item item) {
            frame.invalidateOutline();
            bar.setBackgroundColor(NativeTheme.gold); // progress bars never follow the accent
            title.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13 * NativePhoneTheme.scale());
            sub.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12 * NativePhoneTheme.scale());
            note.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12 * NativePhoneTheme.scale());
            note.setTextColor(NativePhoneTheme.accent);
            note.setTypeface(NativePhoneTheme.face(getContext(), 700));
            title.setTypeface(NativePhoneTheme.face(getContext(), 700));
            sub.setTypeface(NativePhoneTheme.face(getContext(), 400));
            if (tickView != null) {
                frame.removeView(tickView);
                tickView = null;
            }
            if (item.watched) {
                NativePhoneTheme.addTick(frame, item.tick.isEmpty() ? NativePhoneTheme.tickPosition : item.tick, item.progress > 0.01f, d);
                tickView = frame.getChildAt(frame.getChildCount() - 1);
            }
            title.setText(item.title);
            sub.setText(item.sub);
            sub.setVisibility(item.sub.isEmpty() ? View.GONE : View.VISIBLE);
            note.setText(item.note);
            note.setVisibility(item.note.isEmpty() ? View.GONE : View.VISIBLE);
            // Cell width = (grid width - padding) / cols; poster height follows the aspect.
            int cellW = Math.max(dp(60), (NativePhoneGridView.this.getWidth() - dp(20)) / Math.max(1, cols) - dp(8));
            int h = square ? cellW : Math.round(cellW * 1.5f);
            LinearLayout.LayoutParams fl = (LinearLayout.LayoutParams) frame.getLayoutParams();
            fl.height = h;
            frame.setLayoutParams(fl);
            // A failed download clears the tag so the next bind of this cell tries again instead of staying blank.
            images.load(item.img, image, cellW, h, () -> image.setTag(null));
            FrameLayout.LayoutParams bl = (FrameLayout.LayoutParams) bar.getLayoutParams();
            bl.width = Math.round(cellW * Math.max(0f, Math.min(1f, item.progress)));
            bar.setLayoutParams(bl);
            bar.setVisibility(item.progress > 0.01f ? View.VISIBLE : View.GONE);
            setOnClickListener(v -> listener.onOpen(item.key));
            setOnLongClickListener(v -> {
                v.performHapticFeedback(android.view.HapticFeedbackConstants.LONG_PRESS);
                listener.onLongPress(item.key);
                return true;
            });
        }
    }
}
