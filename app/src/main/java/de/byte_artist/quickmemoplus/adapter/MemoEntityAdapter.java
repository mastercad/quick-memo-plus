package de.byte_artist.quickmemoplus.adapter;

import androidx.recyclerview.widget.DiffUtil;
import androidx.recyclerview.widget.ListAdapter;
import androidx.recyclerview.widget.RecyclerView;
import androidx.annotation.NonNull;
import androidx.constraintlayout.widget.ConstraintLayout;

import android.text.Html;
import android.text.Layout;
import android.text.Spanned;
import android.text.TextUtils;
import android.util.LongSparseArray;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.TextView;

import java.util.List;
import java.util.Objects;

import de.byte_artist.quickmemoplus.R;
import de.byte_artist.quickmemoplus.activity.MainActivity;
import de.byte_artist.quickmemoplus.entity.MemoEntity;

public class MemoEntityAdapter extends ListAdapter<MemoEntity, MemoEntityAdapter.ViewHolder> {
    private static final int MAX_PREVIEW_LENGTH = 2048;
    private static final DiffUtil.ItemCallback<MemoEntity> DIFF = new DiffUtil.ItemCallback<MemoEntity>() {
        @Override
        public boolean areItemsTheSame(MemoEntity oldMemo, MemoEntity newMemo) {
            return oldMemo.getId() == newMemo.getId();
        }

        @Override
        public boolean areContentsTheSame(MemoEntity oldMemo, MemoEntity newMemo) {
            return Objects.equals(oldMemo.getText(), newMemo.getText());
        }
    };
    private final MainActivity activity;
    private int galleryHeight;
    private final LongSparseArray<Integer> alignedHeights = new LongSparseArray<>(2);
    private long insetMemoId = RecyclerView.NO_ID;
    private int previewInset;

    public MemoEntityAdapter(MainActivity activity) {
        super(DIFF);
        this.activity = activity;
    }

    public void setGalleryHeight(int height) {
        int previousHeight = minimumRowHeight(getItemCount());
        galleryHeight = Math.max(0, height);
        if (previousHeight != minimumRowHeight(getItemCount())) {
            notifyItemRangeChanged(0, getItemCount());
        }
    }

    @Override
    public void onCurrentListChanged(@NonNull List<MemoEntity> previousList,
                                     @NonNull List<MemoEntity> currentList) {
        super.onCurrentListChanged(previousList, currentList);
        resetBottomAlignment();
        if (minimumRowHeight(previousList.size()) != minimumRowHeight(currentList.size())
                && !currentList.isEmpty()) {
            notifyItemRangeChanged(0, currentList.size());
        }
    }

    private int minimumRowHeight(int noteCount) {
        if (noteCount < 2 || usesStaggeredLayout(noteCount)) {
            return 0;
        }
        return galleryHeight / 2;
    }

    public static boolean usesStaggeredLayout(int noteCount) {
        return noteCount > 4;
    }

    public boolean hasAlignedBottom() {
        return alignedHeights.size() != 0;
    }

    public void alignBottom(int position, ConstraintLayout card, int height) {
        if (position < 0 || position >= getItemCount()) {
            return;
        }
        alignedHeights.put(getItem(position).getId(), height);
        // Request remeasurement without discarding the staggered span assignments.
        card.setMinHeight(height);
    }

    public boolean keepPreviewClear(int position, View card) {
        if (position < 0 || position >= getItemCount() || insetMemoId != RecyclerView.NO_ID) {
            return false;
        }
        TextView text = card.findViewById(R.id.txt_line1);
        Layout lines = text == null ? null : text.getLayout();
        if (lines == null) {
            return false;
        }
        int inset = card.getResources().getDimensionPixelSize(R.dimen.fab_size)
                + card.getResources().getDimensionPixelSize(R.dimen.fab_margin);
        boolean rtl = card.getLayoutDirection() == View.LAYOUT_DIRECTION_RTL;
        int textStart = text.getLeft() + text.getTotalPaddingLeft();
        for (int line = 0; line < lines.getLineCount(); line++) {
            boolean reachesButton = rtl ? textStart + lines.getLineLeft(line) < inset
                    : textStart + lines.getLineRight(line) > card.getWidth() - inset;
            if (reachesButton) {
                insetMemoId = getItem(position).getId();
                previewInset = inset;
                setPreviewInset(text, inset);
                return true;
            }
        }
        return false;
    }

    public void resetBottomAlignment() {
        if (hasAlignedBottom() || insetMemoId != RecyclerView.NO_ID) {
            LongSparseArray<Integer> oldHeights = alignedHeights.clone();
            long oldInsetMemoId = insetMemoId;
            alignedHeights.clear();
            insetMemoId = RecyclerView.NO_ID;
            for (int position = 0; position < getItemCount(); position++) {
                long id = getItem(position).getId();
                if (id == oldInsetMemoId || oldHeights.indexOfKey(id) >= 0) {
                    notifyItemChanged(position);
                }
            }
        }
    }

    private void setPreviewInset(TextView text, int inset) {
        int start = text.getPaddingStart();
        text.setPaddingRelative(start, text.getPaddingTop(), start + inset, text.getPaddingBottom());
    }

    public static class ViewHolder extends RecyclerView.ViewHolder{
        final TextView mTextView;
        ViewHolder(View view){
            super(view);
            mTextView = view.findViewById(R.id.txt_line1);
        }
    }

    @Override
    public MemoEntityAdapter.ViewHolder onCreateViewHolder(ViewGroup parent, int viewType){
        // Create a new View
        View view = LayoutInflater.from(activity.getApplicationContext()).inflate(R.layout.memo,parent,false);
        return new ViewHolder(view);
    }

    @Override
    public void onBindViewHolder(ViewHolder viewHolder, int position){
        MemoEntity memoEntity = getItem(position);

        viewHolder.mTextView.setText(previewText(memoEntity.getText()));
        setPreviewInset(viewHolder.mTextView, memoEntity.getId() == insetMemoId ? previewInset : 0);

        ConstraintLayout card = (ConstraintLayout) viewHolder.itemView;
        ViewGroup.MarginLayoutParams margins = (ViewGroup.MarginLayoutParams) card.getLayoutParams();
        int minimum = minimumRowHeight(getItemCount()) - margins.topMargin - margins.bottomMargin;
        card.setMinHeight(Math.max(minimum, alignedHeights.get(memoEntity.getId(), 0)));
        card.setOnClickListener(view -> activity.openMemo(memoEntity));
    }

    private CharSequence previewText(String html) {
        if (html == null || html.isEmpty()) {
            return "";
        }
        Spanned preview = Html.fromHtml(html, Html.FROM_HTML_MODE_LEGACY);
        int end = preview.length();
        int start = 0;
        while (start < end && Character.isWhitespace(preview.charAt(start))) {
            start++;
        }
        while (end > start && Character.isWhitespace(preview.charAt(end - 1))) {
            end--;
        }
        if (end - start > MAX_PREVIEW_LENGTH) {
            end = start + MAX_PREVIEW_LENGTH;
            if (Character.isHighSurrogate(preview.charAt(end - 1))) {
                end--;
            }
            return TextUtils.concat(preview.subSequence(start, end), "…");
        }
        return preview.subSequence(start, end);
    }

}
