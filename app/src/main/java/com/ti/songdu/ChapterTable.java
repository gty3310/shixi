package com.ti.songdu;

import java.util.ArrayList;
import java.util.List;

/**
 * 章界表构建（纯逻辑、无 Android 依赖，桌面 harness 直驱本类）。
 *
 * v1.46.1 从 PlayerService.setupChapterMonitor 抽出。此前建表逻辑埋在服务里
 * 测不到、坏了也无声：内容包匹配不到、章无时间轴、建表抛异常，三种坏法在
 * 界面上的表现完全一样（播完不记遍），用户与维护者都无从分辨。抽成纯类后，
 * 集成 harness 能拿真实书包驱动「建表→PassMonitor 判定→落账」全程；
 * 建表的取舍也从此有据可查：
 *
 * 1、不丢章：旧实现把「整章无有声句」的章直接跳过，表内下标与书章下标从此
 *    错位，后面各章的遍数会记到别人头上（现行三书书包暂无此章，属潜伏雷）。
 *    新实现保留全部章：无时间轴的章给一个零宽占位（贴在上一章章尾），
 *    位置判定永远选不中它、不会误记，但下标与书章恒对齐；这类章记入
 *    untimedChapters 供诊断明示。
 * 2、末句门数据钳制：末句起点若落在章界之外（脏数据），旧实现会让末句门
 *    永久锁死、这一章怎么听都不记。新实现把这类章的末句起点回落为 -1
 *    （该章回 v1.40 前的旧口径：只看是否从章身听进来），记入
 *    lsFallbackChapters 供诊断明示。
 * 3、全章无时间轴 ⇒ empty=true，调用方按「无内容包」处理（与旧口径一致）。
 */
public final class ChapterTable {

    /** 一章的句子时间轴输入（内容包原始口径，未缩放）。 */
    public static final class ChapterIn {
        public final long[] startMs;
        public final long[] endMs;
        public final boolean[] noAudio;

        public ChapterIn(long[] startMs, long[] endMs, boolean[] noAudio) {
            this.startMs = startMs;
            this.endMs = endMs;
            this.noAudio = noAudio;
        }
    }

    /** 与书章同序、同长的章界（已按 scale 换算到曲目实际时长口径）。 */
    public final long[] starts;
    public final long[] ends;
    /** 每章末句（最后一个有声句）起点；-1＝无末句数据（回落旧口径）。 */
    public final long[] lastStarts;
    /** 整章无有声句的章下标（零宽占位，不会记遍）。 */
    public final int[] untimedChapters;
    /** 末句起点异常、已回落 -1 的章下标。 */
    public final int[] lsFallbackChapters;
    /** 全部章都无时间轴（调用方按无表处理）。 */
    public final boolean empty;

    private ChapterTable(long[] starts, long[] ends, long[] lastStarts,
                         int[] untimedChapters, int[] lsFallbackChapters, boolean empty) {
        this.starts = starts;
        this.ends = ends;
        this.lastStarts = lastStarts;
        this.untimedChapters = untimedChapters;
        this.lsFallbackChapters = lsFallbackChapters;
        this.empty = empty;
    }

    public static ChapterTable build(List<ChapterIn> chapters, double scale) {
        int n = chapters == null ? 0 : chapters.size();
        long[] starts = new long[n];
        long[] ends = new long[n];
        long[] lastStarts = new long[n];
        List<Integer> untimed = new ArrayList<>();
        List<Integer> lsFallback = new ArrayList<>();
        long prevEnd = 0;
        int timed = 0;
        for (int i = 0; i < n; i++) {
            ChapterIn ch = chapters.get(i);
            long st = -1, en = -1, ls = -1;
            if (ch != null && ch.startMs != null) {
                int m = ch.startMs.length;
                for (int k = 0; k < m; k++) {
                    boolean noAud = ch.noAudio != null && k < ch.noAudio.length && ch.noAudio[k];
                    long s = ch.startMs[k];
                    if (noAud || s < 0) continue;
                    if (st < 0) st = s;
                    long e = (ch.endMs != null && k < ch.endMs.length) ? ch.endMs[k] : -1;
                    if (e > en) en = e;
                    ls = s; // 句序即读序：最后一个有声句的起点就是末句起点
                }
            }
            if (st < 0 || en <= st) {
                // 整章无可用时间轴：零宽占位贴上一章章尾，下标不错位、永不误记
                starts[i] = prevEnd;
                ends[i] = prevEnd;
                lastStarts[i] = -1;
                untimed.add(i);
                continue;
            }
            long sSt = Math.round(st * scale);
            long sEn = Math.round(en * scale);
            long sLs = ls < 0 ? -1 : Math.round(ls * scale);
            if (sLs >= 0 && (sLs < sSt || sLs >= sEn)) {
                // 末句起点越出章界（脏数据）：回落旧口径，别让末句门锁死整章
                sLs = -1;
                lsFallback.add(i);
            }
            starts[i] = sSt;
            ends[i] = sEn;
            lastStarts[i] = sLs;
            prevEnd = sEn;
            timed++;
        }
        return new ChapterTable(starts, ends, lastStarts,
                toArray(untimed), toArray(lsFallback), timed == 0);
    }

    private static int[] toArray(List<Integer> v) {
        int[] out = new int[v.size()];
        for (int i = 0; i < v.size(); i++) out[i] = v.get(i);
        return out;
    }
}
