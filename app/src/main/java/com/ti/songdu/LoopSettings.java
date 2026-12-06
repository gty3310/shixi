package com.ti.songdu;

import android.content.Context;
import android.content.SharedPreferences;

/**
 * 循环设置的唯一读写入口（UI 简化 v1.46.0 起）。
 *
 * 此前首页播放条、阅读页、篇目页、总设置页各自读写 reader_prefs/loop 与
 * reader_prefs/loopScope（服务在场走 PlayerService.setLoopEnabled/setLoopScope，
 * 不在场直写偏好），同一段「服务在不在」的分支抄了四份。现收为一处：
 * 读＝服务字段优先、否则偏好；写＝服务在场经服务的 setter（其内部同步落盘），
 * 不在场直写同一份偏好——与原四处行为逐字等价，只是不再各写各的。
 */
public final class LoopSettings {

    private static final String PREFS = "reader_prefs";
    private static final String KEY_LOOP = "loop";
    private static final String KEY_SCOPE = "loopScope";

    private LoopSettings() {}

    public static boolean loopOn(Context ctx) {
        PlayerService svc = PlayerService.instance;
        if (svc != null) return svc.loopEnabled;
        return prefs(ctx).getBoolean(KEY_LOOP, true);
    }

    public static boolean scopeChapter(Context ctx) {
        PlayerService svc = PlayerService.instance;
        if (svc != null) return svc.loopScopeChapter;
        return "chapter".equals(prefs(ctx).getString(KEY_SCOPE, "book"));
    }

    public static LoopMode mode(Context ctx) {
        return LoopMode.of(loopOn(ctx), scopeChapter(ctx));
    }

    public static void setLoopOn(Context ctx, boolean on) {
        PlayerService svc = PlayerService.instance;
        if (svc != null) svc.setLoopEnabled(on);
        else prefs(ctx).edit().putBoolean(KEY_LOOP, on).apply();
    }

    public static void setScopeChapter(Context ctx, boolean chapter) {
        PlayerService svc = PlayerService.instance;
        if (svc != null) svc.setLoopScope(chapter);
        else prefs(ctx).edit().putString(KEY_SCOPE, chapter ? "chapter" : "book").apply();
    }

    public static void setMode(Context ctx, LoopMode m) {
        Boolean sc = m.scopeChapterOrNull();
        if (sc != null) setScopeChapter(ctx, sc);
        setLoopOn(ctx, m.loopOn());
    }

    /** 三态钮点一下：算出下一态、写入、返回新态 */
    public static LoopMode cycle(Context ctx) {
        LoopMode n = mode(ctx).next();
        setMode(ctx, n);
        return n;
    }

    private static SharedPreferences prefs(Context ctx) {
        return ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }
}
