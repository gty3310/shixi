package com.ti.songdu;

/**
 * 高倍速退档与倍速相关阈值的纯逻辑（v1.50.1，Guild #20）。
 *
 * 背景：部分设备/输出（尤其蓝牙）不收太高的倍速——安卓官方文档：
 * AudioTrack 缓冲必须大于「倍速 × 最小缓冲」，不够时 setPlaybackParams
 * 会被拒绝。旧写法先设倍速再开播，一被拒播放器就进出错状态且异常被吞，
 * 表现为 7、8 倍播不出、播完不接着播。本类只管两件纯计算的事：
 * 退档阶梯（按滑杆刻度逐档往下试）与跟读容差（跟着倍速走）。
 * 不碰遍数记账。
 */
public final class SpeedFallback {

    private SpeedFallback() {
    }

    /**
     * 从 tried 往下退一档（刻度表 SpeedControl.TICKS）。
     * tried 不是刻度值时，退到小于它的最大刻度；已到最低刻度返回 0（无档可退）。
     * want 参数保留给调用方语义（退档不得高于用户所选），当前实现只看 tried。
     */
    public static float stepDown(float want, float tried) {
        float best = 0;
        for (float tick : SpeedControl.TICKS) {
            if (tick < tried - 0.001f && tick <= want + 0.001f) best = tick;
        }
        return best;
    }

    /**
     * 跟读 watcher 的越界容差（ms）：轮询一拍 50ms 走过的音频是 50×倍速 ms，
     * 容差必须大于它再加余量，否则高倍速下正常推进会被误判成外部 seek、
     * 滑过该停的段。下限沿用旧值 300ms（6 倍及以下与旧行为一致）。
     */
    public static long followToleranceMs(float speed) {
        long need = Math.round(50.0 * speed) + 150;
        return Math.max(300, need);
    }
}
