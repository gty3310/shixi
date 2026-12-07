package com.ti.songdu;

/**
 * 导入阅读器第 4 步（DESIGN §3.4）：朗读源的句坐标（纯逻辑，桌面 harness 直驱）。
 *
 * 音频源的坐标是毫秒，朗读源的坐标是句序号。PassMonitor 的判定只有一处、不改，
 * 朗读源只是把坐标换过去：章界＝各章句数的累计，末句起点＝该章第 n−1 句。
 *
 * 为了让 PassMonitor 现成的毫秒口径（章尾区宽 500–2000、改速假回跳 1500 的防抖）
 * 在句坐标下仍然成立，每句占一段固定宽度 {@link #UNIT}（10000）：第 i 句的句首是
 * i×UNIT，句内进度 frac∈[0,1) 落在这一段里。UNIT 大于章尾区上限 2000，章尾区
 * 因而总在末句之内——「听进章尾区」＝末句读到后 20% 之后，与音频的含义一致。
 *
 * 句号是阅读页 Book 的局部句号（导入文档整本即一个 Book，与整本句号相同）。
 */
public final class SentenceCoord {

    public static final long UNIT = 10_000L;

    /** 各章首句的句号；chStart[n] = 总句数 */
    private final int[] chStart;

    /** @param chapterSentenceCounts 各章句数（允许 0：空章是零宽，PassMonitor 会越过它） */
    public SentenceCoord(int[] chapterSentenceCounts) {
        int n = chapterSentenceCounts == null ? 0 : chapterSentenceCounts.length;
        chStart = new int[n + 1];
        for (int i = 0; i < n; i++) {
            chStart[i + 1] = chStart[i] + Math.max(0, chapterSentenceCounts[i]);
        }
    }

    public int chapterCount() { return chStart.length - 1; }

    public int total() { return chStart[chStart.length - 1]; }

    public int chapterStart(int ch) { return chStart[ch]; }

    /** 该章末句之后的句号（不含） */
    public int chapterEnd(int ch) { return chStart[ch + 1]; }

    /** 句号所在章；越界钳到首/末章；没有章返回 -1 */
    public int chapterOf(int flat) {
        int n = chapterCount();
        if (n == 0) return -1;
        for (int i = 0; i < n; i++) if (flat < chStart[i + 1]) return i;
        return n - 1;
    }

    /** 句坐标 → PassMonitor 位置：句首 flat×UNIT，句内进度 frac 钳在 [0,1) */
    public long pos(int flat, double frac) {
        double f = frac < 0 ? 0 : Math.min(frac, 0.9999);
        return flat * UNIT + (long) (f * UNIT);
    }

    /** PassMonitor 位置 → 句号 */
    public int flatOf(long pos) {
        return (int) Math.max(0, pos / UNIT);
    }

    /** 各章起点（PassMonitor.loadTrack 的 startMs） */
    public long[] starts() {
        long[] a = new long[chapterCount()];
        for (int i = 0; i < a.length; i++) a[i] = chStart[i] * UNIT;
        return a;
    }

    /** 各章终点（不含）＝下一章起点 */
    public long[] ends() {
        long[] a = new long[chapterCount()];
        for (int i = 0; i < a.length; i++) a[i] = chStart[i + 1] * UNIT;
        return a;
    }

    /** 各章末句起点（末句门的数据面）；空章为 -1 */
    public long[] lastStarts() {
        long[] a = new long[chapterCount()];
        for (int i = 0; i < a.length; i++) {
            a[i] = chStart[i + 1] > chStart[i] ? (chStart[i + 1] - 1) * UNIT : -1;
        }
        return a;
    }
}
