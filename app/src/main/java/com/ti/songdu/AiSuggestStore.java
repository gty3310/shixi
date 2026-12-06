package com.ti.songdu;

import android.content.Context;
import android.content.SharedPreferences;

import org.json.JSONArray;
import org.json.JSONObject;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.Iterator;
import java.util.List;
import java.util.Map;

/**
 * 建议消息的本机存储（v1.43.0，DESIGN.md §2A 存储口径）：全部只存本机
 * reader_prefs、不上云，ops 日志与已落账原文各留 90 天滚动删。
 *
 * 红线自查（仓库 AGENTS.md 红线一）：ops 日志不是计数存储——任何统计
 * 都不读它，统计仍只从账本派生；日志是落账成功后的事实回执留存，
 * 删光只影响建议质量，账一分不少。落账仍只经 PassCounter，本类只在
 * 面板拿到落账回执后被调用，不构成平行写账路径。
 *
 * 内容五样，与设置里「一键清空」对齐：ops 日志、已落账原文、模板库
 * （含篇组绑定句）、模式状态与已展示记录、建议缓存。隐私开关
 * （在线预测是否带聊天记录）也存这里，默认关。
 */
public final class AiSuggestStore {

    static final String KEY_OPS_LOG = "aiSuggestOpsLog";
    static final String KEY_ORIGINALS = "aiSuggestOriginals";
    static final String KEY_TEMPLATES = "aiSuggestTemplates";
    static final String KEY_BOUND = "aiSuggestBound";
    static final String KEY_STATES = "aiSuggestStates";
    static final String KEY_SHOWN = "aiSuggestShown";
    static final String KEY_CACHE = "aiSuggestCache";
    static final String KEY_USE_CHAT = "aiSuggestUseChat";
    static final String KEY_BADGE_SEEN = "aiSuggestBadgeSeen";

    private static final int KEEP_DAYS = 90;

    private static SharedPreferences prefs(Context ctx) {
        return ctx.getSharedPreferences(AiChatPanel.PREF, Context.MODE_PRIVATE);
    }

    private static LocalDate cutoff() {
        return LocalDate.now().minusDays(KEEP_DAYS - 1);
    }

    // ---------------- 隐私开关 ----------------

    /** 在线预测是否带聊天记录：默认关（关时聊天原文一字不外发）。 */
    public static boolean useChat(Context ctx) {
        return prefs(ctx).getBoolean(KEY_USE_CHAT, false);
    }

    public static void setUseChat(Context ctx, boolean on) {
        prefs(ctx).edit().putBoolean(KEY_USE_CHAT, on).apply();
    }

    // ---------------- 落账回执写入 ----------------

    /**
     * 一批 ops 确认落账成功后调用：追加 ops 日志与原文、抽模板、记篇组
     * 绑定句，并把建议缓存标脏（下次打开聊天层重算）。ops 的 batchId
     * 由本类统一盖本次时间戳，调用方传 0 占位即可。
     */
    public static void recordLanding(Context ctx, List<AiSuggestionEngine.OpEntry> ops,
                                     String originalText, AiPassPlanner.Catalog catalog) {
        if (ops == null || ops.isEmpty()) return;
        long batchId = System.currentTimeMillis();
        List<AiSuggestionEngine.OpEntry> stamped = new ArrayList<>();
        for (AiSuggestionEngine.OpEntry o : ops) {
            stamped.add(new AiSuggestionEngine.OpEntry(o.date, o.bookId, o.bookScope,
                    o.chapterIndex, o.mode, o.value, batchId));
        }
        LocalDate cut = cutoff();

        List<AiSuggestionEngine.OpEntry> log = loadLog(ctx);
        log.addAll(stamped);
        log.removeIf(o -> o.date.isBefore(cut));
        saveLog(ctx, log);

        if (originalText != null && !originalText.trim().isEmpty()) {
            List<Original> originals = loadOriginals(ctx);
            originals.add(new Original(LocalDate.now(), originalText, batchId));
            originals.removeIf(o -> o.date.isBefore(cut));
            saveOriginals(ctx, originals);

            AiPhraseTemplate.Library lib = loadLibrary(ctx);
            AiPhraseTemplate.Template t =
                    AiPhraseTemplate.extract(originalText, stamped, catalog);
            if (t != null) {
                boolean merged = false;
                for (AiPhraseTemplate.Template x : lib.templates) {
                    if (x.sig().equals(t.sig())) {
                        x.uses++;
                        if (t.lastUsed != null && (x.lastUsed == null
                                || t.lastUsed.isAfter(x.lastUsed))) {
                            x.lastUsed = t.lastUsed;
                        }
                        merged = true;
                        break;
                    }
                }
                if (!merged) lib.templates.add(t);
            }
            AiSuggestionEngine.DayShape shape = AiSuggestionEngine.batchShapeOf(stamped);
            if (shape != null) {
                lib.bound.put(shape.sig(), originalText);
                Map<String, LocalDate> bd = boundDates(ctx);
                bd.put(shape.sig(), LocalDate.now());
                saveBoundDates(ctx, bd);
            }
            lib.templates.removeIf(x -> x.lastUsed != null && x.lastUsed.isBefore(cut));
            saveLibrary(ctx, lib);
        }
        markCacheDirty(ctx);
    }

    // ---------------- ops 日志 ----------------

    public static List<AiSuggestionEngine.OpEntry> loadLog(Context ctx) {
        List<AiSuggestionEngine.OpEntry> out = new ArrayList<>();
        String raw = prefs(ctx).getString(KEY_OPS_LOG, "");
        if (raw == null || raw.isEmpty()) return out;
        try {
            JSONArray arr = new JSONArray(raw);
            LocalDate cut = cutoff();
            for (int i = 0; i < arr.length(); i++) {
                JSONObject o = arr.optJSONObject(i);
                if (o == null) continue;
                LocalDate d = parseDate(o.optString("d", ""));
                if (d == null || d.isBefore(cut)) continue;
                out.add(new AiSuggestionEngine.OpEntry(d, o.optString("b", ""),
                        o.optBoolean("s", false), o.optInt("c", -1),
                        o.optString("m", "delta"), o.optInt("v", 0), o.optLong("batch", 0)));
            }
        } catch (Exception ignored) {
        }
        return out;
    }

    private static void saveLog(Context ctx, List<AiSuggestionEngine.OpEntry> log) {
        try {
            JSONArray arr = new JSONArray();
            for (AiSuggestionEngine.OpEntry o : log) {
                JSONObject x = new JSONObject();
                x.put("d", o.date.toString());
                x.put("b", o.bookId);
                x.put("s", o.bookScope);
                x.put("c", o.chapterIndex);
                x.put("m", o.mode);
                x.put("v", o.value);
                x.put("batch", o.batchId);
                arr.put(x);
            }
            prefs(ctx).edit().putString(KEY_OPS_LOG, arr.toString()).apply();
        } catch (Exception ignored) {
        }
    }

    // ---------------- 已落账原文 ----------------

    static final class Original {
        final LocalDate date;
        final String text;
        final long batchId;

        Original(LocalDate date, String text, long batchId) {
            this.date = date;
            this.text = text;
            this.batchId = batchId;
        }
    }

    static List<Original> loadOriginals(Context ctx) {
        List<Original> out = new ArrayList<>();
        String raw = prefs(ctx).getString(KEY_ORIGINALS, "");
        if (raw == null || raw.isEmpty()) return out;
        try {
            JSONArray arr = new JSONArray(raw);
            LocalDate cut = cutoff();
            for (int i = 0; i < arr.length(); i++) {
                JSONObject o = arr.optJSONObject(i);
                if (o == null) continue;
                LocalDate d = parseDate(o.optString("d", ""));
                if (d == null || d.isBefore(cut)) continue;
                out.add(new Original(d, o.optString("t", ""), o.optLong("batch", 0)));
            }
        } catch (Exception ignored) {
        }
        return out;
    }

    private static void saveOriginals(Context ctx, List<Original> originals) {
        try {
            JSONArray arr = new JSONArray();
            for (Original o : originals) {
                JSONObject x = new JSONObject();
                x.put("d", o.date.toString());
                x.put("t", o.text);
                x.put("batch", o.batchId);
                arr.put(x);
            }
            prefs(ctx).edit().putString(KEY_ORIGINALS, arr.toString()).apply();
        } catch (Exception ignored) {
        }
    }

    /** 最近 max 条已落账原文（时间升序），给在线建议学说法风格用。 */
    public static List<String> recentOriginalTexts(Context ctx, int max) {
        List<Original> all = loadOriginals(ctx);
        List<String> out = new ArrayList<>();
        int from = Math.max(0, all.size() - max);
        for (int i = from; i < all.size(); i++) out.add(all.get(i).text);
        return out;
    }

    // ---------------- 模板库 ----------------

    public static AiPhraseTemplate.Library loadLibrary(Context ctx) {
        AiPhraseTemplate.Library lib = new AiPhraseTemplate.Library();
        SharedPreferences p = prefs(ctx);
        String raw = p.getString(KEY_TEMPLATES, "");
        if (raw != null && !raw.isEmpty()) {
            try {
                JSONArray arr = new JSONArray(raw);
                for (int i = 0; i < arr.length(); i++) {
                    JSONObject o = arr.optJSONObject(i);
                    if (o == null) continue;
                    AiPhraseTemplate.Template t = new AiPhraseTemplate.Template();
                    t.text = o.optString("text", "");
                    t.bookId = o.optString("bookId", "");
                    t.form = o.optString("form", "");
                    t.numStyle = o.optString("numStyle", "");
                    t.groupStyle = o.optString("groupStyle", "");
                    t.unit = o.optString("unit", "");
                    t.countStyle = o.optString("countStyle", "");
                    t.sourceValue = o.optInt("sourceValue", 0);
                    t.sourceChapter = o.optInt("sourceChapter", -1);
                    t.sourceStart = o.optInt("sourceStart", -1);
                    t.sourceEnd = o.optInt("sourceEnd", -1);
                    t.uses = o.optInt("uses", 1);
                    t.lastUsed = parseDate(o.optString("lastUsed", ""));
                    if (!t.text.isEmpty() && !t.bookId.isEmpty()) lib.templates.add(t);
                }
            } catch (Exception ignored) {
            }
        }
        String rawBound = p.getString(KEY_BOUND, "");
        if (rawBound != null && !rawBound.isEmpty()) {
            try {
                JSONObject o = new JSONObject(rawBound);
                Map<String, LocalDate> dates = boundDates(ctx);
                LocalDate cut = cutoff();
                Iterator<String> keys = o.keys();
                while (keys.hasNext()) {
                    String k = keys.next();
                    LocalDate d = dates.get(k);
                    if (d != null && d.isBefore(cut)) continue;
                    lib.bound.put(k, o.optString(k, ""));
                }
            } catch (Exception ignored) {
            }
        }
        return lib;
    }

    private static void saveLibrary(Context ctx, AiPhraseTemplate.Library lib) {
        try {
            JSONArray arr = new JSONArray();
            for (AiPhraseTemplate.Template t : lib.templates) {
                JSONObject x = new JSONObject();
                x.put("text", t.text);
                x.put("bookId", t.bookId);
                x.put("form", t.form);
                x.put("numStyle", t.numStyle);
                x.put("groupStyle", t.groupStyle);
                x.put("unit", t.unit);
                x.put("countStyle", t.countStyle);
                x.put("sourceValue", t.sourceValue);
                x.put("sourceChapter", t.sourceChapter);
                x.put("sourceStart", t.sourceStart);
                x.put("sourceEnd", t.sourceEnd);
                x.put("uses", t.uses);
                x.put("lastUsed", t.lastUsed == null ? "" : t.lastUsed.toString());
                arr.put(x);
            }
            JSONObject bound = new JSONObject();
            for (Map.Entry<String, String> e : lib.bound.entrySet()) {
                bound.put(e.getKey(), e.getValue());
            }
            prefs(ctx).edit()
                    .putString(KEY_TEMPLATES, arr.toString())
                    .putString(KEY_BOUND, bound.toString())
                    .apply();
        } catch (Exception ignored) {
        }
    }

    // 篇组绑定句的留存日期（与 bound 本体分开存，prune 时对账）
    private static final String KEY_BOUND_DATES = "aiSuggestBoundDates";

    private static Map<String, LocalDate> boundDates(Context ctx) {
        Map<String, LocalDate> out = new HashMap<>();
        String raw = prefs(ctx).getString(KEY_BOUND_DATES, "");
        if (raw == null || raw.isEmpty()) return out;
        try {
            JSONObject o = new JSONObject(raw);
            Iterator<String> keys = o.keys();
            while (keys.hasNext()) {
                String k = keys.next();
                LocalDate d = parseDate(o.optString(k, ""));
                if (d != null) out.put(k, d);
            }
        } catch (Exception ignored) {
        }
        return out;
    }

    private static void saveBoundDates(Context ctx, Map<String, LocalDate> dates) {
        try {
            JSONObject o = new JSONObject();
            for (Map.Entry<String, LocalDate> e : dates.entrySet()) {
                o.put(e.getKey(), e.getValue().toString());
            }
            prefs(ctx).edit().putString(KEY_BOUND_DATES, o.toString()).apply();
        } catch (Exception ignored) {
        }
    }

    // ---------------- 模式状态与已展示记录 ----------------

    public static Map<String, AiSuggestionEngine.PatternState> loadStates(Context ctx) {
        Map<String, AiSuggestionEngine.PatternState> out = new HashMap<>();
        String raw = prefs(ctx).getString(KEY_STATES, "");
        if (raw == null || raw.isEmpty()) return out;
        try {
            JSONObject o = new JSONObject(raw);
            Iterator<String> keys = o.keys();
            while (keys.hasNext()) {
                String k = keys.next();
                JSONObject x = o.optJSONObject(k);
                if (x == null) continue;
                AiSuggestionEngine.PatternState st = new AiSuggestionEngine.PatternState();
                st.misses = x.optInt("misses", 0);
                st.lastMissDate = parseDate(x.optString("lastMiss", ""));
                st.cooldownUntil = parseDate(x.optString("cooldown", ""));
                out.put(k, st);
            }
        } catch (Exception ignored) {
        }
        return out;
    }

    public static void saveStates(Context ctx, Map<String, AiSuggestionEngine.PatternState> states) {
        try {
            JSONObject o = new JSONObject();
            for (Map.Entry<String, AiSuggestionEngine.PatternState> e : states.entrySet()) {
                JSONObject x = new JSONObject();
                x.put("misses", e.getValue().misses);
                x.put("lastMiss", e.getValue().lastMissDate == null ? "" : e.getValue().lastMissDate.toString());
                x.put("cooldown", e.getValue().cooldownUntil == null ? "" : e.getValue().cooldownUntil.toString());
                o.put(e.getKey(), x);
            }
            prefs(ctx).edit().putString(KEY_STATES, o.toString()).apply();
        } catch (Exception ignored) {
        }
    }

    public static List<AiSuggestionEngine.ShownRecord> loadShown(Context ctx) {
        List<AiSuggestionEngine.ShownRecord> out = new ArrayList<>();
        String raw = prefs(ctx).getString(KEY_SHOWN, "");
        if (raw == null || raw.isEmpty()) return out;
        try {
            JSONArray arr = new JSONArray(raw);
            for (int i = 0; i < arr.length(); i++) {
                JSONObject o = arr.optJSONObject(i);
                if (o == null) continue;
                LocalDate d = parseDate(o.optString("d", ""));
                if (d == null) continue;
                AiSuggestionEngine.ShownRecord r = new AiSuggestionEngine.ShownRecord(
                        d, o.optString("p", ""), o.optString("pred", ""));
                r.settled = o.optBoolean("settled", false);
                out.add(r);
            }
        } catch (Exception ignored) {
        }
        return out;
    }

    public static void saveShown(Context ctx, List<AiSuggestionEngine.ShownRecord> shown) {
        try {
            JSONArray arr = new JSONArray();
            // 只留近 30 天的记录，结算完的历史不必长存
            LocalDate cut = LocalDate.now().minusDays(30);
            for (AiSuggestionEngine.ShownRecord r : shown) {
                if (r.date.isBefore(cut)) continue;
                JSONObject x = new JSONObject();
                x.put("d", r.date.toString());
                x.put("p", r.patternSig);
                x.put("pred", r.predictedSig);
                x.put("settled", r.settled);
                arr.put(x);
            }
            prefs(ctx).edit().putString(KEY_SHOWN, arr.toString()).apply();
        } catch (Exception ignored) {
        }
    }

    // ---------------- 建议缓存 ----------------

    public static final class CacheItem {
        public String text;
        public String patternSig;    // 本地建议才有；在线建议为 null
        public String predictedSig;  // 本地建议才有
        public String source;        // local / online
    }

    public static final class Cache {
        public LocalDate date;
        public boolean dirty;
        public final List<CacheItem> items = new ArrayList<>();
    }

    public static Cache loadCache(Context ctx) {
        String raw = prefs(ctx).getString(KEY_CACHE, "");
        if (raw == null || raw.isEmpty()) return null;
        try {
            JSONObject o = new JSONObject(raw);
            Cache c = new Cache();
            c.date = parseDate(o.optString("date", ""));
            if (c.date == null) return null;
            c.dirty = o.optBoolean("dirty", true);
            JSONArray arr = o.optJSONArray("items");
            if (arr != null) {
                for (int i = 0; i < arr.length(); i++) {
                    JSONObject x = arr.optJSONObject(i);
                    if (x == null) continue;
                    CacheItem it = new CacheItem();
                    it.text = x.optString("text", "");
                    it.patternSig = x.isNull("patternSig") ? null : x.optString("patternSig", null);
                    it.predictedSig = x.isNull("predictedSig") ? null : x.optString("predictedSig", null);
                    it.source = x.optString("source", "local");
                    if (!it.text.isEmpty()) c.items.add(it);
                }
            }
            return c;
        } catch (Exception e) {
            return null;
        }
    }

    public static void saveCache(Context ctx, Cache c) {
        try {
            JSONObject o = new JSONObject();
            o.put("date", c.date == null ? "" : c.date.toString());
            o.put("dirty", c.dirty);
            JSONArray arr = new JSONArray();
            for (CacheItem it : c.items) {
                JSONObject x = new JSONObject();
                x.put("text", it.text);
                x.put("patternSig", it.patternSig == null ? JSONObject.NULL : it.patternSig);
                x.put("predictedSig", it.predictedSig == null ? JSONObject.NULL : it.predictedSig);
                x.put("source", it.source);
                arr.put(x);
            }
            o.put("items", arr);
            prefs(ctx).edit().putString(KEY_CACHE, o.toString()).apply();
        } catch (Exception ignored) {
        }
    }

    public static void markCacheDirty(Context ctx) {
        Cache c = loadCache(ctx);
        if (c == null) return;
        c.dirty = true;
        saveCache(ctx, c);
    }

    // ---------------- 角标已看日期（v1.45.0） ----------------

    /** 悬浮钮角标「已看」日期：打开聊天层即记今天，角标当天不再显。 */
    public static LocalDate badgeSeenDate(Context ctx) {
        return parseDate(prefs(ctx).getString(KEY_BADGE_SEEN, ""));
    }

    public static void markBadgeSeen(Context ctx, LocalDate date) {
        prefs(ctx).edit().putString(KEY_BADGE_SEEN,
                date == null ? "" : date.toString()).apply();
    }

    // ---------------- 一键清空（建议侧五样里的四样＋状态） ----------------

    public static void clearAll(Context ctx) {
        prefs(ctx).edit()
                .remove(KEY_OPS_LOG).remove(KEY_ORIGINALS).remove(KEY_TEMPLATES)
                .remove(KEY_BOUND).remove(KEY_BOUND_DATES).remove(KEY_STATES)
                .remove(KEY_SHOWN).remove(KEY_CACHE).remove(KEY_BADGE_SEEN)
                .apply();
    }

    private static LocalDate parseDate(String s) {
        if (s == null || s.isEmpty()) return null;
        try {
            return LocalDate.parse(s);
        } catch (Exception e) {
            return null;
        }
    }

    private AiSuggestStore() {
    }
}
