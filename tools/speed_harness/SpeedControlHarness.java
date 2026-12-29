import com.ti.songdu.SpeedControl;

/**
 * 倍速纯逻辑桌面 harness：直接驱动 App 的 SpeedControl 本体
 * （-sourcepath 指向 App 源码，不另抄一份）。
 * v1.50.0 分段对数版覆盖：锚点精确穿过、刻度表、段内对数（等距等比）、
 * 进度互转与单调性、弱磁吸窗口、－/＋跳格、显示格式。
 * 面板视图层（刻度绘制对齐、拖动手感）不在本 harness 范围，靠真机验。
 * 运行：javac -d <out> -sourcepath app/src/main/java tools/speed_harness/SpeedControlHarness.java
 */
public class SpeedControlHarness {

    static int passed = 0, failed = 0;

    static void check(String name, boolean cond) {
        if (cond) {
            passed++;
            System.out.println("  PASS " + name);
        } else {
            failed++;
            System.out.println("  FAIL " + name);
        }
    }

    static boolean eq(float a, float b) {
        return Math.abs(a - b) < 0.001f;
    }

    static boolean eqd(double a, double b, double tol) {
        return Math.abs(a - b) < tol;
    }

    public static void main(String[] args) {
        int S = SpeedControl.SLIDER_STEPS;

        // 范围与刻度表（用户 2026-12-26 定版：删 1.25 与 2.5）
        check("范围 0.5–10", eq(SpeedControl.MIN, 0.5f) && eq(SpeedControl.MAX, 10.0f));
        check("刻度 12 个", SpeedControl.TICKS.length == 12
                && SpeedControl.TICK_LABELS.length == 12);
        check("刻度无 1.25", !SpeedControl.isTickValue(1.25f));
        check("刻度无 2.5", !SpeedControl.isTickValue(2.5f));
        check("刻度含 0.75/3/8", SpeedControl.isTickValue(0.75f)
                && SpeedControl.isTickValue(3.0f) && SpeedControl.isTickValue(8.0f));
        boolean tickSorted = true;
        for (int i = 1; i < SpeedControl.TICKS.length; i++) {
            if (SpeedControl.TICKS[i] <= SpeedControl.TICKS[i - 1]) tickSorted = false;
        }
        check("刻度递增", tickSorted);

        // 锚点精确穿过：0%=0.5、1/3=1.0、1/2=1.5、2/3=2.0、100%=10
        check("锚 0→0.5", eqd(SpeedControl.posToSpeed(0.0), 0.5, 1e-9));
        check("锚 1/3→1.0", eqd(SpeedControl.posToSpeed(1.0 / 3.0), 1.0, 1e-9));
        check("锚 1/2→1.5", eqd(SpeedControl.posToSpeed(0.5), 1.5, 1e-9));
        check("锚 2/3→2.0", eqd(SpeedControl.posToSpeed(2.0 / 3.0), 2.0, 1e-9));
        check("锚 1→10", eqd(SpeedControl.posToSpeed(1.0), 10.0, 1e-9));
        check("逆锚 1.0→1/3", eqd(SpeedControl.speedToPos(1.0), 1.0 / 3.0, 1e-9));
        check("逆锚 1.5→1/2", eqd(SpeedControl.speedToPos(1.5), 0.5, 1e-9));
        check("逆锚 2.0→2/3", eqd(SpeedControl.speedToPos(2.0), 2.0 / 3.0, 1e-9));

        // 刻度格位（定版位置表）：1.0 在 100 格、1.5 在 150 格、2.0 在 200 格
        check("SLIDER_STEPS=300", S == 300);
        check("tickProgress(1.0)=100", SpeedControl.tickProgress(1.0f) == 100);
        check("tickProgress(1.5)=150", SpeedControl.tickProgress(1.5f) == 150);
        check("tickProgress(2.0)=200", SpeedControl.tickProgress(2.0f) == 200);
        check("tickProgress(0.5)=0", SpeedControl.tickProgress(0.5f) == 0);
        check("tickProgress(10)=300", SpeedControl.tickProgress(10.0f) == 300);
        // 2.5 已删档，但其曲线位置可由 posToSpeed 反查：3.0 应在约 75.1%
        check("pos(3.0)≈0.751", eqd(SpeedControl.speedToPos(3.0), 0.7507, 0.001));
        check("pos(4.0)≈0.810", eqd(SpeedControl.speedToPos(4.0), 0.8102, 0.001));

        // 段内对数：同一段内等距两点的速度比恒定（抽查 2–10 段）
        double r1 = SpeedControl.posToSpeed(0.75) / SpeedControl.posToSpeed(2.0 / 3.0);
        double r2 = SpeedControl.posToSpeed(1.0) / SpeedControl.posToSpeed(11.0 / 12.0);
        check("2–10 段等距等比", eqd(r1, r2, 1e-9));
        // 段内中点＝几何平均（抽查 0.5–1 段：杆长 1/6 处应为 sqrt(0.5)≈0.7071）
        check("0.5–1 段中点=√0.5", eqd(SpeedControl.posToSpeed(1.0 / 6.0), Math.sqrt(0.5), 1e-9));

        // fromProgress：锚点格位精确、单调不减、两端对齐
        check("fromProgress(0)=0.5", eq(SpeedControl.fromProgress(0), 0.5f));
        check("fromProgress(100)=1.0", eq(SpeedControl.fromProgress(100), 1.0f));
        check("fromProgress(150)=1.5", eq(SpeedControl.fromProgress(150), 1.5f));
        check("fromProgress(200)=2.0", eq(SpeedControl.fromProgress(200), 2.0f));
        check("fromProgress(300)=10", eq(SpeedControl.fromProgress(300), 10.0f));
        boolean mono = true;
        float prev = SpeedControl.fromProgress(0);
        for (int p = 1; p <= S; p++) {
            float v = SpeedControl.fromProgress(p);
            if (v < prev - 0.0001f) mono = false;
            prev = v;
        }
        check("fromProgress 全程单调不减", mono);
        check("fromProgress 越界夹紧", eq(SpeedControl.fromProgress(-3), 0.5f)
                && eq(SpeedControl.fromProgress(999), 10.0f));

        // 弱磁吸：刻度 ±3 格内吸住、窗口外自由
        int tp3 = SpeedControl.tickProgress(3.0f);
        check("磁吸 窗口内 +3 格→3.0", eq(SpeedControl.fromProgress(tp3 + SpeedControl.SNAP_STEPS), 3.0f));
        check("磁吸 窗口内 -3 格→3.0", eq(SpeedControl.fromProgress(tp3 - SpeedControl.SNAP_STEPS), 3.0f));
        float outside = SpeedControl.fromProgress(tp3 + SpeedControl.SNAP_STEPS + 1);
        check("磁吸 窗口外 +4 格不吸", !eq(outside, 3.0f) && outside > 3.0f);
        check("snap(2.99)→3.0", eq(SpeedControl.snap(2.99f), 3.0f));
        check("snap(2.8) 不吸", eq(SpeedControl.snap(2.8f), 2.8f));
        check("snap 越界夹 10", eq(SpeedControl.snap(12f), 10.0f));

        // 互转往返：刻度值精确往返；自由值往返误差 ≤1 格
        boolean rtTick = true;
        for (float t : SpeedControl.TICKS) {
            if (!eq(SpeedControl.fromProgress(SpeedControl.toProgress(t)), t)) rtTick = false;
        }
        check("刻度值往返精确", rtTick);
        boolean rtFree = true;
        float[] frees = {0.6f, 0.9f, 1.35f, 1.8f, 2.8f, 4.4f, 6.5f, 9.0f};
        for (float v : frees) {
            int p = SpeedControl.toProgress(v);
            float back = SpeedControl.fromProgress(p);
            if (SpeedControl.toProgress(back) != p) rtFree = false;
        }
        check("自由值往返格位一致", rtFree);
        // 7.7 的格位距 8.0 刻度仅 3 格、落在磁吸窗口内：按设计吸到 8.0（窗口按格位判，不按值差）
        check("7.7 格位入 8.0 磁吸窗口（按设计）",
                eq(SpeedControl.fromProgress(SpeedControl.toProgress(7.7f)), 8.0f));
        check("toProgress(1.35) 在 1 与 1.5 之间",
                SpeedControl.toProgress(1.35f) > 100 && SpeedControl.toProgress(1.35f) < 150);

        // －/＋ 跳格：逐刻度走、跳过已删档、端点停住、自由值找最近的下一刻度
        check("step 1.0→1.5", eq(SpeedControl.stepTarget(1.0f, 1), 1.5f));
        check("step 1.5→2.0", eq(SpeedControl.stepTarget(1.5f, 1), 2.0f));
        check("step 2.0→3.0（跳过 2.5）", eq(SpeedControl.stepTarget(2.0f, 1), 3.0f));
        check("step 1.5→1.0（反向）", eq(SpeedControl.stepTarget(1.5f, -1), 1.0f));
        check("step 1.0→0.75（跳过 1.25）", eq(SpeedControl.stepTarget(1.0f, -1), 0.75f));
        check("step 8.0 再 + 到 10、再 + 停 10", eq(SpeedControl.stepTarget(8.0f, 1), 10.0f) && eq(SpeedControl.stepTarget(10.0f, 1), 10.0f));
        check("step 0.5 再 - 停 0.5", eq(SpeedControl.stepTarget(0.5f, -1), 0.5f));
        check("step 自由值 1.35→1.5", eq(SpeedControl.stepTarget(1.35f, 1), 1.5f));
        check("step 自由值 1.35→1.0", eq(SpeedControl.stepTarget(1.35f, -1), 1.0f));

        // 旧存量兼容：v1.49 以前存的 5.0 自定义值在新范围内、格位在 7 与 8 之间偏 7 侧
        check("旧值 5.0 可定位", SpeedControl.toProgress(5.0f) > SpeedControl.tickProgress(5.0f) - 1
                && eq(SpeedControl.fromProgress(SpeedControl.tickProgress(5.0f)), 5.0f));
        check("clamp 12→10、0.2→0.5", eq(SpeedControl.clamp(12f), 10f) && eq(SpeedControl.clamp(0.2f), 0.5f));

        // 显示格式
        check("format 1.35", "1.35×".equals(SpeedControl.format(1.35f)));
        check("format 1.5", "1.5×".equals(SpeedControl.format(1.5f)));
        check("format 2.0", "2.0×".equals(SpeedControl.format(2.0f)));
        check("format 0.75", "0.75×".equals(SpeedControl.format(0.75f)));
        check("format 8.0", "8.0×".equals(SpeedControl.format(8.0f)));
        check("format 1.10→1.1", "1.1×".equals(SpeedControl.format(1.10f)));
        check("labelOf 3.0", "3.0×".equals(SpeedControl.labelOf(3.0f)));

        System.out.println("speed control harness: " + passed + " passed, " + failed + " failed");
        if (failed > 0) System.exit(1);
    }
}
