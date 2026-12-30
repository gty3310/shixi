package com.ti.songdu;

/**
 * 起播与定速的唯一编排（纯逻辑、无 Android 依赖，桌面 harness 直驱本类）。
 *
 * 系统给播放器的出声缓冲大小有限，倍速越高需要的缓冲越大，不够就拒绝这个倍速。
 * 两次踩坑：先设倍速再开播而不处理出错（7、8 倍没声音、不接着播）；改成先按 1 倍
 * 开通道再提速（推断：缓冲按开通道时的速度留，能放的最高速度反而变低）。
 *
 * 现在的走法（推断尚未真机坐实）：
 *  - 新装载的播放器直接按要放的速度开通道；看到位置真的在走才算收下；
 *  - 开不起来（异步报错、卡住或设置当场被拒）就记下「这个速度不行」，重装后在
 *    「开成过的」与「不行的」之间对半找，找到相差不超过 {@link #STEP} 倍的最高速度；
 *    找的过程静音，找到后从起点出声；结果记住，下一篇直接按它开；
 *  - 通道已开（暂停后继续、改速）：直接定速；被拒不在旧通道上退档，而是重开通道；
 *  - 用户重新选速度、或换了出声设备时忘掉学到的上限。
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
        /** 倍速落定：got 小于 want 表示系统不收、最高只能放到 got */
        void onSettled(float want, float got);

        /**
         * 要换一条声音通道：请重装播放器、停到 posMs 后再调 {@link #begin}。
         * 不能重装返回 false，就按当前这条通道接着放。
         */
        boolean onReopen(long posMs);

        /** 开播失败（开不了、或位置一直不走）。播放器不可再用，须重装 */
        void onFailed(String why);
    }

    /** 找最高速度的精度 */
    public static final float STEP = 0.1f;
    public static final long TICK_MS = 30;
    /** 开播后这么久位置都不走，算没开起来 */
    public static final long STUCK_MS = 4000;
    /** 两次出错隔得比这久，算各自独立，重试次数重新数 */
    static final long RETRY_WINDOW_MS = 30_000;
    private static final int MAX_RETRY = 3;
    /** 相邻两次读数差得比这多是跳转，不算「在走」 */
    private static final long MAX_STEP_MS = 4000;
    private static final float EPS = 0.005f;
    private static final float NONE = Float.MAX_VALUE;

    private final Ops ops;
    private final Listener listener;

    private boolean confirming;
    private float want = 1f;
    /** 开通道成功过的最高速度，0＝还没有 */
    private float good = 0f;
    /** 开通道失败过的最低速度，{@link #NONE}＝没失败过 */
    private float bad = NONE;
    private float attempted = 1f;
    /** 装载后还没开过播：此时设速度就是开通道 */
    private boolean fresh = true;
    /** 这次开通道还没见到位置在走；此时出错算「这个速度开不起来」 */
    private boolean opening;
    /** 静音找速度中 */
    private boolean muted;
    private boolean stuck;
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
        confirming = false;
        muted = false;
        fresh = true;
    }

    /** 忘掉学到的上限：用户重新选了速度，或换了出声设备 */
    public void forgetLimit() {
        good = 0f;
        bad = NONE;
    }

    /** 用户要 want 时真正在放（或正在试）的速度 */
    public float effective(float want) {
        if (bad == NONE) return want;
        return Math.min(want, good > 0 && !muted ? good : attempted);
    }

    /** 静音找速度中：此刻的位置不是用户听到的，各监测都不该看 */
    public boolean isWarming() { return muted; }

    /** 还需要继续 tick */
    public boolean isActive() { return confirming; }

    public long startPos() { return startPos; }

    /** 从 posMs 起播（播放器须已就位在 posMs） */
    public void begin(float want, long posMs, long now) {
        this.want = want;
        startPos = posMs;
        stuck = false;
        if (fresh) {
            open(now);
            return;
        }
        ops.setMuted(false);
        muted = false;
        if (!applyOnOpenChannel(posMs)) return;
        enter(now);
        if (!ops.start()) fail("start");
    }

    /** 播放中改速：当场定速；这条通道收不下就重开通道 */
    public void changeSpeed(float want) {
        this.want = want;
        long p = opening || muted ? startPos : ops.positionMs();
        if (p < 0) p = startPos;
        if (opening || muted) {
            if (listener.onReopen(p)) {
                opening = false;
                confirming = false;
                return;
            }
        }
        applyOnOpenChannel(p);
    }

    /** 开播以外的动作（回绕、改速重启）之后，也要确认位置真的在走 */
    public void watch(long posMs, long now) {
        if (muted || opening) return;
        startPos = posMs;
        enter(now);
    }

    /** 用户拖动进度 */
    public void onSeek(long posMs, long now) {
        startPos = posMs;
        if (confirming) enter(now);
    }

    /** 暂停、停止、播完：放下手上的确认。静音找到一半要退回起点、恢复音量 */
    public void cancel() {
        if (muted) {
            ops.seekTo(startPos);
            ops.setMuted(false);
            muted = false;
        }
        confirming = false;
    }

    public void tick(long now) {
        if (!confirming) return;
        long p = ops.positionMs();
        if (p >= 0) {
            if (lastPos >= 0 && p > lastPos && p - lastPos <= MAX_STEP_MS) moves++;
            lastPos = p;
        }
        if (moves >= 2) {
            confirming = false;
            if (opening) opened(now);
            return;
        }
        if (now >= deadline) {
            stuck = true;
            fail("stuck");
        }
    }

    /**
     * 播放器死了。返回 true 表示值得重装再试，false 表示该停下告诉用户。
     * 开通道时死的记作「这个速度不行」；已经放起来后死的，第一次原速重试，
     * 再死才当成速度的问题。1 倍都开不起来说明与倍速无关。
     *
     * @param speedRelated false＝与倍速无关（如系统媒体服务重启），不降速
     */
    public boolean onError(boolean speedRelated, long now) {
        if (now - lastErrorAt > RETRY_WINDOW_MS) retries = 0;
        lastErrorAt = now;
        boolean evidence = speedRelated && (opening || retries > 0);
        boolean wasStuck = stuck;
        stuck = false;
        opening = false;
        onLoad();
        boolean narrowed = false;
        if (evidence) {
            if (attempted > 1f + EPS) {
                narrowed = attempted < bad - EPS;
                bad = Math.min(bad, attempted);
                if (good >= bad - EPS) good = 0f;
            } else {
                // 1 倍也开不起来：不再重新往上找，原地有限次重试
                good = 0f;
                bad = 1f;
            }
        }
        // 范围在缩小的报错是在找速度，不占重试次数；卡住每次要等几秒，照占
        if (narrowed && !wasStuck) return true;
        if (retries >= MAX_RETRY) {
            retries = 0;
            forgetLimit();
            return false;
        }
        retries++;
        return true;
    }

    /** 下一次开通道用什么速度：没失败过就用 want，否则在开成过的与不行的之间取中 */
    private float candidate() {
        if (bad == NONE || want <= good || want < bad - EPS) return want;
        float lo = Math.max(good, 1f);
        if (bad - lo <= STEP + EPS) return lo;
        float mid = Math.round((lo + bad) * 5f) / 10f;
        if (mid >= bad - EPS) mid = bad - STEP;
        return mid <= lo + EPS ? lo : mid;
    }

    /** 范围还没缩到 STEP 以内 */
    private boolean searching() {
        return bad != NONE && want >= bad - EPS && bad - Math.max(good, 1f) > STEP + EPS;
    }

    /** 在新装载的播放器上开通道 */
    private void open(long now) {
        float v;
        while (true) {
            v = candidate();
            muted = searching();
            ops.setMuted(muted);
            attempted = v;
            if (ops.applySpeed(v) > 0 || v <= 1f + EPS) break;
            bad = v;
            if (good >= bad - EPS) good = 0f;
        }
        fresh = false;
        opening = true;
        enter(now);
        if (!ops.start()) fail("start");
    }

    /** 通道开起来了：还能往上找就重开，否则从起点出声、报落定 */
    private void opened(long now) {
        opening = false;
        good = Math.max(good, attempted);
        if (muted) {
            if (candidate() > attempted + EPS && listener.onReopen(startPos)) return;
            ops.seekTo(startPos);
            ops.setMuted(false);
            muted = false;
            enter(now);
        }
        listener.onSettled(want, attempted);
    }

    /** 在已开的通道上定速。返回 false＝收不下且已要求重开，本次别再往下做 */
    private boolean applyOnOpenChannel(long posMs) {
        float v = effective(want);
        if (ops.applySpeed(v) > 0) {
            attempted = v;
            listener.onSettled(want, v);
            return true;
        }
        return !listener.onReopen(posMs);
    }

    private void enter(long now) {
        confirming = true;
        lastPos = -1;
        moves = 0;
        deadline = now + STUCK_MS;
    }

    private void fail(String why) {
        if (muted) ops.setMuted(false);
        muted = false;
        confirming = false;
        listener.onFailed(why);
    }
}
