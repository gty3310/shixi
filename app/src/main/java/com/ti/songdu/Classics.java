package com.ti.songdu;

import org.json.JSONObject;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;

/**
 * 分章经典（大学、中庸、论语）的曲目与分章账对应关系（纯逻辑，无 Android 依赖）。
 *
 * 这三本书的遍数以分章账为准：首页、篇目页、群消息都读它。大学、中庸一条音频是整本，
 * 听完一遍＝每节各一遍；论语一条音频是一篇。
 */
public final class Classics {

    public static final class Ref {
        public final String bookId;
        /** 这条音频对应的篇序；-1＝整本 */
        public final int chapter;
        public final int chapterCount;

        Ref(String bookId, int chapter, int chapterCount) {
            this.bookId = bookId;
            this.chapter = chapter;
            this.chapterCount = chapterCount;
        }
    }

    public static Ref of(String trackId) {
        if (trackId == null) return null;
        if ("preset-daxue-full".equals(trackId)) return whole("daxue");
        if ("preset-zhongyong-full".equals(trackId)) return whole("zhongyong");
        if (trackId.startsWith("preset-lunyu-")) {
            try {
                int n = Integer.parseInt(trackId.substring("preset-lunyu-".length()));
                if (n >= 1 && n <= 20) return new Ref("lunyu", n - 1, 20);
            } catch (Exception ignored) {
            }
        }
        return null;
    }

    public static Ref whole(String bookId) {
        if ("daxue".equals(bookId)) return new Ref(bookId, -1, 12);
        if ("zhongyong".equals(bookId)) return new Ref(bookId, -1, 24);
        return null;
    }

    /** 分章账某书某篇某日的现数 */
    public interface Ledger {
        int on(String bookId, int chapter, LocalDate day);
    }

    public static final class Top {
        public final String bookId;
        public final int chapter;
        public final LocalDate day;
        public final int add;

        Top(String bookId, int chapter, LocalDate day, int add) {
            this.bookId = bookId;
            this.chapter = chapter;
            this.day = day;
            this.add = add;
        }
    }

    /**
     * 旧账并入分章账要补的数（docs/adr/0001 的迁移口径：同日同篇两账取较大者）。
     * 只补不减，所以两边原来显示过的数都不会变少。调用方只许跑一次，
     * 否则用户后来减掉的遍数会被旧账补回来。
     */
    public static List<Top> missing(JSONObject records, java.util.Map<String, Ref> named,
                                    Ledger ledger) {
        List<Top> out = new ArrayList<>();
        // 同一天两条音频指向同一篇时取大的，不相加
        java.util.Map<String, Integer> pending = new java.util.HashMap<>();
        for (Iterator<String> days = records.keys(); days.hasNext(); ) {
            String key = days.next();
            JSONObject d = records.optJSONObject(key);
            LocalDate day;
            try {
                day = LocalDate.parse(key);
            } catch (Exception e) {
                continue;
            }
            if (d == null) continue;
            for (Iterator<String> ids = d.keys(); ids.hasNext(); ) {
                String id = ids.next();
                Ref r = named.containsKey(id) ? named.get(id) : of(id);
                JSONObject e = d.optJSONObject(id);
                if (r == null || e == null) continue;
                int count = e.optInt("count", 0);
                int from = r.chapter < 0 ? 0 : r.chapter;
                int to = r.chapter < 0 ? r.chapterCount - 1 : r.chapter;
                for (int c = from; c <= to; c++) {
                    String slot = r.bookId + "|" + c + "|" + key;
                    int have = ledger.on(r.bookId, c, day) + pending.getOrDefault(slot, 0);
                    int add = count - have;
                    if (add > 0) {
                        out.add(new Top(r.bookId, c, day, add));
                        pending.put(slot, pending.getOrDefault(slot, 0) + add);
                    }
                }
            }
        }
        return out;
    }

    /** 整本遍数的写法：与首页同一折算，整数不带「.0」 */
    public static String wholeText(int sum, int chapterCount) {
        String s = BookCountFormat.wholeBook(sum, chapterCount);
        return s.endsWith(".0") ? s.substring(0, s.length() - 2) : s;
    }

    private Classics() {
    }
}
