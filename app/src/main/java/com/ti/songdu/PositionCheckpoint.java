package com.ti.songdu;

/**
 * v1.40.0 播放位置周期落盘的节流判定（纯逻辑、无 Android 依赖，桌面 harness 直驱）。
 *
 * 位置原本只在暂停/切曲/停止/服务销毁时落盘：进程被系统杀掉或重启手机时，
 * 若没走过这些路径，待播位置就回退到上次落盘点（可能差一整段）。播放中由
 * chapterStep 的 250ms 拍来问本类：距上次落盘 ≥5 秒、且位置变化 >1 秒，
 * 才再落一次——被杀最多丢 5 秒进度。
 *
 * 本类只回答「要不要落」，不碰任何存储：落盘仍走 PlayerService 的
 * saveCurrentPosition 唯一写路径，落完由那边回调用 markSaved 对齐基线。
 */
public final class PositionCheckpoint {

    public static final long MIN_INTERVAL_MS = 5000;
    public static final long MIN_DELTA_MS = 1000;

    private long lastSavedPos = -1;
    private long lastSavedAtMs = -1;

    /** 播放中的一个位置样本（墙钟毫秒由调用方给）。返回 true 表示该落盘了。 */
    public boolean shouldSave(long posMs, long nowMs) {
        if (lastSavedAtMs < 0) return true;
        if (nowMs - lastSavedAtMs < MIN_INTERVAL_MS) return false;
        return Math.abs(posMs - lastSavedPos) > MIN_DELTA_MS;
    }

    /** 任何一次落盘（周期/暂停/切曲/停止……）之后调用，把节流基线对齐到最新位置。 */
    public void markSaved(long posMs, long nowMs) {
        lastSavedPos = posMs;
        lastSavedAtMs = nowMs;
    }

    /** 换曲/新装载：基线清零，新曲目的第一个播放样本即触发一次落盘。 */
    public void reset() {
        lastSavedPos = -1;
        lastSavedAtMs = -1;
    }
}
