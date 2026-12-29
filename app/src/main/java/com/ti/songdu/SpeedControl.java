package com.ti.songdu;

import java.util.Locale;

/**
 * 倍速口径收口：倍速范围、滑杆映射、刻度、吸附、显示格式——主页与阅读页
 * 共用这一份，纯逻辑、无 Android 依赖，可桌面单测（tools/speed_harness）。
 *
 * v1.52.0 两根杆（用户 2026-12-29 定版）：
 *  - 日常那根 {@link #LOW}：0.5–3×，最右端是「⋯」；拖进「⋯」就换成高速杆。
 *  - 高速那根 {@link #HIGH}：3–10×，最左端是「⋯」；拖进去换回日常杆。
 *    平常用的人一辈子碰不到第二根。3× 两根杆上都有。
 *  - 打开面板时按当前速度决定是哪根杆（大于 3× 开高速杆）。
 *  - 刻度（标注＋磁吸点＋－/＋ 跳格点，同一份 TICKS）：
 *    0.5／0.75／1／1.5／2／3／4／5／6／7／8／10（用户亲删 1.25 与 2.5）。
 *  - 弱磁吸：拖到某刻度 ±1% 杆长（SNAP_STEPS 格）内，值吸到该刻度。
 *  - 速度落在刻度外就是自由值；Store.speedCustom 标记「当前值不在刻度上」。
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

    /** 两根杆 */
    public static final int LOW = 0;
    public static final int HIGH = 1;
    /** 两根杆的分界速度，两边都能取到 */
    public static final float SPLIT = 3.0f;

    /** 滑杆格数（分辨率） */
    public static final int SLIDER_STEPS = 300;
    /** 「⋯」那一段占的格数：日常杆在最右、高速杆在最左 */
    public static final int DOTS_STEPS = 30;
    /** 拖进「⋯」这么深才换杆（差一点点时停在 3×） */
    public static final int FLIP_STEPS = 10;
    /** 磁吸窗口：±3 格＝±1% 杆长 */
    public static final int SNAP_STEPS = 3;

    /** 锚点：速度段内的比例 → 速度（分段对数，低速拉宽） */
    private static final double[][] POS = {{0.0, 0.3, 0.55, 0.72, 1.0}, {0.0, 1.0}};
    private static final double[][] VAL = {{0.5, 1.0, 1.5, 2.0, 3.0}, {3.0, 10.0}};

    private SpeedControl() {
    }

    public static float clamp(float v) {
        if (Float.isNaN(v)) return 1f;
        return Math.max(MIN, Math.min(MAX, v));
    }

    /** 这个速度该显示哪根杆；正好 3× 时留在当前这根 */
    public static int pageFor(float v, int current) {
        if (v > SPLIT + 0.001f) return HIGH;
        if (v < SPLIT - 0.001f) return LOW;
        return current;
    }

    /** 这根杆上能拖出速度的格位范围（其余是「⋯」） */
    private static int firstStep(int page) {
        return page == HIGH ? DOTS_STEPS : 0;
    }

    private static int lastStep(int page) {
        return page == HIGH ? SLIDER_STEPS : SLIDER_STEPS - DOTS_STEPS;
    }

    /** 是否已经拖进「⋯」、该换杆了 */
    public static boolean wantsFlip(int progress, int page) {
        return page == HIGH ? progress <= FLIP_STEPS : progress >= SLIDER_STEPS - FLIP_STEPS;
    }

    private static double interpolate(double x, double[] from, double[] to, boolean logFrom, boolean logTo) {
        int i = 0;
        while (i < from.length - 2 && x > from[i + 1]) i++;
        double t = logFrom ? Math.log(x / from[i]) / Math.log(from[i + 1] / from[i])
                : (x - from[i]) / (from[i + 1] - from[i]);
        return logTo ? to[i] * Math.pow(to[i + 1] / to[i], t) : to[i] + t * (to[i + 1] - to[i]);
    }

    /** 某速度在这根杆上的格位；超出这根杆的速度落在端点 */
    private static int stepOf(float v, int page) {
        double[] val = VAL[page];
        double c = Math.max(val[0], Math.min(val[val.length - 1], v));
        double p = interpolate(c, val, POS[page], true, false);
        return (int) Math.round(firstStep(page) + p * (lastStep(page) - firstStep(page)));
    }

    /** 某刻度的标准格位 */
    public static int tickProgress(float tick, int page) {
        return stepOf(tick, page);
    }

    public static int toProgress(float v, int page) {
        return stepOf(clamp(v), page);
    }

    /** 格位 → 速度：落在「⋯」里按 3× 算；刻度窗口内吸到刻度 */
    public static float fromProgress(int progress, int page) {
        int p = Math.max(firstStep(page), Math.min(lastStep(page), progress));
        for (float t : ticks(page)) {
            if (Math.abs(p - tickProgress(t, page)) <= SNAP_STEPS) return t;
        }
        double x = (p - firstStep(page)) / (double) (lastStep(page) - firstStep(page));
        return Math.round(interpolate(x, POS[page], VAL[page], false, true) * 100) / 100f;
    }

    /** 这根杆上的刻度（3× 两根都有） */
    public static float[] ticks(int page) {
        double lo = VAL[page][0], hi = VAL[page][VAL[page].length - 1];
        int from = 0;
        while (TICKS[from] < lo) from++;
        int to = from;
        while (to < TICKS.length && TICKS[to] <= hi) to++;
        return java.util.Arrays.copyOfRange(TICKS, from, to);
    }

    /** 任意速度值的弱磁吸：在所属那根杆的刻度窗口内则吸到刻度，否则原值夹紧返回 */
    public static float snap(float v) {
        float c = clamp(v);
        int page = pageFor(c, LOW);
        int p = toProgress(c, page);
        for (float t : ticks(page)) {
            if (Math.abs(p - tickProgress(t, page)) <= SNAP_STEPS) return t;
        }
        return c;
    }

    /** 兼容旧调用名：滑杆原始速度值 → 实际倍速（夹紧＋弱磁吸） */
    public static float fromSlider(float raw) {
        return snap(raw);
    }

    public static String tickLabel(float tick) {
        for (int i = 0; i < TICKS.length; i++) {
            if (TICKS[i] == tick) return TICK_LABELS[i];
        }
        return "";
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
