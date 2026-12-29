package com.ti.songdu;

/**
 * 起播与定速的唯一编排（纯逻辑、无 Android 依赖，桌面 harness 直驱本类）。
 *
 * 病灶（7、8 倍速播不出、播完不接着播）：系统给播放器的出声缓冲大小有限，倍速越高
 * 需要的缓冲越大，不够就拒绝这个倍速。旧代码每条起播路都是「先设倍速、再开播」，
 * 此时声音通道还没开，倍速被带进开通道那一步，一被拒整个播放器就进出错状态；
 * 异常又全被吞掉。于是没声音、没提示，下一篇走同一条路，也接不上。
 *
 * 本类把起播收成一条路：
 *  - 通道没开过、又要高倍速：先静音按 1 倍开播，看到位置真的在走（通道已开）再提速，
 *    回到起点、恢复音量；此时再被拒只是「这次没改成」，播放器还活着；
 *  - 通道已开（暂停后继续、改速）：直接定速开播；常用低倍速也走这条，不多等；
 *  - 被拒就按刻度往下退，退到收下为止；退过的上限记住，免得每一篇都撞一次。
 *    用户重新选速度、或换了出声设备时忘掉上限重试；
 *  - 不管走哪条，开播后都要看到位置在走才算成功；一直不走就报失败，由调用方重装。
 *
 * 用户选的倍速从不被本类改写：want 是用户要的，{@link #effective} 是真正在放的。
 */
public final class PlaybackStarter {

    /** 播放器原语：只碰播放器本身，不带上层语义 */
    public interface Ops {
        /** 开播；抛异常返回 false */
        boolean start();

        /** 设倍速并读回实际值；被拒返回 -1。播放器仍按原来的速度走 */
        float applySpeed(float v);

        void setMuted(boolean muted);

        /** 当前位置；读不到返回 -1 */
        long positionMs();

        void seekTo(long posMs);
    }

    public interface Listener {
        /** 倍速落定：got 小于 want 表示系统不收、已退到 got */
        void onSettled(float want, float got);

        /** 开播失败（开不了、或位置一直不走）。播放器不可再用，须重装 */
        void onFailed(String why);
    }

    /** 不高于它就直接定速开播：日常听读的速度，不为它多等一拍 */
    public static final float DIRECT_MAX = 2.0f;
    public static final long TICK_MS = 30;
    /** 开播后这么久位置都不走，算没开起来 */
    public static final long STUCK_MS = 4000;
    /** 两次出错隔得比这久，算各自独立，重试次数重新数 */
    static final long RETRY_WINDOW_MS = 30_000;
    private static final int MAX_RETRY = 3;
    /** 相邻两次读数差得比这多是跳转，不算「在走」 */
    private static final long MAX_STEP_MS = 4000;

    private static final int IDLE = 0;
    private static final int WARM = 1;
    private static final int CONFIRM = 2;

    private final Ops ops;
    private final Listener listener;

    private int phase = IDLE;
    private float want = 1f;
    private float limit = Float.MAX_VALUE;
    private float attempted = 1f;
    private boolean channelOpen;
    private boolean forceWarm;
    private long startPos;
    private long lastPos = -1;
    private int moves;
    private long deadline;
    private int retries;
    private long lastErrorAt = Long.MIN_VALUE / 2;

    public PlaybackStarter(Ops ops, Listener listener) {
        this.ops = ops;
        this.listener = listener;
    }

    /** 换了一次装载：通道要重新开 */
    public void onLoad() {
        phase = IDLE;
        channelOpen = false;
    }

    /** 忘掉退过的上限：用户重新选了速度，或换了出声设备 */
    public void forgetLimit() {
        limit = Float.MAX_VALUE;
        forceWarm = false;
    }

    /** 用户要 want 时真正会放的速度 */
    public float effective(float want) {
        return Math.min(want, limit);
    }

    /** 静音预热中：此刻的位置不是用户听到的，各监测都不该看 */
    public boolean isWarming() { return phase == WARM; }

    /** 还需要继续 tick */
    public boolean isActive() { return phase != IDLE; }

    public long startPos() { return startPos; }

    /** 从 posMs 起播（播放器须已就位在 posMs） */
    public void begin(float want, long posMs, long now) {
        this.want = want;
        startPos = posMs;
        float target = effective(want);
        if (!channelOpen && (forceWarm || target > DIRECT_MAX)) {
            attempted = 1f;
            ops.setMuted(true);
            enter(WARM, now);
        } else {
            ops.setMuted(false);
            settle();
            enter(CONFIRM, now);
        }
        if (!ops.start()) fail("start");
    }

    /** 播放中改速：立刻定速（被拒自动退），不重新开播 */
    public void changeSpeed(float want) {
        this.want = want;
        if (phase != WARM) settle();
    }

    /** 开播以外的动作（回绕、改速重启）之后，也要确认位置真的在走 */
    public void watch(long posMs, long now) {
        if (phase == WARM) return;
        startPos = posMs;
        enter(CONFIRM, now);
    }

    /** 用户拖动进度 */
    public void onSeek(long posMs, long now) {
        startPos = posMs;
        if (phase != IDLE) enter(phase, now);
    }

    /** 暂停、停止、播完：放下手上的确认。预热到一半要退回起点、恢复音量 */
    public void cancel() {
        if (phase == WARM) {
            ops.seekTo(startPos);
            ops.setMuted(false);
        }
        phase = IDLE;
    }

    public void tick(long now) {
        if (phase == IDLE) return;
        long p = ops.positionMs();
        if (p >= 0) {
            if (lastPos >= 0 && p > lastPos && p - lastPos <= MAX_STEP_MS) moves++;
            lastPos = p;
        }
        if (moves >= 2) {
            channelOpen = true;
            if (phase == WARM) {
                phase = CONFIRM;
                settle();
                ops.seekTo(startPos);
                ops.setMuted(false);
                enter(CONFIRM, now);
            } else {
                phase = IDLE;
            }
            return;
        }
        if (now >= deadline) fail("stuck");
    }

    /**
     * 播放器死了。返回 true 表示值得重装再试：每次都换更稳的走法——先低一档，
     * 再不行 2 倍以内，最后 1 倍；都不行才返回 false。
     *
     * @param speedRelated false＝与倍速无关（如系统媒体服务重启），不降速
     */
    public boolean onError(boolean speedRelated, long now) {
        if (now - lastErrorAt > RETRY_WINDOW_MS) retries = 0;
        lastErrorAt = now;
        onLoad();
        if (retries >= MAX_RETRY) {
            retries = 0;
            return false;
        }
        retries++;
        forceWarm = true;
        if (speedRelated) {
            float cap = retries == 1 ? SpeedControl.stepTarget(attempted, -1)
                    : retries == 2 ? DIRECT_MAX : 1f;
            if (attempted > 1f) limit = Math.min(limit, Math.max(1f, cap));
        }
        return true;
    }

    private void enter(int next, long now) {
        phase = next;
        lastPos = -1;
        moves = 0;
        deadline = now + STUCK_MS;
    }

    /** 从目标速度起逐档往下试，收下哪档算哪档；都不收就按 1 倍算 */
    private void settle() {
        float target = effective(want);
        float v = target;
        while (true) {
            attempted = v;
            // 试到 1 倍为止：再慢也不会更容易被收下
            if (ops.applySpeed(v) > 0 || v <= 1f) break;
            v = Math.max(1f, SpeedControl.stepTarget(v, -1));
        }
        if (v < target) limit = v;
        listener.onSettled(want, v);
    }

    private void fail(String why) {
        if (phase == WARM) ops.setMuted(false);
        phase = IDLE;
        listener.onFailed(why);
    }
}
