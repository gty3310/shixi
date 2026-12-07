package com.ti.songdu;

import org.json.JSONArray;
import org.json.JSONObject;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;

/**
 * DocModel → 内容包 JSON（导入阅读器设计定稿 §3.2；纯逻辑，桌面 harness 配 org.json 直驱）。
 *
 * 与 v1.8.2「用户导入内容包」同一格式、同一读法（ContentRepo.parseBook）：
 *  - 章 id c1、c2…（只作内容包内部定位；账按章序号记，章表导入后冻结）；
 *  - 句 id s1、s2…全书连续编号；每段经 {@link DocSentenceSplitter} 以 120 字上限分句；
 *  - 句子全标 noAudio（无时间轴）、pinyin 为空数组；
 *  - 只有一份原文，textS 与 textT 都放这份（同 v1.8.2 先例；繁简转换日后由统一的
 *    转换库现转，不在数据里存第二份）。
 */
public final class DocPack {

    public static final class Result {
        public final String json;
        public final int chapters, sentences, chars;
        Result(String json, int chapters, int sentences, int chars) {
            this.json = json; this.chapters = chapters; this.sentences = sentences; this.chars = chars;
        }
    }

    private DocPack() {}

    public static Result build(DocModel m, String bookId) throws DocImportError {
        try {
            JSONArray chs = new JSONArray();
            int sid = 0, chars = 0;
            for (int i = 0; i < m.chapters.size(); i++) {
                DocModel.Chapter c = m.chapters.get(i);
                JSONArray ss = new JSONArray();
                for (String p : c.paragraphs) {
                    for (String s : DocSentenceSplitter.split(p, DocSentenceSplitter.MAX_SENTENCE)) {
                        JSONObject so = new JSONObject();
                        so.put("id", "s" + (++sid));
                        so.put("noAudio", true);
                        so.put("textS", s);
                        so.put("textT", s);
                        so.put("pinyin", new JSONArray());
                        ss.put(so);
                        chars += DocModel.chars(s);
                    }
                }
                if (ss.length() == 0) continue;
                JSONObject co = new JSONObject();
                co.put("id", "c" + (chs.length() + 1));
                co.put("title", c.title == null ? "" : c.title);
                co.put("sentences", ss);
                chs.put(co);
            }
            if (sid == 0) throw new DocImportError(DocImportError.Kind.EMPTY, "没有读到正文");
            JSONObject doc = new JSONObject();
            doc.put("bookId", bookId);
            doc.put("title", m.title == null ? "" : m.title);
            doc.put("audioDurationMs", 0);
            doc.put("chapters", chs);
            return new Result(doc.toString(), chs.length(), sid, chars);
        } catch (DocImportError e) {
            throw e;
        } catch (Exception e) {
            throw new DocImportError(DocImportError.Kind.BROKEN, "整理正文时出错");
        }
    }

    /**
     * 全文指纹（SHA-256，十六进制）：只看正文字符、不看空白与分章，同一份文字
     * 换了换行或切章方式指纹仍相同。只存在登记表里，用来提示「已导入过」。
     */
    public static String fingerprint(DocModel m) {
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            for (DocModel.Chapter c : m.chapters) {
                for (String p : c.paragraphs) {
                    StringBuilder sb = new StringBuilder();
                    for (int i = 0; i < p.length(); ) {
                        int cp = p.codePointAt(i);
                        i += Character.charCount(cp);
                        if (!Character.isWhitespace(cp) && cp != 0x3000) sb.appendCodePoint(cp);
                    }
                    md.update(sb.toString().getBytes(StandardCharsets.UTF_8));
                }
            }
            StringBuilder hex = new StringBuilder();
            for (byte b : md.digest()) hex.append(String.format("%02x", b));
            return hex.toString();
        } catch (Exception e) {
            return "";
        }
    }
}
