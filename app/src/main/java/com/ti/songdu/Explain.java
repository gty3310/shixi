package com.ti.songdu;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.List;

/**
 * 选句「查询 · 问 AI」的纯逻辑：组请求、解析与校验响应、缓存键、摘入笔记的文本。
 * 网络在 AiChatClient.explain，界面在 ReaderActivity；这里不碰 Android，桌面 harness 覆盖。
 *
 * 一次查询＝一段原文（选中的连续几句）＋若干快捷项（可多选）＋可选的一句问题。
 * 云端 shixi-chat 的 kind="explain" 通道联网检索后，按快捷项分节、每节若干「点」返回；
 * 每一点可带一个出处（谁、哪本书哪一篇、引文原句、网页），出处是否核实由云端判定：
 * 引文在它给的网页里确实找得到才算核实（verified）。界面据此分三种标法：
 * 核实的名家出处（红字可点）、没核实的出处（灰字注明未核实）、没有出处（灰字 AI 概括）。
 *
 * 失败口径与记遍数一致：fail-closed——响应不合契约就整体判失败，不拼半截内容给人看。
 */
public final class Explain {

    /** 快捷项（顺序即界面顺序，也是请求里的规范名） */
    public static final String[] CHIPS = {"字词解释", "白话翻译", "出处背景", "历代怎么讲"};

    /** 默认勾选的快捷项 */
    public static final String[] DEFAULT_CHIPS = {"字词解释", "白话翻译"};

    /** 问题与原文的长度上限（云端再钳一遍） */
    public static final int MAX_ASK = 300;
    public static final int MAX_TEXT = 800;

    public static final class Source {
        public String author = "", work = "", locator = "", quote = "", url = "";
        public boolean verified;

        /** 行内标注：作者＋书名，如「朱熹《论语集注》」 */
        public String label() {
            String a = author == null ? "" : author.trim();
            String w = work == null ? "" : work.trim();
            if (!w.isEmpty() && !w.startsWith("《")) w = "《" + w + "》";
            String s = (a + w).trim();
            return s.isEmpty() ? "网页" : s;
        }

        /** 展开后的「出处 · …」行 */
        public String where() {
            String l = locator == null ? "" : locator.trim();
            return l.isEmpty() ? label() : label() + " · " + l;
        }
    }

    public static final class Point {
        public String text = "";
        /** 可为 null：AI 自己的概括，没有出处 */
        public Source source;
    }

    public static final class Section {
        /** 快捷项名，或「你问」「追问」 */
        public String chip = "";
        /** 显示的标题（「你问」「追问」带上问题本身） */
        public String title = "";
        public final List<Point> points = new ArrayList<>();
    }

    public static final class Result {
        public final List<Section> sections = new ArrayList<>();
        public String model = "";
    }

    /** 规整快捷项：只认 CHIPS 里的，去重，按 CHIPS 的顺序排 */
    public static List<String> normalizeChips(List<String> raw) {
        List<String> out = new ArrayList<>();
        if (raw == null) return out;
        for (String c : CHIPS) if (raw.contains(c)) out.add(c);
        return out;
    }

    /** 能不能发：至少勾一个快捷项，或写了问题 */
    public static boolean canAsk(List<String> chips, String ask) {
        return !normalizeChips(chips).isEmpty() || (ask != null && !ask.trim().isEmpty());
    }

    private static String clip(String s, int max) {
        if (s == null) return "";
        String t = s.trim();
        if (t.codePointCount(0, t.length()) <= max) return t;
        return t.substring(0, t.offsetByCodePoints(0, max));
    }

    /**
     * 组请求。text 是选中的原文（不含拼音），bookTitle/chapterTitle 帮模型定位出处；
     * followup 非空时是「追问」：prior 是这张卡已有的内容摘要，回答只回一节。
     */
    public static String buildRequestJson(String text, String altText, String bookTitle,
                                          String chapterTitle, List<String> chips, String ask,
                                          String followup, String prior) {
        try {
            JSONObject o = new JSONObject();
            o.put("kind", "explain");
            String t = clip(text, MAX_TEXT);
            o.put("text", t);
            // 另一种字形（繁↔简）：与 text 不同才带，服务端据此在简体或繁体网页里都能找到原文
            String alt = clip(altText, MAX_TEXT);
            if (!alt.isEmpty() && !alt.equals(t)) o.put("alt", alt);
            o.put("book", clip(bookTitle, 100));
            o.put("chapter", clip(chapterTitle, 100));
            o.put("chips", new JSONArray(normalizeChips(chips)));
            o.put("ask", clip(ask, MAX_ASK));
            if (followup != null && !followup.trim().isEmpty()) {
                o.put("followup", clip(followup, MAX_ASK));
                o.put("prior", clip(prior, 3000));
            }
            return o.toString();
        } catch (Exception e) {
            return null;
        }
    }

    private static String str(JSONObject o, String k, int max) {
        Object v = o.opt(k);
        return v instanceof String ? clip((String) v, max) : "";
    }

    /**
     * 解析并校验响应；不合契约返回 null（fail-closed）。
     * 合法：ok=true、sections 非空、每节 title 非空且至少一点、每点 text 非空；
     * source 可缺省或为 null，给了就至少要有作者或书名，引文只在核实时原样保留，
     * 网址只认 http(s)。
     */
    public static Result parseResponse(String json) {
        try {
            JSONObject root = new JSONObject(json);
            if (!root.optBoolean("ok", false)) return null;
            JSONArray secs = root.optJSONArray("sections");
            if (secs == null || secs.length() == 0) return null;
            Result r = new Result();
            r.model = str(root, "model", 100);
            for (int i = 0; i < secs.length() && i < 8; i++) {
                JSONObject so = secs.optJSONObject(i);
                if (so == null) return null;
                Section sec = new Section();
                sec.chip = str(so, "chip", 20);
                sec.title = str(so, "title", 340);
                if (sec.title.isEmpty()) sec.title = sec.chip;
                if (sec.title.isEmpty()) return null;
                JSONArray pts = so.optJSONArray("points");
                if (pts == null || pts.length() == 0) return null;
                for (int j = 0; j < pts.length() && j < 12; j++) {
                    JSONObject po = pts.optJSONObject(j);
                    if (po == null) return null;
                    Point p = new Point();
                    p.text = str(po, "text", 1200);
                    if (p.text.isEmpty()) return null;
                    JSONObject src = po.optJSONObject("source");
                    if (src != null) {
                        Source s = new Source();
                        s.author = str(src, "author", 40);
                        s.work = str(src, "work", 60);
                        s.locator = str(src, "locator", 80);
                        s.quote = str(src, "quote", 400);
                        String url = str(src, "url", 500);
                        s.url = url.startsWith("https://") || url.startsWith("http://") ? url : "";
                        s.verified = src.optBoolean("verified", false) && !s.quote.isEmpty()
                                && !s.url.isEmpty();
                        if (!s.author.isEmpty() || !s.work.isEmpty()) p.source = s;
                    }
                    sec.points.add(p);
                }
                r.sections.add(sec);
            }
            return r;
        } catch (Exception e) {
            return null;
        }
    }

    /**
     * 缓存键：同一本书、同一段（段首段尾句 id）、同一组快捷项、同一句问题。
     * 同样的内容再查一次直接用存下的，不重新联网、不花钱。
     */
    public static String cacheKey(String bookId, String firstSentId, String lastSentId,
                                  List<String> chips, String ask) {
        StringBuilder sb = new StringBuilder();
        sb.append(bookId).append('|').append(firstSentId).append('|').append(lastSentId).append('|');
        sb.append(String.join(",", normalizeChips(chips))).append('|');
        sb.append(ask == null ? "" : ask.trim());
        return sb.toString();
    }

    /** 一点的纯文本（摘入、复制用）：正文＋行内出处 */
    public static String pointText(Point p) {
        if (p.source == null) return p.text;
        return p.text + " ——" + p.source.label() + (p.source.verified ? "" : "（未核实）");
    }

    /** 一节摘入笔记的文本：【标题】＋各点 */
    public static String sectionExcerpt(Section s) {
        StringBuilder sb = new StringBuilder();
        sb.append('【').append(s.title).append('】');
        for (int i = 0; i < s.points.size(); i++) {
            if (i > 0) sb.append('\n');
            sb.append(pointText(s.points.get(i)));
        }
        return sb.toString();
    }

    /** 整张卡的文本（复制、追问时给云端的上文） */
    public static String fullText(Result r) {
        StringBuilder sb = new StringBuilder();
        for (Section s : r.sections) {
            if (sb.length() > 0) sb.append("\n\n");
            sb.append(sectionExcerpt(s));
        }
        return sb.toString();
    }

    /** 把追问的回答接到卡片后面（返回新 Result，原对象不动） */
    public static Result append(Result base, Result more, String followup) {
        Result out = new Result();
        out.model = base.model;
        out.sections.addAll(base.sections);
        for (Section s : more.sections) {
            Section c = new Section();
            c.chip = "追问";
            c.title = "追问：" + clip(followup, MAX_ASK);
            c.points.addAll(s.points);
            out.sections.add(c);
            break; // 追问只接一节
        }
        return out;
    }

    /** Result → JSON（缓存落盘用，和响应同形） */
    public static String toJson(Result r) {
        try {
            JSONObject root = new JSONObject();
            root.put("ok", true);
            root.put("model", r.model);
            JSONArray secs = new JSONArray();
            for (Section s : r.sections) {
                JSONObject so = new JSONObject();
                so.put("chip", s.chip);
                so.put("title", s.title);
                JSONArray pts = new JSONArray();
                for (Point p : s.points) {
                    JSONObject po = new JSONObject();
                    po.put("text", p.text);
                    if (p.source != null) {
                        JSONObject src = new JSONObject();
                        src.put("author", p.source.author);
                        src.put("work", p.source.work);
                        src.put("locator", p.source.locator);
                        src.put("quote", p.source.quote);
                        src.put("url", p.source.url);
                        src.put("verified", p.source.verified);
                        po.put("source", src);
                    }
                    pts.put(po);
                }
                so.put("points", pts);
                secs.put(so);
            }
            root.put("sections", secs);
            return root.toString();
        } catch (Exception e) {
            return null;
        }
    }

    private Explain() {
    }
}
