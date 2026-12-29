package com.ti.songdu;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.List;

/**
 * 播放列表（纯逻辑，桌面 harness 直驱）：一本书的连续若干篇、每篇读几遍、按什么顺序。
 *
 * 进度不另记账：建列表时抄下各篇当时的累计遍数（底数），此后
 * 「已读几遍＝现在的累计 − 底数」，累计来自唯一账本（ChapterStatsStore）。
 * 所以手动增减遍数、在列表外读的遍数，都如实反映在进度里。
 */
public final class Playlist {

    public static final int MAX_LISTS = 5;
    public static final int MAX_TIMES = 99;

    public enum Order {
        /** 逐篇连读：一篇连读几遍，再下一篇 */
        PER_CHAPTER,
        /** 整轮循环：全部读完一遍，再来下一轮 */
        ROUNDS;

        public String label() {
            return this == PER_CHAPTER ? "逐篇连读" : "整轮循环";
        }

        public String wire() {
            return this == PER_CHAPTER ? "per_chapter" : "rounds";
        }

        /** 不认识的值返回 null */
        public static Order fromWire(String s) {
            if ("per_chapter".equals(s)) return PER_CHAPTER;
            if ("rounds".equals(s)) return ROUNDS;
            return null;
        }
    }

    /** 某篇现在的累计遍数（账本口径） */
    public interface Totals {
        int total(String bookId, int chapterIndex);
    }

    public final String id;
    public final String name;
    public final String bookId;
    /** 起止篇（0 起，含两端） */
    public final int first;
    public final int last;
    public final int times;
    public final Order order;
    private final int[] base;

    private Playlist(String id, String name, String bookId, int first, int last,
                     int times, Order order, int[] base) {
        this.id = id;
        this.name = name;
        this.bookId = bookId;
        this.first = first;
        this.last = last;
        this.times = times;
        this.order = order;
        this.base = base;
    }

    /** 参数不合法返回 null */
    public static Playlist create(String id, String bookTitle, String unit, String bookId,
                                  int first, int last, int times, Order order, Totals totals) {
        if (id == null || bookId == null || order == null || totals == null) return null;
        if (first < 0 || last < first || times < 1 || times > MAX_TIMES) return null;
        int[] base = new int[last - first + 1];
        for (int i = 0; i < base.length; i++) base[i] = totals.total(bookId, first + i);
        return new Playlist(id, autoName(bookTitle, unit, first, last, times),
                bookId, first, last, times, order, base);
    }

    public static String autoName(String bookTitle, String unit, int first, int last, int times) {
        String range = first == last ? "第" + (first + 1) + unit
                : "第" + (first + 1) + "–" + (last + 1) + unit;
        return "《" + bookTitle + "》" + range + " ×" + times;
    }

    public int size() {
        return last - first + 1;
    }

    public boolean contains(int chapterIndex) {
        return chapterIndex >= first && chapterIndex <= last;
    }

    /** 某篇在本列表里已读几遍（0..times） */
    public int done(int chapterIndex, Totals totals) {
        if (!contains(chapterIndex)) return 0;
        int d = totals.total(bookId, chapterIndex) - base[chapterIndex - first];
        return Math.max(0, Math.min(times, d));
    }

    public boolean finished(Totals totals) {
        for (int c = first; c <= last; c++) if (done(c, totals) < times) return false;
        return true;
    }

    // ---------------- 播放顺序：展开成 size×times 步 ----------------

    public int steps() {
        return size() * times;
    }

    public int chapterAt(int step) {
        return first + (order == Order.PER_CHAPTER ? step / times : step % size());
    }

    /** 这一步是该篇的第几遍（0 起） */
    private int passAt(int step) {
        return order == Order.PER_CHAPTER ? step % times : step / size();
    }

    private boolean stepDone(int step, Totals totals) {
        return done(chapterAt(step), totals) > passAt(step);
    }

    /**
     * 点某一篇的播放钮从哪一步起：该篇第一个没读的那一遍；该篇已读够则从它的第一步起。
     * 不在列表里返回 -1。
     */
    public int startStep(int chapterIndex, Totals totals) {
        if (!contains(chapterIndex)) return -1;
        int firstStep = -1;
        for (int s = 0; s < steps(); s++) {
            if (chapterAt(s) != chapterIndex) continue;
            if (firstStep < 0) firstStep = s;
            if (!stepDone(s, totals)) return s;
        }
        return firstStep;
    }

    /**
     * 这一步播完后的下一步；没有了返回 -1。skipDone=true 时跳过已经读够的步
     * （接着上次读）；重播一个已读完的列表时传 false，从头到尾照播。
     */
    public int nextStep(int step, boolean skipDone, Totals totals) {
        for (int s = step + 1; s < steps(); s++) {
            if (!skipDone || !stepDone(s, totals)) return s;
        }
        return -1;
    }

    // ---------------- 存取 ----------------

    public JSONObject toJson() throws JSONException {
        JSONArray b = new JSONArray();
        for (int v : base) b.put(v);
        return new JSONObject().put("id", id).put("name", name).put("bookId", bookId)
                .put("first", first).put("last", last).put("times", times)
                .put("order", order.wire()).put("base", b);
    }

    public static Playlist fromJson(JSONObject o) {
        if (o == null) return null;
        String id = o.optString("id", "");
        String bookId = o.optString("bookId", "");
        int first = o.optInt("first", -1);
        int last = o.optInt("last", -1);
        int times = o.optInt("times", 0);
        Order order = Order.fromWire(o.optString("order", ""));
        JSONArray b = o.optJSONArray("base");
        if (id.isEmpty() || bookId.isEmpty() || order == null || b == null) return null;
        if (first < 0 || last < first || times < 1 || times > MAX_TIMES
                || b.length() != last - first + 1) return null;
        int[] base = new int[b.length()];
        for (int i = 0; i < base.length; i++) base[i] = b.optInt(i, 0);
        return new Playlist(id, o.optString("name", ""), bookId, first, last, times, order, base);
    }

    /** 整表解析：坏条目丢弃，最多 MAX_LISTS 个 */
    public static List<Playlist> parseAll(String json) {
        List<Playlist> out = new ArrayList<>();
        if (json == null || json.isEmpty()) return out;
        try {
            JSONArray a = new JSONArray(json);
            for (int i = 0; i < a.length() && out.size() < MAX_LISTS; i++) {
                Playlist p = fromJson(a.optJSONObject(i));
                if (p != null) out.add(p);
            }
        } catch (JSONException ignored) {
        }
        return out;
    }

    public static String toJsonAll(List<Playlist> lists) {
        JSONArray a = new JSONArray();
        for (Playlist p : lists) {
            try {
                a.put(p.toJson());
            } catch (JSONException ignored) {
            }
        }
        return a.toString();
    }
}
