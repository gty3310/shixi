package com.ti.songdu;

import java.util.List;

/**
 * 今日一句：锚句匹配（纯逻辑、无 Android 依赖，桌面 harness 直驱）。
 *
 * 精选名句不存句子 id——中庸、论语的内容包在 Gitee 书仓里、编排时看不到 id，
 * 且 id 随内容包改版可能变；改存「锚句」：原文里一小段不含异文字的文字。
 * 运行时在已装内容包的句子里找「去标点后包含锚句」的第一句，用于「存为笔记」
 * 与「到原文去读」。简繁都试：锚句是简体，句子的简体或繁体任一命中即算。
 */
public final class DailyAnchor {

    private DailyAnchor() {}

    /** 去掉标点与空白，只留正文字符 */
    public static String norm(String s) {
        if (s == null) return "";
        StringBuilder sb = new StringBuilder(s.length());
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (Character.isWhitespace(c)) continue;
            if (isPunct(c)) continue;
            sb.append(c);
        }
        return sb.toString();
    }

    static boolean isPunct(char c) {
        return "，。、；：？！「」『』“”‘’（）《》〈〉…—·,.;:?!'\"()[]【】".indexOf(c) >= 0;
    }

    /**
     * 在句子列表里找锚句：返回第一句「去标点后包含锚句」的下标，找不到返回 -1。
     * textS 与 textT 平行（同下标同一句），任一为 null 视作空串。
     */
    public static int find(List<String> textS, List<String> textT, String anchor) {
        String a = norm(anchor);
        if (a.isEmpty()) return -1;
        int n = Math.max(textS == null ? 0 : textS.size(), textT == null ? 0 : textT.size());
        for (int i = 0; i < n; i++) {
            String s = textS != null && i < textS.size() ? norm(textS.get(i)) : "";
            String t = textT != null && i < textT.size() ? norm(textT.get(i)) : "";
            if (s.contains(a) || t.contains(a)) return i;
        }
        return -1;
    }

    /** 笔记那句（繁体整句）是否就是这条精选：句子包含锚句即算同一处 */
    public static boolean sentenceHasAnchor(String sentence, String anchor) {
        String a = norm(anchor);
        return !a.isEmpty() && norm(sentence).contains(a);
    }
}
