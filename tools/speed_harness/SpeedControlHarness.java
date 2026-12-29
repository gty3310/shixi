import java.util.Arrays;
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

    static boolean eq(float a, float b, float tol) {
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

        int lo = SpeedControl.LOW, hi = SpeedControl.HIGH;
        // 两根杆：各自的端点与刻度
        check("日常杆刻度 0.5–3", Arrays.equals(SpeedControl.ticks(lo), new float[]{0.5f, 0.75f, 1f, 1.5f, 2f, 3f}));
        check("高速杆刻度 3–10", Arrays.equals(SpeedControl.ticks(hi), new float[]{3f, 4f, 5f, 6f, 7f, 8f, 10f}));
        check("日常杆两端", eq(SpeedControl.fromProgress(0, lo), 0.5f)
                && eq(SpeedControl.fromProgress(S - SpeedControl.DOTS_STEPS, lo), 3f));
        check("高速杆两端", eq(SpeedControl.fromProgress(SpeedControl.DOTS_STEPS, hi), 3f)
                && eq(SpeedControl.fromProgress(S, hi), 10f));
        // 「⋯」：差一点停在 3×，拖进去才换杆
        check("日常杆「⋯」", !SpeedControl.wantsFlip(S - SpeedControl.FLIP_STEPS - 1, lo)
                && SpeedControl.wantsFlip(S - SpeedControl.FLIP_STEPS, lo) && !SpeedControl.wantsFlip(0, lo)
                && eq(SpeedControl.fromProgress(S - SpeedControl.FLIP_STEPS - 1, lo), 3f));
        check("高速杆「⋯」", !SpeedControl.wantsFlip(SpeedControl.FLIP_STEPS + 1, hi)
                && SpeedControl.wantsFlip(SpeedControl.FLIP_STEPS, hi) && !SpeedControl.wantsFlip(S, hi)
                && eq(SpeedControl.fromProgress(SpeedControl.FLIP_STEPS + 1, hi), 3f));
        check("换杆落点不会立刻又换", !SpeedControl.wantsFlip(SpeedControl.toProgress(3f, lo), lo)
                && !SpeedControl.wantsFlip(SpeedControl.toProgress(3f, hi), hi));
        check("按速度选杆，3× 留在原处", SpeedControl.pageFor(2f, hi) == lo && SpeedControl.pageFor(7f, lo) == hi
                && SpeedControl.pageFor(3f, lo) == lo && SpeedControl.pageFor(3f, hi) == hi);
        for (int page : new int[]{lo, hi}) {
            boolean mono = true, roundTrip = true;
            float prev = SpeedControl.fromProgress(0, page);
            for (int p = 1; p <= S; p++) {
                float v = SpeedControl.fromProgress(p, page);
                if (v < prev - 0.0001f) mono = false;
                prev = v;
            }
            for (float t : SpeedControl.ticks(page)) {
                if (!eq(SpeedControl.fromProgress(SpeedControl.toProgress(t, page), page), t)) roundTrip = false;
            }
            check("单调不减 " + page, mono);
            check("刻度往返精确 " + page, roundTrip);
        }
        // 弱磁吸
        int tp2 = SpeedControl.tickProgress(2.0f, lo);
        check("磁吸窗口内吸住", eq(SpeedControl.fromProgress(tp2 + SpeedControl.SNAP_STEPS, lo), 2f)
                && eq(SpeedControl.fromProgress(tp2 - SpeedControl.SNAP_STEPS, lo), 2f));
        check("磁吸窗口外不吸", SpeedControl.fromProgress(tp2 + SpeedControl.SNAP_STEPS + 1, lo) > 2f);
        check("snap(2.99)→3.0", eq(SpeedControl.snap(2.99f), 3.0f));
        check("snap(2.5) 不吸", eq(SpeedControl.snap(2.5f), 2.5f));
        check("snap 越界夹 10", eq(SpeedControl.snap(12f), 10.0f));
        check("自由值往返误差很小", eq(SpeedControl.fromProgress(SpeedControl.toProgress(1.35f, lo), lo), 1.35f, 0.02f)
                && eq(SpeedControl.fromProgress(SpeedControl.toProgress(9f, hi), hi), 9f, 0.05f));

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
