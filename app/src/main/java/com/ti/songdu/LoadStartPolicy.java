package com.ti.songdu;

/**
 * 装载起播位置的唯一裁决（纯逻辑、无 Android 依赖，桌面 harness 直驱）。
 *
 * 口径（2026-12-05 用户亲定，见 docs/playback-ux/TASKLIST-POSITION-FIX.md；
 * 2026-12-07 导入阅读器定稿改为每部书一个位置，仍不记每一章各自的位置）。
 * 任何一次曲目装载，起点只能来自三处、优先级从高到低：
 *   1. 显式指定——点句播放、章级播放、切声续播经 pendingSeek 给出的位置；
 *   2. 续播——冷启恢复（restoreLoad 装回最近一条音频），以及导入阅读器第 3 步起的
 *      用户点播按书续播（PlayerService.playFromUser：本书位置正是这条音频产生的），
 *      回到 BookPosition 的存量位置（每部书一份，DESIGN §2.5，2026-12-07 修订 12-05 口径）；
 *   3. 从头——其余一切装载（连播进下一曲、skip 切曲、本书位置属于别的音频的点播）
 *      一律 0。
 *
 * 两路既有钳制沿用不变：显式位置距结尾留 500ms 余量（防一装载就播完）；
 * 恢复位置若已在结尾 1 秒内，视为上次已听完，回落从头。
 */
public final class LoadStartPolicy {

    /** 显式位置的尾部余量（沿用 v1.4 点句播放口径） */
    public static final long SEEK_TAIL_GUARD_MS = 500;
    /** 恢复位置的近结尾判定（沿用旧普通装载口径） */
    public static final long RESUME_END_GUARD_MS = 1000;

    /**
     * @param hasSeek     本次装载是否带显式位置（pendingSeek 且曲目相符）
     * @param seekMs      显式位置（hasSeek 时有效）
     * @param resumeSaved 本次装载是否为冷启恢复装载（且曲目相符）
     * @param savedMs     全局存量位置（resumeSaved 时有效，已按声音时间轴对账）
     * @param durationMs  本次装载的有效时长；&lt;=0 表示未知，不钳制
     * @return 起播位置（毫秒，&gt;=0）
     */
    public static long decide(boolean hasSeek, long seekMs,
                              boolean resumeSaved, long savedMs,
                              long durationMs) {
        if (hasSeek) {
            long s = Math.max(0, seekMs);
            if (durationMs > 0) {
                s = Math.min(s, Math.max(0, durationMs - SEEK_TAIL_GUARD_MS));
            }
            return s;
        }
        if (resumeSaved) {
            long s = Math.max(0, savedMs);
            if (durationMs > 0 && s >= durationMs - RESUME_END_GUARD_MS) s = 0;
            return s;
        }
        return 0;
    }

    private LoadStartPolicy() {
    }
}
