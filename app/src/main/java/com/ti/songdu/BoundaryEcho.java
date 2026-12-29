package com.ti.songdu;

/**
 * 章界动作之后的「播完」该怎么认（纯逻辑、无 Android 依赖，桌面 harness 直驱本类）。
 *
 * 章采样越过章尾时已经记过账、也决定了去向（回绕，或停下／先念注）。如果音频恰好
 * 也在这时播完，播完回调随后才到，它是同一遍的回声：不能再记，也不能再决定去向。
 * 旧代码用「1200 毫秒之内」认回声，有两处错：
 *  - 认出回声就丢掉。可播完意味着播放器已经停了，回绕那一下 seek 不会让它重新响，
 *    丢掉唯一的信号就停在那里没声音，界面还显示在播；
 *  - 1200 毫秒是真实时间，8 倍速时等于 9.6 秒音频，短章的下一遍会被当成回声。
 *
 * 改认「新的一遍有没有真的放起来」：回绕后看到位置从章首往前走了，回声期就结束，
 * 之后的播完是新一遍的；还没走起来就收到播完，是回声，而且播放器停了，要重新放。
 */
public final class BoundaryEcho {

    public enum Verdict {
        /** 正常的整轨播完，照常记账、决定去向 */
        REAL,
        /** 回声，且播放器已停：从回绕落点重新放，不记账 */
        REPLAY,
        /** 回声，本来就要停着（停在章尾、正在念注）：什么都不做 */
        IGNORE
    }

    /** 走出落点这么远才算真的在放：大于 seek 落点的零头，小于 1 倍速一次采样 */
    static final long PROGRESS_MS = 120;

    private static final int NONE = 0;
    private static final int WRAPPED = 1;
    private static final int HELD = 2;

    private int state = NONE;
    private long from;
    private long to;

    /** 已回绕到 fromMs，本章章尾在 toMs */
    public void wrapped(long fromMs, long toMs) {
        state = WRAPPED;
        from = fromMs;
        to = toMs;
    }

    /** 已停在章尾，或章界动作押后到念注之后 */
    public void held() { state = HELD; }

    /** 装载、用户拖动、重新开播：之前的章界动作翻篇 */
    public void clear() { state = NONE; }

    /** 播放中的一次采样 */
    public void onSample(long posMs) {
        if (state == WRAPPED && posMs >= from + PROGRESS_MS && posMs < to) state = NONE;
    }

    public Verdict onCompletion() {
        int s = state;
        state = NONE;
        return s == WRAPPED ? Verdict.REPLAY : s == HELD ? Verdict.IGNORE : Verdict.REAL;
    }
}
