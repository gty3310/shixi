package com.ti.songdu;

/**
 * 「每 50 毫秒看一次位置」这类判定随倍速换算的唯一出处（纯逻辑，桌面 harness 直驱）。
 * 一拍走过的音频是 50×倍速：写死的毫秒数在低倍速够用，到 7、8 倍就不够了。
 */
public final class FollowTiming {

    public static final long TICK_MS = 50;

    /** 提前量：半拍（25ms×倍速）＋25ms 输出延迟余量（v1.8.6 用户真机实测定的公式） */
    public static long earlyMs(float speed) {
        return Math.round(TICK_MS / 2.0 * speed) + 25;
    }

    /**
     * 过了停止点多远，才算「位置被别处拖走」而不是「这一段播完了」。
     * 正常采样最多越过一拍；再留一拍给主线程偶尔的迟到。旧值固定 300ms，
     * 7 倍一拍就是 350ms，约 14% 的段没停就滑进下一段，8 倍约 25%。
     */
    public static long toleranceMs(float speed) {
        return Math.max(300, Math.round(2.0 * TICK_MS * speed) + 100);
    }

    private FollowTiming() {}
}
