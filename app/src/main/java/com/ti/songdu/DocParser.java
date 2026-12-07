package com.ti.songdu;

import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * TXT 与 Markdown 的「文本 → DocModel」（纯逻辑、无 Android 依赖，桌面 harness 直驱）。
 * 只负责切章与取段落，不碰分句（{@link DocPack}）、存储与界面。
 *
 * TXT（导入阅读器设计定稿 §2.2）：认「第X章／回／节／卷／篇／品／部／集」等标记行与
 * 「序／前言／后记／跋」等独立标题行切章；认不出则整篇作一章（标题用书名）。
 * 第一个标记行之前若有正文，单独成「卷首」一章，不丢字。
 * 每个非空行是一段；从 PDF 等处转出的「硬折行」文本（行长整齐、行尾不是句末
 * 标点）会把被折断的行接回一段，避免一句被拆成几句。
 *
 * Markdown：级别不深于基准层级（默认一级）的标题开新章，更深的标题当作一段正文；
 * 去掉标记符号（强调、行内代码、链接只留文字、图片与 HTML 标签去掉、列表与引用
 * 前缀去掉、表格竖线换成空格），代码块整块不收（不是供诵读的正文），YAML 头去掉。
 * 空行分段，段内多行接成一段（中文直接相接，西文之间补一个空格）。
 */
public final class DocParser {

    private DocParser() {}

    // ---------- TXT ----------

    private static final String NUM = "0-9０-９一二三四五六七八九十百千万零〇两壹贰叁肆伍陆柒捌玖拾佰";
    private static final Pattern TXT_MARK = Pattern.compile(
            "^(第[" + NUM + "]+[章回节節卷篇品部集讲講课課则則]|卷[" + NUM + "上中下]+)"
                    + "(?:[\\s　:：、.．·—\\-]+.*)?$");
    private static final Pattern TXT_SOLO = Pattern.compile(
            "^(序|序言|自序|前言|引言|导言|導言|楔子|后记|後記|跋|尾声|尾聲|附录|附錄|结语|結語)"
                    + "(?:[\\s　:：、·—\\-]+.*)?$");
    /** 标记行最长字数：超过的是正文里恰好以「第一章」开头的句子，不当标题 */
    static final int MAX_MARK_LEN = 30;

    public static DocModel parseText(String text, String title) {
        DocModel m = new DocModel(title);
        List<String> lines = unwrap(lines(text));
        DocModel.Chapter cur = null;
        boolean anyMark = false;
        for (String raw : lines) {
            String line = trimAll(raw);
            if (line.isEmpty()) continue;
            if (isTxtMark(line)) {
                anyMark = true;
                cur = new DocModel.Chapter(line);
                m.chapters.add(cur);
                continue;
            }
            if (cur == null) {
                cur = new DocModel.Chapter("卷首");
                m.chapters.add(cur);
            }
            cur.paragraphs.add(line);
        }
        if (!anyMark && m.chapters.size() == 1) m.chapters.get(0).title = title;
        dropEmptyChapters(m);
        return m;
    }

    static boolean isTxtMark(String line) {
        if (DocModel.chars(line) > MAX_MARK_LEN) return false;
        return TXT_MARK.matcher(line).matches() || TXT_SOLO.matcher(line).matches();
    }

    /**
     * 接回硬折行：行长中位数 ≥ 20 时，一行若接近满行（≥ 中位数 − 2）且不以句末标点
     * 或收尾引号结束，它与下一行（非空、非标记行）属同一段。短行文本（诗、偈、
     * 对话）中位数小，不触发，原样一行一段。
     */
    static List<String> unwrap(List<String> in) {
        List<Integer> lens = new ArrayList<>();
        for (String s : in) {
            String t = trimAll(s);
            if (!t.isEmpty() && !isTxtMark(t)) lens.add(DocModel.chars(t));
        }
        if (lens.size() < 3) return in;
        lens.sort(null);
        int median = lens.get(lens.size() / 2);
        if (median < 20) return in;
        List<String> out = new ArrayList<>();
        StringBuilder buf = new StringBuilder();
        for (String s : in) {
            String t = trimAll(s);
            if (t.isEmpty() || isTxtMark(t)) {
                if (buf.length() > 0) { out.add(buf.toString()); buf.setLength(0); }
                out.add(t);
                continue;
            }
            buf.append(t);
            boolean full = DocModel.chars(t) >= median - 2;
            if (!full || endsSentence(t)) { out.add(buf.toString()); buf.setLength(0); }
        }
        if (buf.length() > 0) out.add(buf.toString());
        return out;
    }

    private static boolean endsSentence(String t) {
        char c = t.charAt(t.length() - 1);
        return "。！？；…」』”’）》.!?;:：".indexOf(c) >= 0;
    }

    // ---------- Markdown ----------

    private static final Pattern MD_HEADING = Pattern.compile("^\\s{0,3}(#{1,6})\\s+(.*?)\\s*#*\\s*$");
    private static final Pattern MD_FENCE = Pattern.compile("^\\s{0,3}(```|~~~).*$");
    private static final Pattern MD_HR = Pattern.compile("^\\s{0,3}([-*_])(\\s*\\1){2,}\\s*$");
    private static final Pattern MD_SETEXT1 = Pattern.compile("^\\s{0,3}=+\\s*$");
    private static final Pattern MD_SETEXT2 = Pattern.compile("^\\s{0,3}-+\\s*$");
    private static final Pattern MD_TABLE_SEP = Pattern.compile("^\\s*\\|?\\s*:?-{3,}:?\\s*(\\|\\s*:?-{3,}:?\\s*)*\\|?\\s*$");
    private static final Pattern MD_LIST = Pattern.compile("^\\s*(?:[-*+]|\\d+[.)])\\s+");
    private static final Pattern MD_QUOTE = Pattern.compile("^\\s{0,3}>\\s?");

    /** 文中出现过的最浅标题级别（1–6）；没有标题返回 0。导入确认页据此给默认基准层级。 */
    public static int shallowestHeadingLevel(String md) {
        int best = 0;
        boolean inFence = false;
        for (String line : lines(md)) {
            if (MD_FENCE.matcher(line).matches()) { inFence = !inFence; continue; }
            if (inFence) continue;
            Matcher h = MD_HEADING.matcher(line);
            if (h.matches()) {
                int lv = h.group(1).length();
                if (best == 0 || lv < best) best = lv;
            }
        }
        return best;
    }

    public static DocModel parseMarkdown(String md, int level, String title) {
        if (level < 1 || level > 6) level = 1;
        DocModel m = new DocModel(title);
        List<String> ls = lines(md);
        int i = 0;
        // YAML 头
        if (!ls.isEmpty() && ls.get(0).trim().equals("---")) {
            for (int k = 1; k < ls.size(); k++) {
                if (ls.get(k).trim().equals("---") || ls.get(k).trim().equals("...")) { i = k + 1; break; }
            }
        }
        DocModel.Chapter cur = null;
        boolean anyHeading = false;
        boolean inFence = false;
        StringBuilder para = new StringBuilder();
        for (; i < ls.size(); i++) {
            String line = ls.get(i);
            if (MD_FENCE.matcher(line).matches()) { inFence = !inFence; cur = flush(m, cur, para); continue; }
            if (inFence) continue;
            String next = i + 1 < ls.size() ? ls.get(i + 1) : null;
            int lv = 0;
            String head = null;
            Matcher h = MD_HEADING.matcher(line);
            if (h.matches()) {
                lv = h.group(1).length();
                head = h.group(2);
            } else if (next != null && !line.trim().isEmpty() && para.length() == 0
                    && (MD_SETEXT1.matcher(next).matches() || MD_SETEXT2.matcher(next).matches())) {
                lv = MD_SETEXT1.matcher(next).matches() ? 1 : 2;
                head = line.trim();
                i++; // 吃掉下划线行
            }
            if (head != null) {
                cur = flush(m, cur, para);
                String t = inline(head);
                if (lv <= level) {
                    anyHeading = true;
                    cur = new DocModel.Chapter(t.isEmpty() ? "第 " + (m.chapters.size() + 1) + " 章" : t);
                    m.chapters.add(cur);
                } else if (!t.isEmpty()) {
                    cur = ensure(m, cur);
                    cur.paragraphs.add(t);
                }
                continue;
            }
            if (line.trim().isEmpty() || MD_HR.matcher(line).matches() || MD_TABLE_SEP.matcher(line).matches()) {
                cur = flush(m, cur, para);
                continue;
            }
            String body = line;
            while (MD_QUOTE.matcher(body).find()) body = MD_QUOTE.matcher(body).replaceFirst("");
            boolean listItem = MD_LIST.matcher(body).find();
            if (listItem) {
                cur = flush(m, cur, para);
                body = MD_LIST.matcher(body).replaceFirst("");
            }
            String t = body.trim();
            boolean tableRow = t.startsWith("|");
            if (tableRow) {
                // 表格每行一段，单元格之间用全角空格隔开
                cur = flush(m, cur, para);
                StringBuilder row = new StringBuilder();
                for (String cell : t.split("\\|")) {
                    String ct = inline(cell);
                    if (ct.isEmpty()) continue;
                    if (row.length() > 0) row.append('\u3000');
                    row.append(ct);
                }
                t = row.toString();
            } else {
                t = inline(t);
            }
            if (t.isEmpty()) continue;
            joinInto(para, t);
            if (listItem || tableRow) cur = flush(m, cur, para);
        }
        flush(m, cur, para);
        if (!anyHeading && m.chapters.size() == 1) m.chapters.get(0).title = title;
        dropEmptyChapters(m);
        return m;
    }

    private static DocModel.Chapter ensure(DocModel m, DocModel.Chapter cur) {
        if (cur != null) return cur;
        DocModel.Chapter c = new DocModel.Chapter("卷首");
        m.chapters.add(c);
        return c;
    }

    private static DocModel.Chapter flush(DocModel m, DocModel.Chapter cur, StringBuilder para) {
        if (para.length() == 0) return cur;
        cur = ensure(m, cur);
        cur.paragraphs.add(para.toString());
        para.setLength(0);
        return cur;
    }

    /** 段内接行：两边都是西文字母/数字时补一个空格，中文直接相接 */
    private static void joinInto(StringBuilder para, String t) {
        if (para.length() > 0) {
            char a = para.charAt(para.length() - 1), b = t.charAt(0);
            if (isLatin(a) && isLatin(b)) para.append(' ');
        }
        para.append(t);
    }

    private static boolean isLatin(char c) {
        return c < 0x2E80 && (Character.isLetterOrDigit(c) || ",.;:!?)".indexOf(c) >= 0);
    }

    private static final Pattern IMG = Pattern.compile("!\\[[^\\]]*\\]\\([^)]*\\)");
    private static final Pattern LINK = Pattern.compile("\\[([^\\]]*)\\]\\([^)]*\\)");
    private static final Pattern REF_LINK = Pattern.compile("\\[([^\\]]*)\\]\\[[^\\]]*\\]");
    private static final Pattern TAG = Pattern.compile("<[^>]+>");
    private static final Pattern CODE = Pattern.compile("`([^`]*)`");
    private static final Pattern BOLD = Pattern.compile("(\\*\\*|__)(.+?)\\1");
    private static final Pattern EM = Pattern.compile("(?<![\\w*])([*_])(?!\\s)(.+?)(?<!\\s)\\1(?![\\w*])");
    private static final Pattern STRIKE = Pattern.compile("~~(.+?)~~");
    private static final Pattern ESC = Pattern.compile("\\\\([\\\\`*_{}\\[\\]()#+\\-.!|>~])");

    /** 行内标记去除（只留给人读、给 TTS 念的文字） */
    static String inline(String s) {
        s = IMG.matcher(s).replaceAll("");
        s = LINK.matcher(s).replaceAll("$1");
        s = REF_LINK.matcher(s).replaceAll("$1");
        s = TAG.matcher(s).replaceAll("");
        s = CODE.matcher(s).replaceAll("$1");
        s = BOLD.matcher(s).replaceAll("$2");
        s = EM.matcher(s).replaceAll("$2");
        s = STRIKE.matcher(s).replaceAll("$1");
        s = ESC.matcher(s).replaceAll("$1");
        s = s.replace("&nbsp;", " ").replace("&lt;", "<").replace("&gt;", ">").replace("&amp;", "&");
        return s.trim();
    }

    // ---------- 共用 ----------

    static List<String> lines(String text) {
        List<String> out = new ArrayList<>();
        if (text == null) return out;
        String t = text.replace("\r\n", "\n").replace('\r', '\n');
        int start = 0;
        for (int i = 0; i <= t.length(); i++) {
            if (i == t.length() || t.charAt(i) == '\n') {
                out.add(t.substring(start, i));
                start = i + 1;
            }
        }
        return out;
    }

    /** 去首尾空白（含全角空格 U+3000 与不换行空格） */
    static String trimAll(String s) {
        int a = 0, b = s.length();
        while (a < b && isSpace(s.charAt(a))) a++;
        while (b > a && isSpace(s.charAt(b - 1))) b--;
        return s.substring(a, b);
    }

    private static boolean isSpace(char c) {
        return Character.isWhitespace(c) || c == '　' || c == ' ' || c == '﻿';
    }

    /**
     * 去掉没有正文的章。连续标题（如「第一卷」紧跟「第一章」）不丢标题：空章的标题
     * 并到下一章标题前（「第一卷 第一章」）。
     */
    private static void dropEmptyChapters(DocModel m) {
        String carry = null;
        List<DocModel.Chapter> keep = new ArrayList<>();
        for (DocModel.Chapter c : m.chapters) {
            if (c.paragraphs.isEmpty()) {
                carry = carry == null ? c.title : carry + " " + c.title;
                continue;
            }
            if (carry != null) { c.title = carry + " " + c.title; carry = null; }
            keep.add(c);
        }
        m.chapters.clear();
        m.chapters.addAll(keep);
    }
}
