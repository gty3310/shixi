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
 *  - 通道已开时设过高的倍速 → 设置被拒，仍按原速走。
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
        boolean seekReopens; // 有的机型 seek 会重开通道：提速后回起点这一步也可能被拒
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

        void pause() { st.cancel(); started = false; playing = false; }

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
                if (started && !dead) {
                    if (!open) {
                        if (openAt < 0) openAt = now + OPEN_MS;
                        if (now >= openAt) {
                            if (speed > limit) { die(); continue; }
                            open = true;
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
            if (open && v > limit) return -1;
            speed = v;
            return v;
        }
        @Override public void setMuted(boolean m) { muted = m; }
        @Override public long positionMs() { return dead ? -1 : (long) pos; }
        @Override public void seekTo(long ms) { pos = ms; if (seekReopens) { open = false; openAt = -1; } }
        @Override public void onSettled(float want, float got) { if (got < want) notices++; }
        @Override public void onFailed(String why) { lastFail = why; die(); }

        boolean ok() { return playing && started && open && !dead && !muted; }
    }

    static void starter() {
        for (float want : new float[]{5, 6, 7, 8}) {
            Rig r = new Rig(20);
            r.play(want, 1000);
            r.run(600);
            check(want + "x 手机收得下：按原样放、只装一次", r.ok() && r.speed == want && r.loads == 1 && r.notices == 0);
            check(want + "x 从起点出声，没有丢开头（起声位置 " + (long) r.audiblePos + "）",
                    r.audiblePos >= 1000 && r.audiblePos <= 1000 + 10 * want + 1);
        }
        for (float cap : new float[]{6.5f, 5.2f, 3.1f, 1.85f, 1.0f}) {
            Rig r = new Rig(cap);
            r.play(8, 0);
            r.run(1500);
            float expect = 1f;
            for (float t : SpeedControl.TICKS) if (t <= cap && t > expect) expect = t;
            check("8x、手机上限 " + cap + "x：退到 " + expect + "x 有声、播放器没死过",
                    r.ok() && r.speed == expect && r.loads == 1 && r.gaveUp == 0 && r.notices == 1);
            check("  用户选的 8x 不改，实际速度报 " + expect, r.want == 8 && r.st.effective(8) == expect);
            int n = r.notices;
            r.play(8, 0); r.run(1500); // 接下一篇
            check("  接下一篇照样出声，不再一档档撞", r.ok() && r.speed == expect && r.loads == 2 && r.notices == n + 1);
        }
        {
            Rig r = new Rig(6.5f);
            r.play(8, 0); r.run(1500);
            r.limit = 20;
            r.st.forgetLimit();
            r.play(8, 0); r.run(1500);
            check("换了出声设备后按用户选的重试，恢复 8x", r.ok() && r.speed == 8);
        }
        {
            Rig r = new Rig(6.5f);
            r.play(2, 0); r.run(1000);
            r.st.forgetLimit(); r.want = 7; r.st.changeSpeed(7); r.run(500);
            check("2x 播着拨到 7x：退到 6x 继续响", r.ok() && r.speed == 6 && r.loads == 1);
            r.pause(); r.run(300); r.resume(); r.run(300);
            check("暂停再播：通道已开，不再静音预热", r.ok() && r.speed == 6 && r.loads == 1);
        }
        {
            Rig r = new Rig(1.85f); // 2x 直接起播也会被拒的机器
            r.play(2, 500); r.run(2000);
            check("2x 直接起播被拒：自动重装、低一档有声、从原处接", r.ok() && r.speed <= 1.85f && r.speed >= 1f
                    && r.loads == 2 && r.audiblePos >= 500);
        }
        {
            Rig r = new Rig(6.5f); r.seekReopens = true;
            r.play(8, 0); r.run(3000);
            check("回起点会重开通道的机器：也落到收得下的档", r.ok() && r.speed <= 6.5f && r.gaveUp == 0);
        }
        {
            Rig r = new Rig(20); r.silentDead = true;
            r.play(8, 0); r.run(60_000);
            check("一直不走也不报错：有限次重试后明说停下，不假装在播",
                    !r.playing && r.gaveUp == 1 && r.loads <= 5 && r.lastFail.equals("stuck"));
        }
        {
            Rig r = new Rig(20);
            r.play(8, 40_000); r.run(60); // 预热到一半
            check("预热中位置不给监测看", r.st.isWarming() && r.muted);
            r.pause();
            check("预热中暂停：回到起点、音量复原", r.pos == 40_000 && !r.muted && !r.st.isActive());
        }
        {
            Rig r = new Rig(20);
            r.play(1, 0);
            check("常用低倍速直接开播，不预热、不静音", !r.st.isWarming() && !r.muted && r.speed == 1);
        }
        // 随机：任意上限、任意目标、任意暂停/改速，最后总要么在响、要么明确停下
        Random rnd = new Random(20261228);
        boolean all = true;
        for (int i = 0; i < 3000 && all; i++) {
            Rig r = new Rig(1f + rnd.nextFloat() * 9f);
            r.seekReopens = rnd.nextBoolean();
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
            r.run(3000);
            all = (r.ok() && r.speed <= r.limit && !r.st.isActive()) || r.gaveUp > 0;
            if (!all) System.out.println("    反例 #" + i + " limit=" + r.limit + " speed=" + r.speed + " want=" + r.want);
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
