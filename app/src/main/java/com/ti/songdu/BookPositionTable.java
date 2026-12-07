package com.ti.songdu;

import org.json.JSONObject;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 导入阅读器第 2 步（DESIGN「BookPosition」）：按书的位置表——纯逻辑，桌面 harness 直驱。
 *
 * 每本书一条位置记录（论语也是整本一条，C 决议），外加「最近一本」指针；
 * 记录与指针在同一次编码里一起落盘，不存在两份各写各的。
 * 键＝内容包 bookId；无配套原文的曲目用 {@code track:<trackId>} 兜底。
 *
 * 坐标口径：
 *  - flat 为整本全局句号（论语单篇 Book 的局部句号＋flatBase），
 *  - chapter 为整本篇章号（论语加上篇号），
 *  - posMs 为该记录曲目内的播放进度。
 *
 * 第 3 步（按书恢复）口径：
 *  - 同一本书、同一条音频（trackId）的写入是延续：阅读页写句、播放写进度，互不覆盖；
 *  - 换了音频（论语换篇、换一条绑同书的音频）就起一条新记录——一书一条，旧的作废；
 *  - 装载起播（{@link #startTrack}）不是续播时也起新记录：从头/点句/章级起播的
 *    那一刻，旧句已不代表「停在哪」，留着会把阅读页带回旧句；
 *  - 读 B 书只动 B 的记录，A 的记录原样保留（「读 B 书不丢 A 书位置」）。
 */
public final class BookPositionTable {

    public static final String TRACK_KEY_PREFIX = "track:";
    /** 表最多留多少本，按 updatedAt 淘汰最旧的（最近一本永不淘汰） */
    public static final int MAX_BOOKS = 200;

    public static final class Rec {
        public String key = "";
        public String trackId = "";
        public String bookId = "";
        public int chapter = -1;
        public int flat = -1;
        public long posMs = 0;
        public long updatedAt = 0;

        Rec copy() {
            Rec r = new Rec();
            r.key = key;
            r.trackId = trackId;
            r.bookId = bookId;
            r.chapter = chapter;
            r.flat = flat;
            r.posMs = posMs;
            r.updatedAt = updatedAt;
            return r;
        }
    }

    private String recent = "";
    private final Map<String, Rec> books = new LinkedHashMap<>();

    /** 位置键：有内容包用 bookId，否则 track:<trackId>；两者皆空返回 null */
    public static String keyFor(String bookId, String trackId) {
        if (bookId != null && !bookId.isEmpty()) return bookId;
        if (trackId != null && !trackId.isEmpty()) return TRACK_KEY_PREFIX + trackId;
        return null;
    }

    public boolean isEmpty() {
        return books.isEmpty();
    }

    /** 最近一本的记录副本；没有时返回 null */
    public Rec recent() {
        Rec r = books.get(recent);
        return r == null ? null : r.copy();
    }

    /** 某本书的记录副本；没有时返回 null */
    public Rec get(String key) {
        Rec r = key == null ? null : books.get(key);
        return r == null ? null : r.copy();
    }

    /** 某本书、且正是这条音频产生的记录；书没记录或记录属于别的音频时返回 null */
    public Rec forTrack(String key, String trackId) {
        Rec r = get(key);
        return r != null && trackId != null && trackId.equals(r.trackId) ? r : null;
    }

    /** 按 updatedAt 从新到旧的全部记录副本（冷启选「最近一条可播的」用） */
    public List<Rec> byRecency() {
        List<Rec> all = new ArrayList<>();
        for (Rec r : books.values()) all.add(r.copy());
        Collections.sort(all, (a, b) -> Long.compare(b.updatedAt, a.updatedAt));
        return all;
    }

    public int size() {
        return books.size();
    }

    /**
     * 阅读页落盘：曲目＋书＋篇＋句；进度保留既有值。
     * 本书记录属于别的音频时新起一条（进度归 0）。
     */
    public void updateReader(String key, String bookId, String trackId,
                             int chapter, int flat, long now) {
        if (key == null || trackId == null || trackId.isEmpty()) return;
        Rec r = continuing(key, trackId) ? books.get(key) : fresh(key, trackId);
        r.bookId = bookId == null ? "" : bookId;
        r.chapter = chapter;
        r.flat = flat;
        commit(r, now);
    }

    /**
     * 播放服务进度落盘（暂停/切走/周期落盘）：只更新曲目与进度。
     * 本书记录属于别的音频时新起一条（篇/句作废，等阅读页重写）。
     */
    public void touchTrack(String key, String bookId, String trackId, long posMs, long now) {
        write(key, bookId, trackId, posMs, true, now);
    }

    /**
     * 播放服务装载起播：{@code resumed}＝本次是续播（按书续播、冷启恢复、同曲重装），
     * 是则与 touchTrack 同；否则（从头、点句、章级、连播进下一曲）起新记录，旧句作废。
     */
    public void startTrack(String key, String bookId, String trackId, long posMs,
                           boolean resumed, long now) {
        write(key, bookId, trackId, posMs, resumed, now);
    }

    private void write(String key, String bookId, String trackId, long posMs,
                       boolean keepSentence, long now) {
        if (key == null || trackId == null || trackId.isEmpty()) return;
        Rec r;
        if (keepSentence && continuing(key, trackId)) {
            r = books.get(key);
        } else {
            r = fresh(key, trackId);
            r.bookId = bookId == null ? "" : bookId;
        }
        r.posMs = Math.max(0, posMs);
        commit(r, now);
    }

    private boolean continuing(String key, String trackId) {
        Rec r = books.get(key);
        return r != null && trackId.equals(r.trackId);
    }

    private static Rec fresh(String key, String trackId) {
        Rec r = new Rec();
        r.key = key;
        r.trackId = trackId;
        return r;
    }

    private void commit(Rec r, long now) {
        r.updatedAt = now;
        books.put(r.key, r);
        recent = r.key;
        prune();
    }

    private void prune() {
        if (books.size() <= MAX_BOOKS) return;
        List<Rec> all = new ArrayList<>(books.values());
        Collections.sort(all, (a, b) -> Long.compare(a.updatedAt, b.updatedAt));
        for (Rec r : all) {
            if (books.size() <= MAX_BOOKS) break;
            if (!r.key.equals(recent)) books.remove(r.key);
        }
    }

    // ---------- 旧位置迁移 ----------

    /**
     * 由旧 LastPosition 单串建表：旧串的 flat/chapter 是阅读页 Book 的局部坐标，
     * 迁移时加上调用方算好的基址换成整本坐标。旧串无效返回空表。
     */
    public static BookPositionTable fromLegacy(LastPosition.Data old, String key,
                                               int chapterBase, int flatBase, long now) {
        BookPositionTable t = new BookPositionTable();
        if (old == null || key == null || old.trackId == null || old.trackId.isEmpty()) return t;
        Rec r = fresh(key, old.trackId);
        r.bookId = old.bookId == null ? "" : old.bookId;
        r.chapter = old.chapter >= 0 ? old.chapter + Math.max(0, chapterBase) : -1;
        r.flat = old.flat >= 0 ? old.flat + Math.max(0, flatBase) : -1;
        r.posMs = Math.max(0, old.posMs);
        t.commit(r, now);
        return t;
    }

    // ---------- 编解码 ----------

    public String encode() {
        try {
            JSONObject root = new JSONObject();
            root.put("version", 1);
            root.put("recent", recent);
            JSONObject bs = new JSONObject();
            for (Rec r : books.values()) {
                JSONObject o = new JSONObject();
                o.put("t", r.trackId);
                o.put("b", r.bookId);
                o.put("c", r.chapter);
                o.put("f", r.flat);
                o.put("p", r.posMs);
                o.put("u", r.updatedAt);
                bs.put(r.key, o);
            }
            root.put("books", bs);
            return root.toString();
        } catch (Exception e) {
            return "{}";
        }
    }

    /** 坏串、空串返回空表；单条坏记录跳过；最近指针悬空时清空 */
    public static BookPositionTable decode(String raw) {
        BookPositionTable t = new BookPositionTable();
        if (raw == null || raw.isEmpty()) return t;
        try {
            JSONObject root = new JSONObject(raw);
            JSONObject bs = root.optJSONObject("books");
            if (bs != null) {
                Iterator<String> it = bs.keys();
                while (it.hasNext()) {
                    String k = it.next();
                    JSONObject o = bs.optJSONObject(k);
                    if (k.isEmpty() || o == null) continue;
                    String tid = o.optString("t", "");
                    if (tid.isEmpty()) continue;
                    Rec r = fresh(k, tid);
                    r.bookId = o.optString("b", "");
                    r.chapter = o.optInt("c", -1);
                    r.flat = o.optInt("f", -1);
                    r.posMs = Math.max(0, o.optLong("p", 0));
                    r.updatedAt = o.optLong("u", 0);
                    t.books.put(k, r);
                }
            }
            String rc = root.optString("recent", "");
            t.recent = t.books.containsKey(rc) ? rc : "";
        } catch (Exception e) {
            return new BookPositionTable();
        }
        return t;
    }
}
