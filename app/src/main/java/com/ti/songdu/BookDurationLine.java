package com.ti.songdu;

/**
 * v1.41.0 整本总时长：聚合＋拼串的唯一出处（纯逻辑、无 Android 依赖）。
 *
 * 整本总时长是派生显示值——由各章/节时长随算随显示，不落任何存储
 * （与遍数统计同纪律：只许派生、禁止另存计数/时长副本）。
 *
 * 口径（docs/playback-ux/DESIGN.md 第一节）：
 *  整本总时长 ＝ Σ 各章/节音频时长，再经 DurationFmt.fmtDurationAt
 *  （即 Store.fmtDurationAt 的同一实现）按当前倍速换算。
 * 各章/节时长的来源由调用方按其页面既有口径给出（首页篇行＝Track.
 * durationMs、节行＝节音频范围×内容 scale、篇目页同源），本类只管聚合
 * 与换算，不关心来源。
 *
 * 兜底：零/负时长（缺音频的章）按 0 计、不中断求和；总和为 0（整本无
 * 音频）时 text 返回空串，调用方不显示这一项、不占位。
 *
 * 与语速归一化的衔接：归一化上线后，调用方传入的 speed 改为「用户倍速
 * ×归一化系数」即可，本类与显示层不动——衔接点只在调用方的 speed 来源
 * 一处（见 MainActivity/ChapterListActivity 调用处注释）。
 */
public final class BookDurationLine {

    private BookDurationLine() {}

    /** 整本总时长（原始毫秒）＝Σ各章/节时长；零/负按 0 兜底，null/空数组为 0 */
    public static long totalMs(long[] chapterMs) {
        if (chapterMs == null) return 0;
        long sum = 0;
        for (long ms : chapterMs) {
            if (ms > 0) sum += ms;
        }
        return sum;
    }

    /** 「全书约 X」显示串；整本无可计时长时返回空串（调用方不显示） */
    public static String text(long[] chapterMs, float speed) {
        long total = totalMs(chapterMs);
        if (total <= 0) return "";
        return "全书约 " + DurationFmt.fmtDurationAt(total, speed);
    }
}
