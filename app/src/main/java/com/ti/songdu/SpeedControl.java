package com.ti.songdu;

import java.util.Locale;

/**
 * 倍速口径收口：倍速范围、滑杆映射、刻度、吸附、显示格式——主页与阅读页
 * 共用这一份，纯逻辑、无 Android 依赖，可桌面单测（tools/speed_harness）。
 *
 * v1.50.0 分段对数滑杆（用户 2026-12-26 定版，UI 小样逐项核过）：
 *  - 范围 0.5–10×（v1.52.0 用户要求从 8 提到 10）；取消预设按钮排与「自定义」钮，只剩一把杆。
 *  - 锚点钉死：杆长 0%＝0.5×、1/3＝1.0×、1/2＝1.5×、2/3＝2.0×、100%＝10×；
 *    段内对数插值（走等距＝乘等比，手感均匀），低速段拉宽、高速段压窄。
 *  - 刻度（杆上方一溜标注＋磁吸点＋－/＋ 跳格点，同一份 TICKS）：
 *    0.5／0.75／1／1.5／2／3／4／5／6／7／8／10（用户亲删 1.25 与 2.5）。
 *  - 弱磁吸：拖到某刻度 ±1% 杆长（SNAP_STEPS 格）内，值吸到该刻度；
 *    拖出即脱开，不粘。
 *  - 「自定义」不再是入口概念：速度落在刻度上就是刻度值，落在刻度外
 *    就是自由值；Store.speedCustom 仅保留为「当前值不在刻度上」的标记，
 *    供阅读页底栏重绘判据等旧消费者读取。
 */
public final class SpeedControl {

    public static final float MIN = 0.5f;
    public static final float MAX = 10.0f;

    /** 刻度：标注、磁吸、－/＋跳格共用一份（顺序递增） */
    public static final float[] TICKS =
            {0.5f, 0.75f, 1.0f, 1.5f, 2.0f, 3.0f, 4.0f, 5.0f, 6.0f, 7.0f, 8.0f, 10.0f};
    /** 刻度标注文案（短数字，杆上方只印数字防挤） */
    public static final String[] TICK_LABELS =
            {"0.5", "0.75", "1", "1.5", "2", "3", "4", "5", "6", "7", "8", "10"};

    /** 锚点：杆长比例 → 速度（分段对数的钉死点，曲线必须精确穿过） */
    private static final double[] A_POS = {0.0, 1.0 / 3.0, 0.5, 2.0 / 3.0, 1.0};
    private static final double[] A_VAL = {0.5, 1.0, 1.5, 2.0, 10.0};

    /** 滑杆格数（分辨率）：300 格时低速段每格约 ×1.007、高段每格约 ×1.016 */
    public static final int SLIDER_STEPS = 300;
    /** 磁吸窗口：±3 格＝±1% 杆长 */
    public static final int SNAP_STEPS = 3;

    private SpeedControl() {
    }

    public static float clamp(float v) {
        if (Float.isNaN(v)) return 1f;
        return Math.max(MIN, Math.min(MAX, v));
    }

    /** 杆长比例（0–1）→ 速度：分段对数插值 */
    public static double posToSpeed(double p) {
        p = Math.max(0.0, Math.min(1.0, p));
        for (int i = 0; i < A_POS.length - 1; i++) {
            if (p <= A_POS[i + 1] || i == A_POS.length - 2) {
                double t = (p - A_POS[i]) / (A_POS[i + 1] - A_POS[i]);
                return A_VAL[i] * Math.pow(A_VAL[i + 1] / A_VAL[i], t);
            }
        }
        return MAX;
    }

    /** 速度 → 杆长比例（0–1）：posToSpeed 的逆 */
    public static double speedToPos(double v) {
        v = Math.max(MIN, Math.min(MAX, v));
        for (int i = 0; i < A_VAL.length - 1; i++) {
            if (v <= A_VAL[i + 1] || i == A_VAL.length - 2) {
                double t = Math.log(v / A_VAL[i]) / Math.log(A_VAL[i + 1] / A_VAL[i]);
                return A_POS[i] + t * (A_POS[i + 1] - A_POS[i]);
            }
        }
        return 1.0;
    }

    /** 某刻度的标准格位 */
    public static int tickProgress(float tick) {
        return (int) Math.round(speedToPos(tick) * SLIDER_STEPS);
    }

    public static int toProgress(float v) {
        return (int) Math.round(speedToPos(clamp(v)) * SLIDER_STEPS);
    }

    /** 格位 → 速度：先按分段对数取值，格位落在某刻度磁吸窗口内则吸到该刻度 */
    public static float fromProgress(int progress) {
        int p = Math.max(0, Math.min(SLIDER_STEPS, progress));
        for (float t : TICKS) {
            if (Math.abs(p - tickProgress(t)) <= SNAP_STEPS) return t;
        }
        return (float) posToSpeed(p / (double) SLIDER_STEPS);
    }

    /** 任意速度值的弱磁吸：其格位在某刻度窗口内则吸到该刻度，否则原值夹紧返回 */
    public static float snap(float v) {
        float c = clamp(v);
        int p = toProgress(c);
        for (float t : TICKS) {
            if (Math.abs(p - tickProgress(t)) <= SNAP_STEPS) return t;
        }
        return c;
    }

    /** 兼容旧调用名：滑杆原始速度值 → 实际倍速（夹紧＋弱磁吸） */
    public static float fromSlider(float raw) {
        return snap(raw);
    }

    public static boolean isTickValue(float v) {
        for (float t : TICKS) {
            if (Math.abs(v - t) < 0.001f) return true;
        }
        return false;
    }

    /** －/＋ 跳格：从 v 出发向 dir 方向的下一个刻度；无更外侧刻度时停在端点 */
    public static float stepTarget(float v, int dir) {
        if (dir > 0) {
            for (float t : TICKS) {
                if (t > v + 0.001f) return t;
            }
            return MAX;
        } else {
            for (int i = TICKS.length - 1; i >= 0; i--) {
                if (TICKS[i] < v - 0.001f) return TICKS[i];
            }
            return MIN;
        }
    }

    /** 显示格式：两位小数去尾零、至少留一位小数（1.35× / 1.5× / 2.0×） */
    public static String format(float v) {
        String s = String.format(Locale.US, "%.2f", v);
        while (s.endsWith("0") && !s.endsWith(".0")) {
            s = s.substring(0, s.length() - 1);
        }
        return s + "×";
    }

    /** 钮面文案 */
    public static String labelOf(float v) {
        return format(v);
    }
}
