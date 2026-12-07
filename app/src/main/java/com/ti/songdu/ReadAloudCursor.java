package com.ti.songdu;

import java.util.ArrayList;
import java.util.List;

/**
 * 导入阅读器第 4 步：朗读源读完一句之后读哪一句（纯逻辑，桌面 harness 直驱）。
 *
 * 循环口径与音频共用 {@link LoopMode}（经 LoopSettings 读写的同一份设置）：
 *  - 章内：读下一句；
 *  - 章末：单章循环回本章首句；否则进下一章（空章自然越过）；
 *  - 书末：整书循环回第一句；循环关则停（返回 -1）。
 * 预合成（DESIGN §3.4「预合成 1–2 句避免句间卡顿」）沿同一条去向往前看，
 * 循环回绕处也照样预合成，不在章界/书界卡一下。
 */
public final class ReadAloudCursor {

    /** 预合成几句（当前句之外） */
    public static final int PREFETCH = 2;

    private ReadAloudCursor() {}

    /** 读完 flat 之后的下一句；-1＝读完了（循环关时的书末） */
    public static int next(SentenceCoord c, int flat, LoopMode mode) {
        int total = c.total();
        if (total == 0 || flat < 0 || flat >= total) return -1;
        int ch = c.chapterOf(flat);
        if (flat + 1 < c.chapterEnd(ch)) return flat + 1;
        if (mode == LoopMode.CHAPTER) return c.chapterStart(ch);
        if (flat + 1 < total) return flat + 1;
        return mode == LoopMode.BOOK ? 0 : -1;
    }

    /** 当前句之后要预合成的句（按 next 的去向，最多 n 句，不含重复与当前句） */
    public static List<Integer> prefetch(SentenceCoord c, int flat, LoopMode mode, int n) {
        List<Integer> out = new ArrayList<>();
        int f = flat;
        for (int k = 0; k < n; k++) {
            f = next(c, f, mode);
            if (f < 0 || f == flat || out.contains(f)) break;
            out.add(f);
        }
        return out;
    }

    /**
     * 跳章（通知栏/耳机的上一首、下一首在朗读时按章走）：
     * dir&gt;0 到下一个非空章首句，没有返回 -1；dir&lt;0 回本章首句——已在本章首句则到上一个非空章首句。
     */
    public static int jumpChapter(SentenceCoord c, int flat, int dir) {
        int n = c.chapterCount();
        if (n == 0 || c.total() == 0) return -1;
        int ch = c.chapterOf(Math.max(0, Math.min(flat, c.total() - 1)));
        if (dir > 0) {
            for (int k = ch + 1; k < n; k++) {
                if (c.chapterEnd(k) > c.chapterStart(k)) return c.chapterStart(k);
            }
            return -1;
        }
        if (flat > c.chapterStart(ch)) return c.chapterStart(ch);
        for (int k = ch - 1; k >= 0; k--) {
            if (c.chapterEnd(k) > c.chapterStart(k)) return c.chapterStart(k);
        }
        return c.chapterStart(ch);
    }
}
