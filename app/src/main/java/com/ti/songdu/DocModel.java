package com.ti.songdu;

import java.util.ArrayList;
import java.util.List;

/**
 * 导入文档解析后的中间结构（纯数据）：书名＋章列表，每章是标题＋段落。
 * parser 只产出它；分句与内容包 JSON 由 {@link DocPack} 统一生成——落盘的永远是
 * 内容包格式（导入阅读器设计定稿 §3.2：DocModel 不另起一套存储格式）。
 */
public final class DocModel {

    public static final class Chapter {
        public String title;
        public final List<String> paragraphs = new ArrayList<>();
        /** 给导入确认页看的注记（如「自动分段 2/3」）；不进内容包正文 */
        public String note;

        public Chapter(String title) { this.title = title; }

        /** 本章正文字数（不计空白，按码点） */
        public int chars() {
            int n = 0;
            for (String p : paragraphs) n += DocModel.chars(p);
            return n;
        }
    }

    public String title;
    public final List<Chapter> chapters = new ArrayList<>();

    public DocModel(String title) { this.title = title; }

    public int chars() {
        int n = 0;
        for (Chapter c : chapters) n += c.chars();
        return n;
    }

    /** 字数口径（全导入一处）：不计空白的码点数 */
    public static int chars(String s) {
        if (s == null) return 0;
        int n = 0;
        for (int i = 0; i < s.length(); ) {
            int cp = s.codePointAt(i);
            i += Character.charCount(cp);
            if (!Character.isWhitespace(cp) && cp != 0x3000) n++;
        }
        return n;
    }
}
