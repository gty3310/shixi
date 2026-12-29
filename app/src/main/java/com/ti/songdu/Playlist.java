package com.ti.songdu;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;

/**
 * 播放列表（纯逻辑，桌面 harness 直驱）：若干篇（可以跨书、不必连续，按给定先后）、每篇读几遍、按什么顺序。
 *
 * 进度不另记账：建列表时抄下各篇当时的累计遍数（底数），此后
 * 「已读几遍＝现在的累计 − 底数」，累计来自唯一账本（ChapterStatsStore）。
 * 所以手动增减遍数、在列表外读的遍数，都如实反映在进度里。
 */
public final class Playlist {

    public static final int MAX_LISTS = 100;
    public static final int MAX_TIMES = 99;
    public static final int MAX_ITEMS = 2000;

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

    /** 列表里的一篇 */
    public static final class Item {
        public final String bookId;
        /** 篇序（0 起） */
        public final int chapter;

        public Item(String bookId, int chapter) {
            this.bookId = bookId;
            this.chapter = chapter;
        }

        @Override
        public boolean equals(Object o) {
            return o instanceof Item && ((Item) o).chapter == chapter
                    && ((Item) o).bookId.equals(bookId);
        }

        @Override
        public int hashCode() {
            return bookId.hashCode() * 31 + chapter;
        }
    }

    /** 起名用：书名与篇的量词（篇／章） */
    public interface Names {
        String title(String bookId);

        String unit(String bookId);
    }

    public final String id;
    public final String name;
    public final int times;
    public final Order order;
    private final List<Item> items;
    /** 与 items 一一对应的建表时累计遍数 */
    private final int[] base;

    private Playlist(String id, String name, List<Item> items, int times, Order order, int[] base) {
        this.id = id;
        this.name = name;
        this.items = items;
        this.times = times;
        this.order = order;
        this.base = base;
    }

    /** 参数不合法返回 null。重复的篇只留第一次出现的位置 */
    public static Playlist create(String id, Names names, List<Item> items,
                                  int times, Order order, Totals totals) {
        if (id == null || names == null || order == null || totals == null) return null;
        List<Item> list = distinct(items);
        if (list == null || times < 1 || times > MAX_TIMES) return null;
        int[] base = new int[list.size()];
        for (int i = 0; i < base.length; i++) {
            base[i] = totals.total(list.get(i).bookId, list.get(i).chapter);
        }
        return new Playlist(id, autoName(names, list, times), list, times, order, base);
    }

    private static List<Item> distinct(List<Item> items) {
        if (items == null || items.isEmpty() || items.size() > MAX_ITEMS) return null;
        for (Item it : items) {
            if (it == null || it.bookId == null || it.bookId.isEmpty() || it.chapter < 0) return null;
        }
        return new ArrayList<>(new LinkedHashSet<>(items));
    }

    /** 「《论语》第6、8–20篇＋《大学》第1章 ×20」：同一本书的并在一起，连续的篇写成一段 */
    public static String autoName(Names names, List<Item> items, int times) {
        StringBuilder out = new StringBuilder();
        for (int i = 0; i < items.size(); ) {
            String book = items.get(i).bookId;
            if (out.length() > 0) out.append('＋');
            out.append('《').append(names.title(book)).append("》第");
            boolean firstRun = true;
            while (i < items.size() && items.get(i).bookId.equals(book)) {
                int j = i;
                while (j + 1 < items.size() && items.get(j + 1).bookId.equals(book)
                        && items.get(j + 1).chapter == items.get(j).chapter + 1) j++;
                if (!firstRun) out.append('、');
                firstRun = false;
                out.append(items.get(i).chapter + 1);
                if (j > i) out.append('–').append(items.get(j).chapter + 1);
                i = j + 1;
            }
            out.append(names.unit(book));
        }
        return out.append(" ×").append(times).toString();
    }

    public int size() {
        return items.size();
    }

    /** 列表里第 i 篇 */
    public Item item(int i) {
        return items.get(i);
    }

    /** 列表是否跨了不止一本书 */
    public boolean mixed() {
        for (Item it : items) if (!it.bookId.equals(items.get(0).bookId)) return true;
        return false;
    }

    /** 第 i 篇在本列表里已读几遍（0..times） */
    public int done(int i, Totals totals) {
        Item it = items.get(i);
        int d = totals.total(it.bookId, it.chapter) - base[i];
        return Math.max(0, Math.min(times, d));
    }

    public boolean finished(Totals totals) {
        for (int i = 0; i < size(); i++) if (done(i, totals) < times) return false;
        return true;
    }

    // ---------------- 播放顺序：展开成 size×times 步 ----------------

    public int steps() {
        return size() * times;
    }

    /** 这一步播的是列表里第几篇 */
    public int indexAt(int step) {
        return order == Order.PER_CHAPTER ? step / times : step % size();
    }

    public Item itemAt(int step) {
        return items.get(indexAt(step));
    }

    /** 这一步是该篇的第几遍（0 起） */
    private int passAt(int step) {
        return order == Order.PER_CHAPTER ? step % times : step / size();
    }

    private boolean stepDone(int step, Totals totals) {
        return done(indexAt(step), totals) > passAt(step);
    }

    /**
     * 点第 i 篇的播放钮从哪一步起：该篇第一个没读的那一遍；该篇已读够则从它的第一步起。
     * 没有这一篇返回 -1。
     */
    public int startStep(int i, Totals totals) {
        if (i < 0 || i >= size()) return -1;
        int firstStep = -1;
        for (int s = 0; s < steps(); s++) {
            if (indexAt(s) != i) continue;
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
        JSONArray list = new JSONArray();
        for (Item it : items) list.put(new JSONObject().put("b", it.bookId).put("c", it.chapter));
        return new JSONObject().put("id", id).put("name", name).put("items", list)
                .put("times", times).put("order", order.wire()).put("base", b);
    }

    public static Playlist fromJson(JSONObject o) {
        if (o == null) return null;
        String id = o.optString("id", "");
        int times = o.optInt("times", 0);
        Order order = Order.fromWire(o.optString("order", ""));
        JSONArray b = o.optJSONArray("base");
        List<Item> list = readItems(o);
        if (id.isEmpty() || order == null || b == null || list == null) return null;
        if (times < 1 || times > MAX_TIMES || b.length() != list.size()) return null;
        int[] base = new int[b.length()];
        for (int i = 0; i < base.length; i++) base[i] = b.optInt(i, 0);
        return new Playlist(id, o.optString("name", ""), list, times, order, base);
    }

    /** v1.51.0 存的是一本书的起止篇（bookId/first/last），读成同样的篇目表；base 本就按篇对齐 */
    private static List<Item> readItems(JSONObject o) {
        List<Item> list = new ArrayList<>();
        JSONArray a = o.optJSONArray("items");
        if (a != null) {
            for (int i = 0; i < a.length(); i++) {
                JSONObject it = a.optJSONObject(i);
                if (it == null) return null;
                list.add(new Item(it.optString("b", ""), it.optInt("c", -1)));
            }
        } else {
            String bookId = o.optString("bookId", "");
            int first = o.optInt("first", -1);
            int last = o.optInt("last", -1);
            if (first < 0 || last < first || last - first >= MAX_ITEMS) return null;
            for (int c = first; c <= last; c++) list.add(new Item(bookId, c));
        }
        List<Item> clean = distinct(list);
        // 有重复就与 base 对不上了
        return clean != null && clean.size() == list.size() ? clean : null;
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
