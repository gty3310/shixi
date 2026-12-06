package com.ti.songdu;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * 今日一句：每天挑哪一句（纯逻辑、无 Android 依赖，桌面 harness 直驱）。
 *
 * 规则（用户 2026-12-06 口述）：
 *  1. 没有笔记 → 从精选名句里挑（正在读的那本书优先；那本没有精选再用全部精选）。
 *  2. 有笔记 → 先把笔记按写下的先后轮一遍。
 *  3. 笔记轮完一遍后 → 一天笔记、一天精选，交替。
 *  4. 同一天固定同一句：当天已挑过且那一条还在，就原样返回，不前进任何游标。
 * 游标只前进、取模循环；新加的笔记排在末尾，自然会轮到。
 * 状态 State 由 Android 侧原样存取（daily_prefs），本类不碰存储。
 */
public final class DailyPicker {

    public static final String NOTE = "note";
    public static final String CURATED = "curated";

    public static final class State {
        public String date;          // 上次挑选的日期（yyyy-MM-dd）
        public String kind;          // 上次挑出的来源
        public String key;           // 上次挑出的条目键（笔记键 bookId|sentId，或精选 id）
        public int noteCursor;       // 笔记游标（累计前进次数）
        public boolean noteRoundDone;// 笔记是否已完整轮过一遍
        public final Map<String, Integer> poolCursor = new HashMap<>(); // 精选：每个池一个游标
    }

    public static final class Pick {
        public final String kind, key;
        Pick(String kind, String key) { this.kind = kind; this.key = key; }
    }

    private DailyPicker() {}

    /**
     * @param today        今天日期串
     * @param noteKeys     笔记键，按写下先后升序
     * @param poolId       精选池标识（正在读的书 id；无则 "all"）
     * @param pool         该池里的精选 id（有序）；为空时退到 allCurated
     * @param allCurated   全部精选 id（有序）
     * @return 今日一句；笔记与精选都为空时返回 null（不改状态）
     */
    public static Pick pick(State st, String today, List<String> noteKeys,
                            String poolId, List<String> pool, List<String> allCurated) {
        boolean hasNotes = noteKeys != null && !noteKeys.isEmpty();
        List<String> cur = pool != null && !pool.isEmpty() ? pool : allCurated;
        String curId = pool != null && !pool.isEmpty() ? poolId : "all";
        boolean hasCurated = cur != null && !cur.isEmpty();

        // 规则 4：同日同句
        if (today.equals(st.date) && st.key != null) {
            if (NOTE.equals(st.kind) && hasNotes && noteKeys.contains(st.key)) return new Pick(st.kind, st.key);
            if (CURATED.equals(st.kind) && allCurated != null && allCurated.contains(st.key)) return new Pick(st.kind, st.key);
        }
        if (!hasNotes && !hasCurated) return null;

        String kind;
        if (!hasNotes) kind = CURATED;
        else if (!hasCurated) kind = NOTE;
        else if (!st.noteRoundDone) kind = NOTE;
        else kind = NOTE.equals(st.kind) ? CURATED : NOTE; // 规则 3：与上一次交替

        String key;
        if (NOTE.equals(kind)) {
            key = noteKeys.get(Math.floorMod(st.noteCursor, noteKeys.size()));
            st.noteCursor++;
            if (st.noteCursor >= noteKeys.size()) st.noteRoundDone = true;
        } else {
            int c = st.poolCursor.containsKey(curId) ? st.poolCursor.get(curId) : 0;
            key = cur.get(Math.floorMod(c, cur.size()));
            st.poolCursor.put(curId, c + 1);
        }
        st.date = today;
        st.kind = kind;
        st.key = key;
        return new Pick(kind, key);
    }
}
