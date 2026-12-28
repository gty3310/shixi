import com.ti.songdu.SpeedFallback;

/**
 * v1.50.1 高倍速退档纯逻辑用例（Guild #20 报告第 8 节桌面侧要求）：
 * 「播放器拒绝倍速」退档阶梯 + 跟读容差随倍速。
 * 运行：javac -cp <classes> -d <out> SpeedFallbackHarness.java && java -cp <out> SpeedFallbackHarness
 */
public class SpeedFallbackHarness {
    static int pass = 0, fail = 0;

    static void eq(String name, float got, float want) {
        if (Math.abs(got - want) < 0.001f) { pass++; }
        else { fail++; System.out.println("FAIL " + name + " got=" + got + " want=" + want); }
    }

    static void eqL(String name, long got, long want) {
        if (got == want) { pass++; }
        else { fail++; System.out.println("FAIL " + name + " got=" + got + " want=" + want); }
    }

    static void ok(String name, boolean cond) {
        if (cond) { pass++; } else { fail++; System.out.println("FAIL " + name); }
    }

    public static void main(String[] args) {
        // 退档阶梯：从 8 一路退到最低
        float[] ladder = {8f, 7f, 6f, 5f, 4f, 3f, 2f, 1.5f, 1f, 0.75f, 0.5f};
        float cur = 8f;
        for (int i = 1; i < ladder.length; i++) {
            cur = SpeedFallback.stepDown(8f, cur);
            eq("ladder-" + ladder[i], cur, ladder[i]);
        }
        eq("ladder-bottom", SpeedFallback.stepDown(8f, cur), 0f);
        // 非刻度值退到小于它的最大刻度
        eq("non-tick-6.5", SpeedFallback.stepDown(8f, 6.5f), 6f);
        eq("non-tick-1.2", SpeedFallback.stepDown(8f, 1.2f), 1f);
        // 退档不得高于用户所选 want
        ok("cap-by-want", SpeedFallback.stepDown(5f, 8f) <= 5f);
        eq("cap-by-want-val", SpeedFallback.stepDown(5f, 8f), 5f);
        // 1 倍以下
        eq("below-1", SpeedFallback.stepDown(1f, 1f), 0.75f);
        eq("at-min", SpeedFallback.stepDown(0.5f, 0.5f), 0f);

        // 跟读容差：低速沿用旧值 300；7、8 倍必须大于一拍走过的音频
        eqL("tol-1x", SpeedFallback.followToleranceMs(1f), 300);
        eqL("tol-6x", SpeedFallback.followToleranceMs(6f), 450);
        eqL("tol-7x", SpeedFallback.followToleranceMs(7f), 500);
        eqL("tol-8x", SpeedFallback.followToleranceMs(8f), 550);
        ok("tol-8x-beats-tick", SpeedFallback.followToleranceMs(8f) > 50 * 8);
        ok("tol-monotonic", SpeedFallback.followToleranceMs(8f) > SpeedFallback.followToleranceMs(7f)
                && SpeedFallback.followToleranceMs(7f) > SpeedFallback.followToleranceMs(2f));

        System.out.println("SpeedFallbackHarness: " + pass + "/" + (pass + fail));
        if (fail > 0) System.exit(1);
    }
}
