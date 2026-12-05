package com.ti.songdu;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * 建议消息的句式模板（DESIGN.md §2A「文案生成」节，纯逻辑、harness 直驱）：
 * 规律只管「说什么」，句式套用户自己的话——一条消息确认落账后，拿原文与
 * 落账 ops 对位，把书名／篇名／篇序／篇组／遍数挖成槽位存入模板库；出
 * 建议时按「篇组绑定句 → 同书同形态模板 → 内置兜底句式」三级回填。
 *
 * 纪律：
 * - 模板只在本机抽、本机存、本机回填，原文不经此路上云（在线建议带
 *   原文是另一条通道、由隐私开关单独管，见 AiSuggestPlanner）。
 * - 带「昨天／前天」的模板不用于今日建议（不改他的原话，宁可降级）。
 * - 槽位对不上的模板宁可不用：没有篇槽的模板只配它原来的那一篇，
 *   没有遍数槽的模板只配它原来的遍数，篇组槽的风格（前／后／区间）
 *   必须与预测区间的位置对得上。
 */
public final class AiPhraseTemplate {

    public static final String SLOT_BOOK = "{书}";
    public static final String SLOT_CHAPTER = "{篇}";
    public static final String SLOT_ORDINAL = "{篇序}";
    public static final String SLOT_GROUP = "{篇组}";
    public static final String SLOT_COUNT = "{遍数}";

    /** 一条抽出的模板。numStyle 管篇序/篇组数字，countStyle 管遍数数字。 */
    public static final class Template {
        public String text;
        public String bookId;
        public String form;          // chapter / book / range（与 DayShape 的形态对应）
        public String numStyle = ""; // cn / arabic / ""（无篇序、篇组数字）
        public String groupStyle = ""; // front / back / span / ""（无篇组槽）
        public String unit = "";     // 篇组/篇序用的单位字（篇/章/节…）
        public String countStyle = ""; // cn / arabic / ""（无遍数槽）
        public int sourceValue;      // 抽取时那批 ops 的遍数
        public int sourceChapter = -1;   // chapter 形态：来源篇序
        public int sourceStart = -1, sourceEnd = -1; // range 形态：来源区间
        public int uses = 1;
        public LocalDate lastUsed;

        public String sig() {
            return bookId + "|" + form + "|" + text;
        }

        boolean hasSlot(String slot) {
            return text != null && text.contains(slot);
        }
    }

    /** 模板库：一般模板（挖过槽）＋篇组绑定句（日形态签名 → 当时原话整句）。 */
    public static final class Library {
        public final List<Template> templates = new ArrayList<>();
        public final Map<String, String> bound = new HashMap<>();
    }

    // ---------------- 中文数字（1–999 解析与渲染） ----------------

    private static final String CN_DIGITS = "零一二三四五六七八九";
    private static final String CN_CHARS = "零一二三四五六七八九十百两";

    public static String toCn(int n) {
        if (n <= 0 || n > 999) return String.valueOf(n);
        if (n < 10) return String.valueOf(CN_DIGITS.charAt(n));
        if (n < 100) {
            int t = n / 10, o = n % 10;
            return (t == 1 ? "" : String.valueOf(CN_DIGITS.charAt(t))) + "十"
                    + (o == 0 ? "" : String.valueOf(CN_DIGITS.charAt(o)));
        }
        int h = n / 100, rest = n % 100;
        StringBuilder sb = new StringBuilder();
        sb.append(CN_DIGITS.charAt(h)).append("百");
        if (rest == 0) return sb.toString();
        if (rest < 10) return sb.append("零").append(CN_DIGITS.charAt(rest)).toString();
        return sb.append(toCn(rest)).toString();
    }

    /** 解析一段数字串（阿拉伯或中文，含「两」），不是数字返回 -1。 */
    public static int parseNum(String s) {
        if (s == null || s.isEmpty()) return -1;
        boolean allDigit = true;
        for (int i = 0; i < s.length(); i++) {
            if (!Character.isDigit(s.charAt(i))) { allDigit = false; break; }
        }
        if (allDigit) {
            try {
                return Integer.parseInt(s);
            } catch (Exception e) {
                return -1;
            }
        }
        int value = 0, section = 0;
        boolean any = false;
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            int d = cnDigit(c);
            if (d >= 0) {
                section = d;
                any = true;
            } else if (c == '十') {
                if (section == 0 && !any) section = 1;
                value += section * 10;
                section = 0;
                any = true;
            } else if (c == '百') {
                if (section == 0) section = 1;
                value += section * 100;
                section = 0;
                any = true;
            } else {
                return -1;
            }
        }
        return any ? value + section : -1;
    }

    private static int cnDigit(char c) {
        if (c == '两') return 2;
        int i = CN_DIGITS.indexOf(c);
        return i > 0 ? i : (c == '零' ? 0 : -1);
    }

    private static boolean isNumChar(char c) {
        return Character.isDigit(c) || CN_CHARS.indexOf(c) >= 0;
    }

    // ---------------- 抽取（落账时） ----------------

    /**
     * 从一条已落账消息抽模板：batchOps 是同批落账的 ops，原文与 ops 对位
     * 挖槽。对不上干净形态（杂烩批）返回 null（该批仍可经绑定句留存，
     * 由调用方另行处理）。
     */
    public static Template extract(String original, List<AiSuggestionEngine.OpEntry> batchOps,
                                   AiPassPlanner.Catalog catalog) {
        if (original == null || original.trim().isEmpty() || batchOps == null) return null;
        AiSuggestionEngine.DayShape shape = AiSuggestionEngine.batchShapeOf(batchOps);
        if (shape == null) return null;
        AiPassPlanner.Book book = catalog == null ? null : catalog.find(shape.bookId);
        if (book == null) return null;
        Template t = new Template();
        t.bookId = shape.bookId;
        t.sourceValue = shape.value;
        t.lastUsed = batchOps.get(0).date;
        String text = original;

        // {书}：优先带书名号的整体，其次裸书名
        String titled = "《" + book.title + "》";
        if (text.contains(titled)) {
            text = text.replace(titled, "《" + SLOT_BOOK + "》");
        } else if (text.contains(book.title)) {
            text = text.replace(book.title, SLOT_BOOK);
        }

        // {遍数}：找「<数字>遍」且数字恰等于本批遍数
        text = digCount(text, shape.value, t);

        if (shape.kind == AiSuggestionEngine.DayShape.BOOK) {
            t.form = "book";
        } else if (shape.kind == AiSuggestionEngine.DayShape.CHAPTER) {
            t.form = "chapter";
            t.sourceChapter = shape.chapterIndex;
            text = digChapter(text, book, shape.chapterIndex, t);
        } else {
            t.form = "range";
            t.sourceStart = shape.rangeStart;
            t.sourceEnd = shape.rangeEnd;
            text = digGroup(text, book, shape, t);
        }
        t.text = text;
        return t;
    }

    private static String digCount(String text, int value, Template t) {
        for (int i = 0; i < text.length(); i++) {
            if (text.charAt(i) != '遍') continue;
            int j = i - 1;
            while (j >= 0 && isNumChar(text.charAt(j))) j--;
            if (j == i - 1) continue;
            String num = text.substring(j + 1, i);
            if (parseNum(num) == value) {
                t.countStyle = Character.isDigit(num.charAt(0)) ? "arabic" : "cn";
                return text.substring(0, j + 1) + SLOT_COUNT + text.substring(i);
            }
        }
        return text;
    }

    private static String digChapter(String text, AiPassPlanner.Book book, int idx, Template t) {
        String title = idx >= 0 && idx < book.chapterTitles.size()
                ? book.chapterTitles.get(idx) : null;
        if (title != null && !title.isEmpty() && text.contains(title)) {
            t.numStyle = "name";
            return text.replace(title, SLOT_CHAPTER);
        }
        // 第<数字><单位>：单位字取篇/章/节/品/卷里与数字相邻的那个
        final String units = "篇章节品卷";
        for (int i = 0; i + 1 < text.length(); i++) {
            if (text.charAt(i) != '第') continue;
            int j = i + 1;
            while (j < text.length() && isNumChar(text.charAt(j))) j++;
            if (j == i + 1 || j >= text.length()) continue;
            if (units.indexOf(text.charAt(j)) < 0) continue;
            String num = text.substring(i + 1, j);
            if (parseNum(num) == idx + 1) {
                t.numStyle = Character.isDigit(num.charAt(0)) ? "arabic" : "cn";
                t.unit = String.valueOf(text.charAt(j));
                return text.substring(0, i + 1) + SLOT_ORDINAL + text.substring(j);
            }
        }
        return text;
    }

    private static String digGroup(String text, AiPassPlanner.Book book,
                                   AiSuggestionEngine.DayShape shape, Template t) {
        final String units = "篇章节品卷";
        int size = shape.rangeEnd - shape.rangeStart + 1;
        // 前<数字><单位>（从头一段）／后<数字><单位>（到尾一段）
        for (int i = 0; i + 1 < text.length(); i++) {
            char head = text.charAt(i);
            if (head != '前' && head != '后') continue;
            int j = i + 1;
            while (j < text.length() && isNumChar(text.charAt(j))) j++;
            if (j == i + 1 || j >= text.length()) continue;
            if (units.indexOf(text.charAt(j)) < 0) continue;
            String num = text.substring(i + 1, j);
            if (parseNum(num) != size) continue;
            boolean front = head == '前' && shape.rangeStart == 0;
            boolean back = head == '后' && shape.rangeEnd == book.chapterCount() - 1;
            if (!front && !back) continue;
            t.groupStyle = front ? "front" : "back";
            t.numStyle = Character.isDigit(num.charAt(0)) ? "arabic" : "cn";
            t.unit = String.valueOf(text.charAt(j));
            return text.substring(0, i) + SLOT_GROUP + text.substring(j + 1);
        }
        // 第<数字>到/至第<数字><单位>（区间）
        for (int i = 0; i + 1 < text.length(); i++) {
            if (text.charAt(i) != '第') continue;
            int j = i + 1;
            while (j < text.length() && isNumChar(text.charAt(j))) j++;
            if (j == i + 1 || j >= text.length()) continue;
            char sep = text.charAt(j);
            if (sep != '到' && sep != '至') continue;
            int k = j + 1;
            if (k < text.length() && text.charAt(k) == '第') k++;
            int m = k;
            while (m < text.length() && isNumChar(text.charAt(m))) m++;
            if (m == k || m >= text.length()) continue;
            if (units.indexOf(text.charAt(m)) < 0) continue;
            String numA = text.substring(i + 1, j);
            String numB = text.substring(k, m);
            if (parseNum(numA) == shape.rangeStart + 1 && parseNum(numB) == shape.rangeEnd + 1) {
                t.groupStyle = "span";
                t.numStyle = Character.isDigit(numA.charAt(0)) ? "arabic" : "cn";
                t.unit = String.valueOf(text.charAt(m));
                return text.substring(0, i) + SLOT_GROUP + text.substring(m + 1);
            }
        }
        return text;
    }

    // ---------------- 回填（出建议时） ----------------

    /** 模板里带相对日期词的，不用于今日建议（§2A：不改他的原话）。 */
    static boolean hasRelativeDateWord(String text) {
        return text != null && (text.contains("昨天") || text.contains("前天"));
    }

    /**
     * 给预测形态拼建议句：绑定句 → 一般模板 → 内置兜底，逐级降级；
     * 兜底恒有，故不返回 null。units 是 bookId → 单位字（篇/章/节）。
     */
    public static String render(AiSuggestionEngine.DayShape shape, Library lib,
                                AiPassPlanner.Catalog catalog, Map<String, String> units) {
        AiPassPlanner.Book book = catalog == null ? null : catalog.find(shape.bookId);
        String title = book != null ? book.title : shape.bookId;
        if (lib != null) {
            String bound = lib.bound.get(shape.sig());
            if (bound != null && !hasRelativeDateWord(bound)) return bound;
            Template best = null;
            for (Template t : lib.templates) {
                if (!shape.bookId.equals(t.bookId)) continue;
                if (!formOf(shape).equals(t.form)) continue;
                if (hasRelativeDateWord(t.text)) continue;
                if (!compatible(t, shape, book)) continue;
                if (best == null || t.uses > best.uses
                        || (t.uses == best.uses && t.lastUsed != null && best.lastUsed != null
                        && t.lastUsed.isAfter(best.lastUsed))) {
                    best = t;
                }
            }
            if (best != null) return fill(best, shape, book, units);
        }
        return builtin(shape, title, book, units);
    }

    private static String formOf(AiSuggestionEngine.DayShape s) {
        switch (s.kind) {
            case AiSuggestionEngine.DayShape.BOOK:
                return "book";
            case AiSuggestionEngine.DayShape.RANGE:
                return "range";
            default:
                return "chapter";
        }
    }

    /** 槽位对不上就不用：宁缺毋滥（错句式比没句式更伤信任）。 */
    private static boolean compatible(Template t, AiSuggestionEngine.DayShape s,
                                      AiPassPlanner.Book book) {
        if (!t.hasSlot(SLOT_COUNT) && t.sourceValue != s.value) return false;
        switch (s.kind) {
            case AiSuggestionEngine.DayShape.CHAPTER:
                if (t.hasSlot(SLOT_CHAPTER) || t.hasSlot(SLOT_ORDINAL)) return true;
                return t.sourceChapter == s.chapterIndex;
            case AiSuggestionEngine.DayShape.RANGE: {
                if (t.hasSlot(SLOT_GROUP)) {
                    String pos = positionClass(s, book);
                    return pos != null && pos.equals(t.groupStyle);
                }
                return t.sourceStart == s.rangeStart && t.sourceEnd == s.rangeEnd;
            }
            default:
                return true;
        }
    }

    /** 区间的位置类：贴头=front、贴尾=back、中间=span；整本区间不走 range。 */
    private static String positionClass(AiSuggestionEngine.DayShape s, AiPassPlanner.Book book) {
        if (book == null) return null;
        boolean front = s.rangeStart == 0;
        boolean back = s.rangeEnd == book.chapterCount() - 1;
        if (front && back) return null;
        if (front) return "front";
        if (back) return "back";
        return "span";
    }

    private static String fill(Template t, AiSuggestionEngine.DayShape s,
                               AiPassPlanner.Book book, Map<String, String> units) {
        String out = t.text;
        String title = book != null ? book.title : s.bookId;
        out = out.replace(SLOT_BOOK, title);
        if (out.contains(SLOT_CHAPTER)) {
            String ct = book != null && s.chapterIndex >= 0 && s.chapterIndex < book.chapterTitles.size()
                    ? book.chapterTitles.get(s.chapterIndex) : "第" + (s.chapterIndex + 1);
            out = out.replace(SLOT_CHAPTER, ct);
        }
        if (out.contains(SLOT_ORDINAL)) {
            out = out.replace(SLOT_ORDINAL, num(s.chapterIndex + 1, t.numStyle));
        }
        if (out.contains(SLOT_GROUP)) {
            out = out.replace(SLOT_GROUP, groupText(t, s, units));
        }
        if (out.contains(SLOT_COUNT)) {
            out = out.replace(SLOT_COUNT, num(s.value, t.countStyle));
        }
        return out;
    }

    private static String groupText(Template t, AiSuggestionEngine.DayShape s,
                                    Map<String, String> units) {
        String unit = t.unit != null && !t.unit.isEmpty() ? t.unit
                : (units != null && units.get(s.bookId) != null ? units.get(s.bookId) : "篇");
        int size = s.rangeEnd - s.rangeStart + 1;
        switch (t.groupStyle) {
            case "front":
                return "前" + num(size, t.numStyle) + unit;
            case "back":
                return "后" + num(size, t.numStyle) + unit;
            default:
                return "第" + num(s.rangeStart + 1, t.numStyle) + "到"
                        + num(s.rangeEnd + 1, t.numStyle) + unit;
        }
    }

    private static String num(int v, String style) {
        return "cn".equals(style) ? toCn(v) : String.valueOf(v);
    }

    /** 内置兜底句式（§2A 表）：模板库无匹配时保底，不冒充用户口吻。 */
    private static String builtin(AiSuggestionEngine.DayShape s, String title,
                                  AiPassPlanner.Book book, Map<String, String> units) {
        switch (s.kind) {
            case AiSuggestionEngine.DayShape.BOOK:
                return "《" + title + "》读了 " + s.value + " 遍";
            case AiSuggestionEngine.DayShape.RANGE: {
                String unit = units != null && units.get(s.bookId) != null
                        ? units.get(s.bookId) : "篇";
                return "《" + title + "》第 " + (s.rangeStart + 1) + " 到 " + (s.rangeEnd + 1)
                        + " " + unit + "，各读了 " + s.value + " 遍";
            }
            default: {
                String ct = book != null && s.chapterIndex >= 0
                        && s.chapterIndex < book.chapterTitles.size()
                        ? book.chapterTitles.get(s.chapterIndex)
                        : "第" + (s.chapterIndex + 1);
                return "《" + title + "》" + ct + "读了 " + s.value + " 遍";
            }
        }
    }

    private AiPhraseTemplate() {
    }
}
