package com.ti.songdu;

import java.util.ArrayList;
import java.util.List;

/**
 * 长章自动分段（Ti 拍板 B，导入阅读器设计定稿 §2.2；纯逻辑）。
 *
 * 单章超过 {@link #MAX_CHAPTER_CHARS}（约 3 万字）时，按段落切成 n = ⌈字数/上限⌉
 * 个「部分」，每部分尽量等长：在累计字数最接近 k/n 处的段落边界下刀，且任何一部分
 * 都不超过上限。单个段落本身超过上限（整本无换行）时，先在句子边界把它拆小。
 * 不动段落内容、不丢字；结果在导入确认页展示，确认后章表冻结。
 *
 * 部分标题：原章名是书名或「卷首」之类的占位时叫「第 k 部分」，否则「原章名·第 k 部分」；
 * 章注记写「自动分段 k/n」。
 */
public final class DocSegmenter {

    public static final int MAX_CHAPTER_CHARS = 30000;

    private DocSegmenter() {}

    public static DocModel apply(DocModel in) {
        return apply(in, MAX_CHAPTER_CHARS);
    }

    static DocModel apply(DocModel in, int max) {
        DocModel out = new DocModel(in.title);
        for (DocModel.Chapter c : in.chapters) {
            int total = c.chars();
            if (total <= max) { out.chapters.add(c); continue; }
            List<String> paras = new ArrayList<>();
            for (String p : c.paragraphs) splitParagraph(paras, p, max);
            int n = (total + max - 1) / max;
            List<List<String>> parts = new ArrayList<>();
            List<String> cur = new ArrayList<>();
            int acc = 0, done = 0;
            for (String p : paras) {
                int len = DocModel.chars(p);
                int k = parts.size() + 1; // 当前在填第 k 部分
                long target = (long) total * k / n;
                boolean overMax = acc + len > max;
                boolean pastTarget = k < n && done + acc + len / 2 > target;
                if (!cur.isEmpty() && (overMax || pastTarget)) {
                    parts.add(cur);
                    done += acc;
                    cur = new ArrayList<>();
                    acc = 0;
                }
                cur.add(p);
                acc += len;
            }
            if (!cur.isEmpty()) parts.add(cur);
            boolean placeholder = c.title == null || c.title.isEmpty()
                    || c.title.equals(in.title) || c.title.equals("卷首");
            for (int k = 0; k < parts.size(); k++) {
                String t = (placeholder ? "" : c.title + "·") + "第 " + (k + 1) + " 部分";
                DocModel.Chapter part = new DocModel.Chapter(t);
                part.paragraphs.addAll(parts.get(k));
                part.note = "自动分段 " + (k + 1) + "/" + parts.size();
                out.chapters.add(part);
            }
        }
        return out;
    }

    /** 超长段落在句子边界拆成不超过 max 字的几块；不超长原样放入 */
    private static void splitParagraph(List<String> out, String p, int max) {
        if (DocModel.chars(p) <= max) { out.add(p); return; }
        StringBuilder buf = new StringBuilder();
        int acc = 0;
        for (String s : DocSentenceSplitter.split(p, DocSentenceSplitter.MAX_SENTENCE)) {
            int len = DocModel.chars(s);
            if (acc > 0 && acc + len > max) {
                out.add(buf.toString());
                buf.setLength(0);
                acc = 0;
            }
            if (buf.length() > 0 && buf.charAt(buf.length() - 1) < 0x2E80 && s.charAt(0) < 0x2E80) {
                buf.append(' '); // 西文句间留空格；中文直接相接
            }
            buf.append(s);
            acc += len;
        }
        if (buf.length() > 0) out.add(buf.toString());
    }
}
