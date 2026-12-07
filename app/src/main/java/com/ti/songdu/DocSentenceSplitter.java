package com.ti.songdu;

import java.util.ArrayList;
import java.util.List;

/**
 * 分句的唯一实现（纯逻辑、无 Android 依赖，桌面 harness 直驱）。
 *
 * 两处共用，只差单段上限：
 *  - 导入文档分句（{@link #MAX_SENTENCE} = 120 字）：导入书的「一句」就是
 *    阅读页的一句、朗读断点的一格（导入阅读器设计定稿 §3.2、§3.4——单句不超过
 *    约 120 字，续读从句首重读最多重听一句）；
 *  - Kokoro 合成分块（{@link TtsSentenceChunker#MAX_CHUNK} = 60 字）：合成单次
 *    输入的批次，见 TtsSentenceChunker。
 *
 * 切分口径（v1.45.0 TtsSentenceChunker 原口径，现收为一处）：
 *  1. 按句末标点（。！？；…及换行）断句；句末标点后紧跟的收尾引号/括号
 *     （」』”’）》〕】]）与连续句末标点（如「？！」「……」）随本句，不落到下一句句首；
 *  2. 单句仍超过上限时，在上限以内、不早于上限三分之一处找最后一个逗号类标点
 *     （，、：）切开；
 *  3. 还找不到就按上限硬切（不会把一个补充平面汉字的代理对切成两半）。
 * 纯空白段丢弃，各段去首尾空白；切分不增删任何非空白字符。
 */
public final class DocSentenceSplitter {

    /** 导入文档单句上限（字符数） */
    public static final int MAX_SENTENCE = 120;

    private static final String SENTENCE_END = "。！？；…\n";
    private static final String CLOSERS = "」』”’）》〕】]）\"'";
    private static final String CLAUSE_END = "，、：";

    private DocSentenceSplitter() {}

    public static List<String> split(String text, int maxLen) {
        List<String> out = new ArrayList<>();
        if (text == null || maxLen <= 0) return out;
        List<String> sentences = new ArrayList<>();
        StringBuilder cur = new StringBuilder();
        int n = text.length();
        int i = 0;
        while (i < n) {
            char c = text.charAt(i++);
            cur.append(c);
            if (SENTENCE_END.indexOf(c) >= 0) {
                // 吸收紧跟的连续句末标点与收尾引号/括号
                while (i < n) {
                    char d = text.charAt(i);
                    if (d != '\n' && (SENTENCE_END.indexOf(d) >= 0 || CLOSERS.indexOf(d) >= 0)) {
                        cur.append(d);
                        i++;
                    } else {
                        break;
                    }
                }
                emit(sentences, cur);
            }
        }
        emit(sentences, cur);
        for (String s : sentences) splitLong(out, s, maxLen);
        return out;
    }

    private static void emit(List<String> out, StringBuilder cur) {
        String s = cur.toString().trim();
        cur.setLength(0);
        if (!s.isEmpty()) out.add(s);
    }

    private static void splitLong(List<String> out, String s, int maxLen) {
        String rest = s;
        while (rest.length() > maxLen) {
            int cut = -1;
            for (int i = maxLen - 1; i >= maxLen / 3; i--) {
                if (CLAUSE_END.indexOf(rest.charAt(i)) >= 0) {
                    cut = i + 1;
                    // 逗号后紧跟的收尾引号随前段
                    while (cut < rest.length() && cut < maxLen && CLOSERS.indexOf(rest.charAt(cut)) >= 0) cut++;
                    break;
                }
            }
            if (cut < 0) cut = maxLen;
            if (Character.isHighSurrogate(rest.charAt(cut - 1)) && cut < rest.length()
                    && Character.isLowSurrogate(rest.charAt(cut))) {
                cut--; // 不切开代理对
            }
            String head = rest.substring(0, cut).trim();
            if (!head.isEmpty()) out.add(head);
            rest = rest.substring(cut).trim();
        }
        if (!rest.isEmpty()) out.add(rest);
    }
}
