import com.ti.songdu.BoundaryEcho;
import com.ti.songdu.FollowTiming;
import com.ti.songdu.PlaybackStarter;
import com.ti.songdu.SpeedControl;

import java.util.ArrayList;
import java.util.List;
import java.util.Random;

/**
 * 高倍速起播／出错恢复／回声判定／跟读容差桌面 harness：直驱真实的 PlaybackStarter、
 * BoundaryEcho、FollowTiming。
 *
 * 假播放器照公开的实机日志行事（另一台安卓机，倍速所需缓冲超过系统给的缓冲）：
 *  - 声音通道还没开时带着过高的倍速开播 → 稍后异步报错、播放器作废；
 *  - 通道已开时设过高的倍速 → 设置被拒，仍按原速走；
 *  - （推断，可开关）通道的缓冲按开通道时的速度留，低速开的通道提不到高倍。
 * 它证明「系统拒绝时 App 会怎么走」，不证明某台手机在哪一档拒绝——那要真机日志。
 *
 * 运行：javac --release 8 -encoding UTF-8 -d /tmp/pb -sourcepath app/src/main/java \
 *   tools/playback_harness/PlaybackHarness.java && java -cp /tmp/pb PlaybackHarness
 */
public class PlaybackHarness {

    static int passed = 0, failed = 0;

    static void check(String name, boolean cond) {
        if (cond) { passed++; System.out.println("  PASS " + name); }
        else { failed++; System.out.println("  FAIL " + name); }
    }

    static final long OPEN_MS = 90;

    /** 假播放器＋最小的调用方（出错就按 PlaybackStarter 的意见重装） */
    static final class Rig implements PlaybackStarter.Ops, PlaybackStarter.Listener {
        float limit;
        float headroom = Float.MAX_VALUE; // 已开通道最多能提到 max(开通道速度, headroom)
        float openSpeed = 1f;
        long reopenAt = -1;  // App 里重装是排队执行的
        boolean seekReopens; // 有的机型 seek 会重开通道
        boolean silentDead;  // 开了播却一直不走，也不报错
        long now = 0;
        double pos = 0;
        float speed = 1f;
        boolean started, open, dead, muted;
        long openAt = -1;
        float want;
        boolean playing;
        int loads = 0, gaveUp = 0, notices = 0;
        double heardMuted = 0;
        long audibleAt = -1;
        double audiblePos = -1;
        String lastFail = "";
        final PlaybackStarter st = new PlaybackStarter(this, this);

        Rig(float limit) { this.limit = limit; }

        void load(long at) {
            loads++;
            reopenAt = -1;
            st.onLoad();
            pos = at; speed = 1f; started = false; open = false; dead = false; muted = false; openAt = -1;
        }

        void play(float want, long at) {
            this.want = want;
            load(at);
            playing = true;
            st.begin(want, at, now);
        }

        void resume() { playing = true; st.begin(want, (long) pos, now); }

        void pause() { st.cancel(); started = false; playing = false; reopenAt = -1; }

        void reopen() {
            long at = reopenAt;
            load(at);
            st.begin(want, at, now);
        }

        void die() {
            dead = true;
            playing = false;
            long at = st.isActive() ? st.startPos() : (long) pos;
            if (st.onError(true, now)) { load(at); playing = true; st.begin(want, at, now); }
            else gaveUp++;
        }

        void run(long ms) {
            for (long end = now + ms; now < end; ) {
                now += 10;
                if (reopenAt >= 0 && playing) reopen();
                if (started && !dead) {
                    if (!open) {
                        if (openAt < 0) openAt = now + OPEN_MS;
                        if (now >= openAt) {
                            if (speed > limit) { die(); continue; }
                            open = true;
                            openSpeed = speed;
                        }
                    } else if (!silentDead) {
                        pos += 10 * speed;
                        if (muted) heardMuted += 10; else if (audibleAt < 0) { audibleAt = now; audiblePos = pos; }
                    }
                }
                if (now % 30 == 0) st.tick(now);
            }
        }

        @Override public boolean start() { if (dead) return false; started = true; return true; }
        @Override public float applySpeed(float v) {
            if (dead) return -1;
            if (open && (v > limit || v > Math.max(openSpeed, headroom))) return -1;
            speed = v;
            return v;
        }
        @Override public void setMuted(boolean m) { muted = m; }
        @Override public long positionMs() { return dead ? -1 : (long) pos; }
        @Override public void seekTo(long ms) { pos = ms; if (seekReopens) { open = false; openAt = -1; } }
        @Override public void onSettled(float want, float got) { if (got < want) notices++; }
        @Override public boolean onReopen(long at) { reopenAt = at; return true; }
        @Override public void onFailed(String why) { lastFail = why; die(); }

        boolean ok() { return playing && started && open && !dead && !muted; }
    }

    static boolean near(float got, float cap) { return got <= cap + 0.001f && got > cap - 0.101f; }

    static void starter() {
        for (float want : new float[]{4.32f, 5, 6, 7, 8, 10}) {
            Rig r = new Rig(20);
            r.play(want, 1000);
            r.run(600);
            check(want + "x 手机收得下：按原样放、只装一次", r.ok() && r.speed == want && r.loads == 1 && r.notices == 0);
            check(want + "x 从起点出声，没有丢开头（起声位置 " + (long) r.audiblePos + "）",
                    r.audiblePos >= 1000 && r.audiblePos <= 1000 + 10 * want + 1);
        }
        for (float[] c : new float[][]{{8, 6.5f}, {8, 5.2f}, {10, 3.75f}, {4.32f, 3.75f}, {4.32f, 4.25f},
                {8, 1.85f}, {2, 1.85f}, {8, 1.0f}}) {
            float want = c[0], cap = c[1];
            Rig r = new Rig(cap);
            r.headroom = 2f;
            r.play(want, 500);
            r.run(5000);
            float got = r.speed;
            check(want + "x、手机上限 " + cap + "x：停在 " + got + "x 有声（装载 " + r.loads + " 次）",
                    r.ok() && near(got, cap) && r.gaveUp == 0 && r.notices == 1 && r.loads <= 12
                            && r.audiblePos >= 500 && r.audiblePos <= 500 + 10 * got + 1);
            check("  用户选的 " + want + "x 不改，实际速度报 " + got, r.want == want && r.st.effective(want) == got);
            int n = r.loads;
            r.play(want, 0); r.run(1500); // 接下一篇
            check("  接下一篇直接按它开，不再找", r.ok() && r.speed == got && r.loads == n + 1);
        }
        {
            Rig r = new Rig(6.5f);
            r.play(8, 0); r.run(5000);
            r.limit = 20;
            r.st.forgetLimit();
            r.play(8, 0); r.run(1500);
            check("换了出声设备后按用户选的重试，恢复 8x", r.ok() && r.speed == 8);
        }
        {
            Rig r = new Rig(20); r.headroom = 2f;
            r.play(1, 0); r.run(1000);
            r.st.forgetLimit(); r.want = 5; r.st.changeSpeed(5); r.run(1000);
            check("1x 播着拨到 5x：这条通道提不上去就重开通道，真到 5x", r.ok() && r.speed == 5 && r.loads == 2);
            int n = r.loads;
            r.pause(); r.run(300); r.resume(); r.run(300);
            check("暂停再播：接着用这条通道", r.ok() && r.speed == 5 && r.loads == n);
            r.pause(); r.st.forgetLimit(); r.want = 8; r.resume(); r.run(1000);
            check("暂停时改到 8x 再播：重开通道到 8x", r.ok() && r.speed == 8 && r.loads == n + 1);
        }
        {
            Rig r = new Rig(6.5f);
            r.play(2, 0); r.run(1000);
            r.st.forgetLimit(); r.want = 7; r.st.changeSpeed(7); r.run(5000);
            check("2x 播着拨到 7x、上限 6.5x：停在 " + r.speed + "x", r.ok() && near(r.speed, 6.5f));
        }
        {
            Rig r = new Rig(3f);
            r.play(8, 40_000); r.run(400);
            check("找速度时静音、位置不给监测看", r.st.isWarming() && r.muted);
            r.pause();
            check("找到一半暂停：回到起点、音量复原", r.pos == 40_000 && !r.muted && !r.st.isActive());
            r.resume(); r.run(3000);
            check("  再播照样出声", r.ok() && r.speed <= 3f);
        }
        {
            Rig r = new Rig(20);
            r.play(5, 0); r.run(1000);
            r.die(); r.run(1000);
            check("放着放着出一次错：原速重装，不降速", r.ok() && r.speed == 5 && r.loads == 2);
        }
        {
            Rig r = new Rig(6.5f); r.seekReopens = true;
            r.play(8, 0); r.run(8000);
            check("回起点会重开通道的机器：也落到收得下的速度", r.ok() && r.speed <= 6.5f && r.gaveUp == 0);
        }
        {
            Rig r = new Rig(0.1f); // 什么速度都开不起来
            r.play(8, 0); r.run(30_000);
            check("和倍速无关的打不开：有限次后停下（装载 " + r.loads + " 次）",
                    !r.playing && r.gaveUp == 1 && r.loads <= 14);
        }
        {
            Rig r = new Rig(20); r.silentDead = true;
            r.play(8, 0); r.run(60_000);
            check("一直不走也不报错：有限次重试后明说停下，不假装在播",
                    !r.playing && r.gaveUp == 1 && r.loads <= 5 && r.lastFail.equals("stuck"));
        }
        {
            Rig r = new Rig(20);
            r.play(1, 0);
            check("常用低倍速直接开播，不静音", !r.st.isWarming() && !r.muted && r.speed == 1);
        }
        // 随机：任意上限、任意目标、任意暂停/改速，最后总要么在响、要么明确停下
        Random rnd = new Random(20261228);
        boolean all = true;
        for (int i = 0; i < 3000 && all; i++) {
            Rig r = new Rig(1f + rnd.nextFloat() * 9f);
            r.seekReopens = rnd.nextBoolean();
            if (rnd.nextBoolean()) r.headroom = 2f;
            r.play(SpeedControl.TICKS[rnd.nextInt(SpeedControl.TICKS.length)], rnd.nextInt(100_000));
            for (int k = 0; k < 6; k++) {
                r.run(rnd.nextInt(400));
                switch (rnd.nextInt(4)) {
                    case 0: if (r.playing) r.pause(); break;
                    case 1: if (!r.playing && !r.dead) r.resume(); break;
                    case 2:
                        r.want = SpeedControl.TICKS[rnd.nextInt(SpeedControl.TICKS.length)];
                        r.st.forgetLimit();
                        if (r.playing) r.st.changeSpeed(r.want);
                        break;
                    default: r.st.forgetLimit(); r.play(r.want, rnd.nextInt(100_000));
                }
            }
            if (!r.playing && !r.dead) r.resume();
            r.run(8000);
            all = (r.ok() && r.speed <= r.limit && !r.st.isActive()) || r.gaveUp > 0;
            if (!all) System.out.println("    反例 #" + i + " limit=" + r.limit + " speed=" + r.speed + " want=" + r.want
                    + " playing=" + r.playing + " started=" + r.started + " open=" + r.open + " muted=" + r.muted);
        }
        check("随机 3000 轮：没有一轮是「没声音却显示在播」", all);
    }

    static void echo() {
        BoundaryEcho e = new BoundaryEcho();
        check("没有章界动作：播完就是播完", e.onCompletion() == BoundaryEcho.Verdict.REAL);
        e.wrapped(600_000, 713_890);
        check("回绕后马上播完：重新放，不丢", e.onCompletion() == BoundaryEcho.Verdict.REPLAY);
        check("回声只认一次", e.onCompletion() == BoundaryEcho.Verdict.REAL);
        e.wrapped(600_000, 713_890);
        e.onSample(714_200); // seek 还没生效时的旧读数
        e.onSample(600_000); // 停在落点没走
        check("读到旧位置、停在落点：仍算没放起来", e.onCompletion() == BoundaryEcho.Verdict.REPLAY);
        for (int sp = 1; sp <= 8; sp++) {
            e.wrapped(0, 5_000); // 五秒的短章，8 倍时真实时间只有 0.6 秒
            e.onSample(250L * sp);
            check(sp + "x 五秒短章的下一遍播完：算新的一遍（旧 1200ms 窗在 5x 以上会丢）",
                    e.onCompletion() == BoundaryEcho.Verdict.REAL);
        }
        e.held();
        check("停在章尾／正在念注：不动", e.onCompletion() == BoundaryEcho.Verdict.IGNORE);
        e.held(); e.clear();
        check("重新开播后之前的动作翻篇", e.onCompletion() == BoundaryEcho.Verdict.REAL);
    }

    static void follow() {
        for (float sp : SpeedControl.TICKS) {
            Random r = new Random(7);
            int slipped = 0, slippedOld = 0;
            for (int i = 0; i < 20_000; i++) {
                long stop = 5_000;
                double p = r.nextDouble() * 50 * sp;
                while (p < stop) p += (FollowTiming.TICK_MS + r.nextInt(20)) * sp; // 主线程偶尔迟到 20ms
                if (p > stop + FollowTiming.toleranceMs(sp)) slipped++;
                if (p > stop + 300) slippedOld++;
            }
            check(sp + "x 跟读每段都停（旧口径漏停 " + slippedOld * 100 / 20_000 + "%）", slipped == 0);
        }
        check("1–2 倍容差与旧版一致（300ms）", FollowTiming.toleranceMs(1) == 300 && FollowTiming.toleranceMs(2) == 300);
        check("提前量公式未变", FollowTiming.earlyMs(1) == 50 && FollowTiming.earlyMs(2) == 75 && FollowTiming.earlyMs(3) == 100);
    }

    public static void main(String[] args) {
        System.out.println("起播与恢复"); starter();
        System.out.println("章界回声"); echo();
        System.out.println("跟读"); follow();
        System.out.println("RESULT: " + passed + " passed, " + failed + " failed");
        if (failed > 0) System.exit(1);
    }
}
