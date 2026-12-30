package com.ti.songdu;

import android.content.res.ColorStateList;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.widget.TextView;

/**
 * 开关钮的唯一呈现口径（UI 简化 v1.46.0 起）。
 *
 * 规则：钮上只写功能名（尽量一两个字或图标），不写「开/关」；
 * 朱砂实心＋白字加粗＝开，浅米底＋墨字＝关。
 * 此前注释／念注／跟读／识读／悬浮字幕／循环各有一份几乎相同的着色代码、
 * 关态颜色还各不一样（深底播放条时代遗留）；改为全部调这一处。
 * 钮若带 compound 图标，图标颜色随字色一起变。
 */
public final class ToggleChip {

    public static final int ON_BG = 0xFF9E3B2B;   // @color/accent
    public static final int ON_FG = 0xFFFFFFFF;
    public static final int OFF_BG = 0xFFF1ECE3;
    public static final int OFF_FG = 0xFF26221C;  // @color/ink

    private ToggleChip() {}

    public static void apply(TextView tv, boolean on) {
        if (tv == null) return;
        float density = tv.getResources().getDisplayMetrics().density;
        GradientDrawable g = new GradientDrawable();
        g.setCornerRadius(999 * density);
        g.setColor(on ? ON_BG : OFF_BG);
        tv.setBackground(g);
        int fg = on ? ON_FG : OFF_FG;
        tv.setTextColor(fg);
        tv.setCompoundDrawableTintList(ColorStateList.valueOf(fg));
        tv.setTypeface(null, on ? Typeface.BOLD : Typeface.NORMAL);
        tv.setSelected(on);
    }

    /** 循环钮只用图标（用户定不要汉字）：整书＝回环，单章＝回环里带 1 */
    public static void applyLoop(TextView tv, LoopMode mode) {
        if (tv == null) return;
        tv.setText("");
        tv.setCompoundDrawablesWithIntrinsicBounds(0,
                mode == LoopMode.CHAPTER ? R.drawable.ic_loop_one : R.drawable.ic_loop, 0, 0);
        apply(tv, mode.loopOn());
    }

    /** 带文字的开关钮：设字＋设态一步完成 */
    public static void apply(TextView tv, String label, boolean on) {
        if (tv == null) return;
        tv.setText(label);
        apply(tv, on);
    }
}
