package de.byte_artist.quickmemoplus.activity;

import android.view.View;

import java.util.ArrayList;

import androidx.constraintlayout.widget.ConstraintLayout;
import androidx.recyclerview.widget.RecyclerView;
import androidx.recyclerview.widget.StaggeredGridLayoutManager;

import de.byte_artist.quickmemoplus.adapter.MemoEntityAdapter;

final class BottomAlignedGallery extends StaggeredGridLayoutManager {
    private final RecyclerView gallery;
    private final MemoEntityAdapter adapter;
    private boolean alignmentPosted;

    BottomAlignedGallery(RecyclerView gallery, MemoEntityAdapter adapter) {
        super(2, RecyclerView.VERTICAL);
        this.gallery = gallery;
        this.adapter = adapter;
    }

    @Override
    public void onLayoutCompleted(RecyclerView.State state) {
        super.onLayoutCompleted(state);
        scheduleAlignment();
    }

    @Override
    public int scrollVerticallyBy(int dy, RecyclerView.Recycler recycler, RecyclerView.State state) {
        int scrolled = super.scrollVerticallyBy(dy, recycler, state);
        scheduleAlignment();
        return scrolled;
    }

    private void scheduleAlignment() {
        if (alignmentPosted || adapter.hasAlignedBottom()) {
            return;
        }
        alignmentPosted = true;
        gallery.post(() -> {
            alignmentPosted = false;
            if (gallery.getLayoutManager() == this && !adapter.hasAlignedBottom()) {
                alignBottom();
            }
        });
    }

    private void alignBottom() {
        if (findViewByPosition(getItemCount() - 1) == null) {
            return;
        }

        View[] lastCards = new View[getSpanCount()];
        for (int i = 0; i < getChildCount(); i++) {
            View card = getChildAt(i);
            LayoutParams params = (LayoutParams) card.getLayoutParams();
            int span = params.getSpanIndex();
            if (span >= 0 && !params.isItemRemoved()
                    && (lastCards[span] == null || getPosition(card) > getPosition(lastCards[span]))) {
                lastCards[span] = card;
            }
        }
        if (lastCards[0] == null || lastCards[1] == null) {
            return;
        }

        View left = lastCards[0].getLeft() < lastCards[1].getLeft() ? lastCards[0] : lastCards[1];
        View right = left == lastCards[0] ? lastCards[1] : lastCards[0];
        View buttonSide = gallery.getLayoutDirection() == View.LAYOUT_DIRECTION_RTL ? left : right;
        if (adapter.keepPreviewClear(getPosition(buttonSide), buttonSide)) {
            return;
        }

        int difference = getDecoratedBottom(lastCards[0]) - getDecoratedBottom(lastCards[1]);
        if (difference == 0) {
            return;
        }
        int shorterSpan = difference < 0 ? 0 : 1;
        View tail = lastCards[shorterSpan];
        ArrayList<View> earlier = new ArrayList<>();
        int measuredHeight = 0;
        for (int i = 0; i < getChildCount(); i++) {
            View card = getChildAt(i);
            LayoutParams params = (LayoutParams) card.getLayoutParams();
            if (params.getSpanIndex() == shorterSpan && !params.isItemRemoved()
                    && getPosition(card) < getPosition(tail)) {
                earlier.add(card);
                measuredHeight += card.getHeight();
            }
        }

        int remaining = Math.abs(difference);
        if (measuredHeight == 0) {
            adapter.alignBottom(getPosition(tail), (ConstraintLayout) tail, tail.getHeight() + remaining);
            return;
        }
        for (View card : earlier) {
            int height = card.getHeight();
            if (height > 0) {
                int extra = remaining * height / measuredHeight;
                if (extra > 0) {
                    adapter.alignBottom(getPosition(card), (ConstraintLayout) card, height + extra);
                }
                remaining -= extra;
                measuredHeight -= height;
            }
        }
    }
}
