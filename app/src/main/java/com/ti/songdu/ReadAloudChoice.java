package com.ti.songdu;

import android.content.Context;

/** 导入文章用哪种声音读：默认手机系统朗读（点了就读），可改回本地模型（声音更自然、要等）。 */
public final class ReadAloudChoice {
    private static final String PREFS = "read_aloud";
    private static final String KEY_LOCAL = "local";

    private ReadAloudChoice() {}

    public static boolean useLocal(Context c) {
        return c.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getBoolean(KEY_LOCAL, false);
    }

    public static void setUseLocal(Context c, boolean local) {
        c.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putBoolean(KEY_LOCAL, local).apply();
    }
}
