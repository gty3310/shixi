package com.ti.songdu;

/**
 * v1.30.0 篇行「今日 X 遍」编辑的纯逻辑（无 Android 依赖，桌面 harness 直驱）：
 * 直接输数的解析校验与步进钳制。写回走 PassCounter 手动入口（v1.37.0 收口；
 * 以「目标值 − 今日现值」为增量、下限 0 同口径），本类只管「用户输入算不算数、
 * 步进落在哪」；非法输入一律返回 null 由调用方拦截不写。
 */
public final class ChapterTodayEdit {

    /** 解析直接输数：0 或正整数（int 范围内）返回其值；空/非数字/负数/超 int 上限返回 null */
    public static Integer parseInput(String raw) {
        if (raw == null) return null;
        String s = raw.trim();
        if (s.isEmpty()) return null;
        final long v;
        try {
            v = Long.parseLong(s);
        } catch (NumberFormatException e) {
            return null;
        }
        if (v < 0 || v > Integer.MAX_VALUE) return null;
        return (int) v;
    }

    /** 步进：cur + delta，下限 0、上限 Integer.MAX_VALUE */
    public static int stepped(int cur, int delta) {
        long v = (long) cur + delta;
        if (v < 0) return 0;
        if (v > Integer.MAX_VALUE) return Integer.MAX_VALUE;
        return (int) v;
    }

    /**
     * v1.37.0 整本步进的纯逻辑规格：每一篇今日同增减 delta、单篇下限 0。
     * 实际写入由 PassCounter.manualStepWholeBook 逐篇走 ChapterStatsStore
     * .adjustChapterToday（同一规则：以今日合计为口径钳到 0）；本函数是该
     * 规则的桌面可验规格，harness 逐条对它断言，防止两处口径漂移。
     */
    public static int[] stepAll(int[] todays, int delta) {
        if (todays == null) return new int[0];
        int[] out = new int[todays.length];
        for (int i = 0; i < todays.length; i++) out[i] = stepped(todays[i], delta);
        return out;
    }

    private ChapterTodayEdit() {}
}
