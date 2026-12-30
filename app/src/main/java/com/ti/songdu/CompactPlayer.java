package com.ti.songdu;

import android.app.Activity;
import android.util.DisplayMetrics;
import android.view.View;
import android.view.ViewGroup;
import android.widget.LinearLayout;
import android.widget.TextView;

/**
 * 矮屏（手机横过来）时把首页和阅读页的播放器压扁：两行控件并成一行、按钮缩小；两页顶栏和首页底栏一并压矮。
 * 只挪动现有控件，id 与点击逻辑不变。竖屏和平板不动。
 */
final class CompactPlayer {
    private static final int SHORT_SCREEN_DP = 520;

    private CompactPlayer() {}

    static void apply(Activity a) {
        DisplayMetrics dm = a.getResources().getDisplayMetrics();
        if (dm.widthPixels <= dm.heightPixels || dm.heightPixels / dm.density >= SHORT_SCREEN_DP) {
            return;
        }
        LinearLayout reader = a.findViewById(R.id.readerBottomBar);
        if (reader != null) {
            shrink(a, R.id.btnRBack15, R.id.btnRToggle, R.id.btnRFwd15, R.id.btnRSpeed,
                    R.id.btnRLoop, R.id.btnRNotes, R.id.btnRListenNotes, R.id.btnRFollow,
                    R.id.btnRFollowChars, R.id.btnRRecite);
            // 第 0 行播放控制、第 1 行功能钮
            sideBySide(a, reader, reader.getChildAt(0), reader.getChildAt(1));
            tighten(a, reader);
            // 阅读页顶栏一并压矮
            View top = a.findViewById(R.id.readerTopBar);
            top.setPadding(top.getPaddingLeft(), 0, top.getPaddingRight(), 0);
            a.findViewById(R.id.btnRAa).getLayoutParams().height = dp(a, 32);
            View back = a.findViewById(R.id.btnReaderBack);
            back.setPadding(back.getPaddingLeft(), dp(a, 2), back.getPaddingRight(), dp(a, 2));
        }
        LinearLayout main = a.findViewById(R.id.playerBar);
        if (main != null) {
            shrink(a, R.id.btnBack15, R.id.btnBarToggle, R.id.btnFwd15, R.id.btnSpeed,
                    R.id.nowLoop);
            View title = a.findViewById(R.id.btnExpandReader);
            View controls = (View) a.findViewById(R.id.btnBarToggle).getParent();
            ViewGroup.LayoutParams lp = controls.getLayoutParams();
            lp.width = dp(a, 300);
            sideBySide(a, main, title, controls);
            tighten(a, main);
            ((ViewGroup.MarginLayoutParams) main.getLayoutParams()).topMargin = dp(a, 2);
            // 顶上：标题缩小、日期行收起、图标压矮，给内容让位
            View add = a.findViewById(R.id.btnAdd);
            ViewGroup header = (ViewGroup) add.getParent();
            ((TextView) header.getChildAt(0)).setTextSize(18);
            for (int id : new int[]{R.id.btnAdd, R.id.btnMore}) {
                View v = a.findViewById(id);
                v.getLayoutParams().height = dp(a, 32);
                v.setPadding(dp(a, 10), dp(a, 4), dp(a, 10), dp(a, 4));
            }
            View root = (View) header.getParent();
            root.setPadding(root.getPaddingLeft(), dp(a, 2), root.getPaddingRight(), 0);
            ((View) a.findViewById(R.id.tvDate).getParent()).setVisibility(View.GONE);
            View nav = (View) a.findViewById(R.id.navPlay).getParent();
            nav.getLayoutParams().height = dp(a, 46);
            for (int id : new int[]{R.id.navPlay, R.id.navReview, R.id.navPlan}) {
                a.findViewById(id).setPadding(0, dp(a, 2), 0, 0);
            }
        }
    }

    /** 把两个上下排着的子控件放进同一行：first 占剩余宽度，second 按自身宽度 */
    private static void sideBySide(Activity a, LinearLayout bar, View first, View second) {
        int at = bar.indexOfChild(first);
        ViewGroup.LayoutParams old = second.getLayoutParams();
        int secondWidth = old.width == ViewGroup.LayoutParams.MATCH_PARENT
                ? ViewGroup.LayoutParams.WRAP_CONTENT : old.width;
        bar.removeView(first);
        bar.removeView(second);
        LinearLayout row = new LinearLayout(a);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(android.view.Gravity.CENTER_VERTICAL);
        row.addView(first, new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        row.addView(second, new LinearLayout.LayoutParams(secondWidth,
                ViewGroup.LayoutParams.WRAP_CONTENT));
        bar.addView(row, at, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
    }

    private static void tighten(Activity a, View bar) {
        bar.setPadding(bar.getPaddingLeft(), dp(a, 2), bar.getPaddingRight(), dp(a, 2));
    }

    private static void shrink(Activity a, int... ids) {
        for (int id : ids) {
            View v = a.findViewById(id);
            if (v == null) continue;
            ViewGroup.LayoutParams lp = v.getLayoutParams();
            if (lp.height > 0) lp.height = dp(a, id == R.id.btnRToggle || id == R.id.btnBarToggle
                    ? 40 : id == R.id.btnRBack15 || id == R.id.btnRFwd15
                    || id == R.id.btnBack15 || id == R.id.btnFwd15 ? 38 : 32);
            if (id == R.id.btnRToggle || id == R.id.btnBarToggle) lp.width = lp.height;
            else if (v instanceof TextView && v.getPaddingTop() > 0) {
                v.setPadding(v.getPaddingLeft(), dp(a, 2), v.getPaddingRight(), 0);
            }
            v.setLayoutParams(lp);
        }
    }

    private static int dp(Activity a, int v) {
        return Math.round(v * a.getResources().getDisplayMetrics().density);
    }
}
