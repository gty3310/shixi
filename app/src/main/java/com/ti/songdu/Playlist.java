package com.ti.songdu;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.stream.IntStream;

/**
 * 播放列表（纯逻辑，桌面 harness 直驱）：一本书里的若干篇（可不连续）、每篇读几遍、按什么顺序。
 *
 * 进度不另记账：建列表时抄下各篇当时的累计遍数（底数），此后
 * 「已读几遍＝现在的累计 − 底数」，累计来自唯一账本（ChapterStatsStore）。
 * 所以手动增减遍数、在列表外读的遍数，都如实反映在进度里。
 */
public final class Playlist {

    public static final int MAX_LISTS = 100;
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
    public final int times;
    public final Order order;
    /** 列表里的篇序（0 起），升序不重复；可以是不连续的几段 */
    private final int[] chapters;
    /** 与 chapters 一一对应的建表时累计遍数 */
    private final int[] base;

    private Playlist(String id, String name, String bookId, int[] chapters,
                     int times, Order order, int[] base) {
        this.id = id;
        this.name = name;
        this.bookId = bookId;
        this.chapters = chapters;
        this.times = times;
        this.order = order;
        this.base = base;
    }

    /** 参数不合法返回 null。chapters 会按篇序排好、去重 */
    public static Playlist create(String id, String bookTitle, String unit, String bookId,
                                  int[] chapters, int times, Order order, Totals totals) {
        if (id == null || bookId == null || order == null || totals == null) return null;
        int[] cs = normalize(chapters);
        if (cs == null || times < 1 || times > MAX_TIMES) return null;
        int[] base = new int[cs.length];
        for (int i = 0; i < base.length; i++) base[i] = totals.total(bookId, cs[i]);
        return new Playlist(id, autoName(bookTitle, unit, cs, times),
                bookId, cs, times, order, base);
    }

    private static int[] normalize(int[] chapters) {
        if (chapters == null || chapters.length == 0) return null;
        int[] cs = Arrays.stream(chapters).sorted().distinct().toArray();
        return cs[0] < 0 ? null : cs;
    }

    /** 「《论语》第6、8–20篇 ×20」：连续的篇并成一段写 */
    public static String autoName(String bookTitle, String unit, int[] chapters, int times) {
        StringBuilder range = new StringBuilder("第");
        for (int i = 0; i < chapters.length; i++) {
            int j = i;
            while (j + 1 < chapters.length && chapters[j + 1] == chapters[j] + 1) j++;
            if (i > 0) range.append('、');
            range.append(chapters[i] + 1);
            if (j > i) range.append('–').append(chapters[j] + 1);
            i = j;
        }
        return "《" + bookTitle + "》" + range + unit + " ×" + times;
    }

    public int size() {
        return chapters.length;
    }

    /** 列表里第 i 篇（按篇序）的篇序号 */
    public int chapter(int i) {
        return chapters[i];
    }

    private int indexOf(int chapterIndex) {
        int i = Arrays.binarySearch(chapters, chapterIndex);
        return i < 0 ? -1 : i;
    }

    public boolean contains(int chapterIndex) {
        return indexOf(chapterIndex) >= 0;
    }

    /** 某篇在本列表里已读几遍（0..times） */
    public int done(int chapterIndex, Totals totals) {
        int i = indexOf(chapterIndex);
        if (i < 0) return 0;
        int d = totals.total(bookId, chapterIndex) - base[i];
        return Math.max(0, Math.min(times, d));
    }

    public boolean finished(Totals totals) {
        for (int c : chapters) if (done(c, totals) < times) return false;
        return true;
    }

    // ---------------- 播放顺序：展开成 size×times 步 ----------------

    public int steps() {
        return size() * times;
    }

    public int chapterAt(int step) {
        return chapters[order == Order.PER_CHAPTER ? step / times : step % size()];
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
        JSONArray c = new JSONArray();
        for (int v : chapters) c.put(v);
        return new JSONObject().put("id", id).put("name", name).put("bookId", bookId)
                .put("chapters", c).put("times", times)
                .put("order", order.wire()).put("base", b);
    }

    public static Playlist fromJson(JSONObject o) {
        if (o == null) return null;
        String id = o.optString("id", "");
        String bookId = o.optString("bookId", "");
        int times = o.optInt("times", 0);
        Order order = Order.fromWire(o.optString("order", ""));
        JSONArray b = o.optJSONArray("base");
        int[] cs = readChapters(o);
        if (id.isEmpty() || bookId.isEmpty() || order == null || b == null || cs == null) return null;
        if (times < 1 || times > MAX_TIMES || b.length() != cs.length) return null;
        int[] base = new int[b.length()];
        for (int i = 0; i < base.length; i++) base[i] = b.optInt(i, 0);
        return new Playlist(id, o.optString("name", ""), bookId, cs, times, order, base);
    }

    /** v1.51.0 存的是起止篇（first/last），读成同样的篇序表；base 本就按篇对齐 */
    private static int[] readChapters(JSONObject o) {
        JSONArray c = o.optJSONArray("chapters");
        if (c != null) {
            int[] cs = new int[c.length()];
            for (int i = 0; i < cs.length; i++) cs[i] = c.optInt(i, -1);
            int[] n = normalize(cs);
            // 必须本就升序不重复，否则与 base 对不上
            return n != null && Arrays.equals(n, cs) ? cs : null;
        }
        int first = o.optInt("first", -1);
        int last = o.optInt("last", -1);
        if (first < 0 || last < first || last - first >= 2000) return null;
        return IntStream.rangeClosed(first, last).toArray();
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
