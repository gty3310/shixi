package com.ti.songdu;

import android.content.Context;
import android.view.View;
import android.view.ViewGroup;

/** 放不下就换行的一排钮（标签面板用）：从左往右摆，超出可用宽度另起一行。 */
final class FlowLayout extends ViewGroup {

    private final int gapX, gapY;

    FlowLayout(Context c, int gapX, int gapY) {
        super(c);
        this.gapX = gapX;
        this.gapY = gapY;
    }

    @Override
    protected void onMeasure(int widthSpec, int heightSpec) {
        int width = MeasureSpec.getSize(widthSpec);
        int inner = Math.max(0, width - getPaddingLeft() - getPaddingRight());
        int x = 0, y = 0, rowH = 0;
        for (int i = 0; i < getChildCount(); i++) {
            View v = getChildAt(i);
            if (v.getVisibility() == GONE) continue;
            v.measure(MeasureSpec.makeMeasureSpec(inner, MeasureSpec.AT_MOST),
                    MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED));
            if (x > 0 && x + v.getMeasuredWidth() > inner) {
                x = 0;
                y += rowH + gapY;
                rowH = 0;
            }
            x += v.getMeasuredWidth() + gapX;
            rowH = Math.max(rowH, v.getMeasuredHeight());
        }
        setMeasuredDimension(width, resolveSize(y + rowH + getPaddingTop() + getPaddingBottom(), heightSpec));
    }

    @Override
    protected void onLayout(boolean changed, int l, int t, int r, int b) {
        int inner = r - l - getPaddingLeft() - getPaddingRight();
        int x = 0, y = 0, rowH = 0;
        for (int i = 0; i < getChildCount(); i++) {
            View v = getChildAt(i);
            if (v.getVisibility() == GONE) continue;
            int w = v.getMeasuredWidth(), h = v.getMeasuredHeight();
            if (x > 0 && x + w > inner) {
                x = 0;
                y += rowH + gapY;
                rowH = 0;
            }
            v.layout(getPaddingLeft() + x, getPaddingTop() + y,
                    getPaddingLeft() + x + w, getPaddingTop() + y + h);
            x += w + gapX;
            rowH = Math.max(rowH, h);
        }
    }
}
