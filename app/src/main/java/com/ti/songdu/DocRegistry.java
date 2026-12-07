package com.ti.songdu;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.List;

/**
 * 导入文档登记表的数据与编解码（纯逻辑，桌面 harness 配 org.json 直驱；落盘在 {@link DocStore}）。
 *
 * 只存文档元数据——书名、来源格式、导入时间、章数、句数、字数、全文指纹、墓碑字段，
 * **不存任何遍数或进度**（遍数读 chapter_stats，位置读 BookPosition；导入阅读器设计
 * 定稿 §3.2、§5.2，不触红线一）。
 *
 * 删除留墓碑（定稿 §2.6）：条目不移除，记 deletedAt；标题即删时的快照，统计页按它显示
 * 「（已删）书名」。墓碑的 bookId 永不复用（uuid 生成，本来也不会撞）。
 */
public final class DocRegistry {

    public static final String PREFIX = "ud_";

    public static final class Entry {
        public String bookId, title, format, fingerprint;
        public long importedAt, deletedAt;
        public int chapters, sentences, chars;

        public boolean deleted() { return deletedAt > 0; }

        /** 统计页等处显示的书名：墓碑加「（已删）」 */
        public String displayTitle() { return deleted() ? "（已删）" + title : title; }
    }

    public final List<Entry> entries = new ArrayList<>();

    public static boolean isUserDoc(String bookId) {
        return bookId != null && bookId.startsWith(PREFIX);
    }

    /** 新 bookId：ud_＋32 位十六进制 uuid（不含冒号与竖线：作文件名与账键都安全） */
    /** 伪曲目（纯逻辑，DocStore.pseudoTrack 的实现）：contentId 必设为 ud_ id；墓碑/空返回 null */
    public static Track pseudoTrack(Entry e) {
        if (e == null || e.deleted() || !isUserDoc(e.bookId)) return null;
        Track t = new Track(e.bookId, "", e.title, e.title, 0, 0, 0, Track.KIND_DOC);
        t.contentId = e.bookId;
        return t;
    }

    public static String newBookId() {
        return PREFIX + java.util.UUID.randomUUID().toString().replace("-", "");
    }

    public Entry get(String bookId) {
        for (Entry e : entries) if (e.bookId.equals(bookId)) return e;
        return null;
    }

    /** 在册（未删）的文档，按导入先后 */
    public List<Entry> live() {
        List<Entry> out = new ArrayList<>();
        for (Entry e : entries) if (!e.deleted()) out.add(e);
        return out;
    }

    /** 同一份文字是否已导入过（只看在册的；删掉的不拦） */
    public Entry findLiveByFingerprint(String fp) {
        if (fp == null || fp.isEmpty()) return null;
        for (Entry e : entries) if (!e.deleted() && fp.equals(e.fingerprint)) return e;
        return null;
    }

    public String encode() throws Exception {
        JSONArray arr = new JSONArray();
        for (Entry e : entries) {
            JSONObject o = new JSONObject();
            o.put("bookId", e.bookId);
            o.put("title", e.title == null ? "" : e.title);
            o.put("format", e.format == null ? "" : e.format);
            o.put("fingerprint", e.fingerprint == null ? "" : e.fingerprint);
            o.put("importedAt", e.importedAt);
            o.put("deletedAt", e.deletedAt);
            o.put("chapters", e.chapters);
            o.put("sentences", e.sentences);
            o.put("chars", e.chars);
            arr.put(o);
        }
        JSONObject root = new JSONObject();
        root.put("version", 1);
        root.put("docs", arr);
        return root.toString();
    }

    /** 坏文件或空串返回空表（不抛）；单条坏条目跳过 */
    public static DocRegistry decode(String json) {
        DocRegistry r = new DocRegistry();
        if (json == null || json.isEmpty()) return r;
        try {
            JSONArray arr = new JSONObject(json).optJSONArray("docs");
            if (arr == null) return r;
            for (int i = 0; i < arr.length(); i++) {
                JSONObject o = arr.optJSONObject(i);
                if (o == null) continue;
                String id = o.optString("bookId", "");
                if (!isUserDoc(id)) continue;
                Entry e = new Entry();
                e.bookId = id;
                e.title = o.optString("title", "");
                e.format = o.optString("format", "");
                e.fingerprint = o.optString("fingerprint", "");
                e.importedAt = o.optLong("importedAt", 0);
                e.deletedAt = o.optLong("deletedAt", 0);
                e.chapters = o.optInt("chapters", 0);
                e.sentences = o.optInt("sentences", 0);
                e.chars = o.optInt("chars", 0);
                r.entries.add(e);
            }
        } catch (Exception ignored) {
            r.entries.clear();
        }
        return r;
    }
}
