package com.ti.songdu;

/**
 * v1.37.0 多句连选标色的纯逻辑（无 Android 依赖，桌面 harness 直驱）。
 *
 * 选区口径（用户定）：按整句吸附——拖到的首尾句整句纳入；点颜色后范围内
 * 每一句一起上该色；新选区颜色覆盖与之重叠的旧标记（被覆盖到的句子整句
 * 改色）。标记值与 NotesStore.MARK_* 同值（0=无、1=浅黄、2=浅绿、3=浅蓝），
 * 本类不引用 NotesStore 以保持零 Android 依赖。
 */
public final class MarkRange {

    /** 吸附展开：任意先后两端 → [首, 尾]（首 ≤ 尾） */
    public static int[] normalize(int a, int b) {
        return a <= b ? new int[]{a, b} : new int[]{b, a};
    }

    /** 是否构成多句选区（单句内选区不算，行为与旧版一致） */
    public static boolean isRange(int first, int last) {
        return last > first;
    }

    /**
     * 点色后的目标标记：锚句（选区首句）现色已是所点色 → 整段清除（与单句
     * 点按的切换语义一致）；否则整段覆盖为所点色（旧标记整句被改色）。
     */
    public static int targetMark(int anchorCurrent, int chosen) {
        return anchorCurrent == chosen ? 0 : chosen;
    }

    private MarkRange() {}
}
