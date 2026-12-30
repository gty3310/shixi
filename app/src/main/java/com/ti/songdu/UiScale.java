package com.ti.songdu;

import android.content.Context;

/** 界面大小：整个界面（按钮、文字、正文）按同一比例缩放。 */
public final class UiScale {
    public static final String[] LABELS = {"很小", "小", "标准", "大"};
    private static final float[] VALUES = {0.75f, 0.87f, 1f, 1.15f};
    private static final String PREFS = "ui_scale";
    private static final String KEY = "scale";

    private UiScale() {}

    public static float get(Context c) {
        return c.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getFloat(KEY, 1f);
    }

    public static int index(Context c) {
        float v = get(c);
        for (int i = 0; i < VALUES.length; i++) if (VALUES[i] == v) return i;
        return 2;
    }

    public static void set(Context c, int index) {
        c.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putFloat(KEY, VALUES[index]).apply();
    }
}
