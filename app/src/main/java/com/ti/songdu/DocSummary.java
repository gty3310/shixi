package com.ti.songdu;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * 导入阅读器第 3 步：导入确认页与文档列表的文案（纯逻辑，桌面 harness 直驱）。
 *
 * 确认页一次性展示切分结果（DESIGN §2.2）：章数、总字数、各章标题与字数，
 * 自动分段的章逐条注明「自动分段 k/n」，让用户在落盘前看清楚怎么切的——
 * 章表一经确认即冻结，切错了只能删掉重导。
 */
public final class DocSummary {

    private DocSummary() {}

    /** 1234567 → 「123.5 万」；不足一万照写 */
    public static String chars(int n) {
        if (n < 10000) return String.valueOf(Math.max(0, n));
        double w = n / 10000.0;
        String s = String.format(Locale.ROOT, w >= 100 ? "%.0f" : "%.1f", w);
        if (s.endsWith(".0")) s = s.substring(0, s.length() - 2);
        return s + " 万";
    }

    /** 确认页抬头：「共 12 章 · 8.6 万字」，有自动分段时加一句说明 */
    public static String header(DocModel m) {
        int segmented = 0;
        for (DocModel.Chapter c : m.chapters) if (c.note != null) segmented++;
        StringBuilder sb = new StringBuilder();
        sb.append("共 ").append(m.chapters.size()).append(" 章 · ")
                .append(chars(m.chars())).append("字");
        if (segmented > 0) {
            sb.append("\n其中 ").append(segmented)
                    .append(" 章是把超过 3 万字的长章按段落自动分成的「部分」");
        }
        return sb.toString();
    }

    /** 确认页逐章一行：「3. 第三章 风起（4,210 字）」，自动分段的附注 */
    public static List<String> chapterLines(DocModel m) {
        List<String> out = new ArrayList<>();
        for (int i = 0; i < m.chapters.size(); i++) {
            DocModel.Chapter c = m.chapters.get(i);
            StringBuilder sb = new StringBuilder();
            sb.append(i + 1).append(". ").append(c.title == null ? "" : c.title)
                    .append("（").append(String.format(Locale.ROOT, "%,d", c.chars())).append(" 字");
            if (c.note != null) sb.append(" · ").append(c.note);
            sb.append("）");
            out.add(sb.toString());
        }
        return out;
    }

    /**
     * 文档列表一行的副标题：「12 章 · 8.6 万字 · 读到第 3 章 · 累计 2 遍」。
     * @param readChapter 读到的章（0 基，整本坐标）；&lt;0 表示还没读过
     * @param passes      累计遍数（chapter_stats 现行口径派生）
     */
    public static String rowLine(int chapters, int chars, int readChapter, int passes) {
        StringBuilder sb = new StringBuilder();
        sb.append(chapters).append(" 章 · ").append(chars(chars)).append("字");
        sb.append(readChapter >= 0 && readChapter < Math.max(1, chapters)
                ? " · 读到第 " + (readChapter + 1) + " 章" : " · 还没读");
        if (passes > 0) sb.append(" · 累计 ").append(passes).append(" 遍");
        return sb.toString();
    }
}
