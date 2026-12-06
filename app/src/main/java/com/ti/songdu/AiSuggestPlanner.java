package com.ti.songdu;

import org.json.JSONArray;
import org.json.JSONObject;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.TreeMap;

/**
 * 在线建议通道的纯逻辑层（v1.43.0，harness 直驱）：组请求与解响应，
 * 与函数侧 contract.ts 的建议合同（kind="suggest"）是同一份合同的两半。
 *
 * 隐私门就收在本类：buildRequestJson 的 includeChat 是唯一的门——
 * false 时 recentTexts 参数根本不被读取，请求体里不会出现 userTexts
 * 字段，聊天原文一字不外发；true 时才把近几天已落账原文附上（上限
 * 由调用方截断、函数侧再钳一遍）。阅读摘要（近 14 天 ops）不分开关
 * 都会发：那是「读了哪篇几遍」的结构化事实，不含原话。
 *
 * 解响应纪律与记账通道一致：ok:false、缺字段、超长、重复一律整单
 * 作废返回空表，调用方回落本地规律引擎，绝不硬凑。
 */
public final class AiSuggestPlanner {

    public static final int SUMMARY_DAYS = 14;
    public static final int MAX_TEXTS = 12;
    public static final int UTTERANCE_MAX = 80;
    public static final int SUGGESTIONS_MAX = 3;

    /** 近 14 天阅读摘要：log 按日归组，篇名从目录取，整本 chapter 为 null。 */
    public static JSONArray buildReading(List<AiSuggestionEngine.OpEntry> log,
                                         AiPassPlanner.Catalog catalog, LocalDate today) {
        JSONArray days = new JSONArray();
        if (log == null || catalog == null) return days;
        LocalDate from = today.minusDays(SUMMARY_DAYS - 1);
        TreeMap<LocalDate, List<AiSuggestionEngine.OpEntry>> byDay = new TreeMap<>();
        for (AiSuggestionEngine.OpEntry o : log) {
            if (o.date.isBefore(from) || o.date.isAfter(today)) continue;
            byDay.computeIfAbsent(o.date, k -> new ArrayList<>()).add(o);
        }
        try {
            for (java.util.Map.Entry<LocalDate, List<AiSuggestionEngine.OpEntry>> e
                    : byDay.entrySet()) {
                JSONObject day = new JSONObject();
                day.put("date", e.getKey().toString());
                JSONArray items = new JSONArray();
                for (AiSuggestionEngine.OpEntry o : e.getValue()) {
                    AiPassPlanner.Book b = catalog.find(o.bookId);
                    if (b == null) continue;
                    JSONObject it = new JSONObject();
                    it.put("book", b.title);
                    it.put("scope", o.bookScope ? "book" : "chapter");
                    if (o.bookScope) {
                        it.put("chapter", JSONObject.NULL);
                    } else {
                        String ct = o.chapterIndex >= 0 && o.chapterIndex < b.chapterTitles.size()
                                ? b.chapterTitles.get(o.chapterIndex) : null;
                        if (ct == null) continue;
                        it.put("chapter", ct);
                    }
                    it.put("mode", o.mode);
                    it.put("value", o.value);
                    items.put(it);
                }
                if (items.length() > 0) {
                    day.put("items", items);
                    days.put(day);
                }
            }
        } catch (Exception ignored) {
            return new JSONArray();
        }
        return days;
    }

    /**
     * 组建议请求。includeChat=false 时 recentTexts 不被读取（隐私门，
     * harness 以哨兵原文断言）；true 时取最近 MAX_TEXTS 条附上。
     * log 为空（无阅读摘要可发）返回 null，调用方直接走本地。
     */
    public static String buildRequestJson(List<AiSuggestionEngine.OpEntry> log,
                                          AiPassPlanner.Catalog catalog, LocalDate today,
                                          boolean includeChat, List<String> recentTexts) {
        JSONArray reading = buildReading(log, catalog, today);
        if (reading.length() == 0) return null;
        try {
            JSONObject root = new JSONObject();
            root.put("kind", "suggest");
            root.put("today", today.toString());
            root.put("reading", reading);
            if (includeChat && recentTexts != null && !recentTexts.isEmpty()) {
                JSONArray texts = new JSONArray();
                int from = Math.max(0, recentTexts.size() - MAX_TEXTS);
                for (int i = from; i < recentTexts.size(); i++) {
                    String t = recentTexts.get(i);
                    if (t != null && !t.trim().isEmpty()) texts.put(t);
                }
                if (texts.length() > 0) root.put("userTexts", texts);
            }
            return root.toString();
        } catch (Exception e) {
            return null;
        }
    }

    /** 解建议响应：合规返回至多 3 条 utterance，其余情形一律空表。 */
    public static List<String> parseResponse(String responseJson) {
        List<String> out = new ArrayList<>();
        if (responseJson == null) return out;
        final JSONObject root;
        try {
            root = new JSONObject(responseJson);
        } catch (Exception e) {
            return out;
        }
        if (!root.optBoolean("ok", false)) return out;
        if (!"suggest".equals(root.optString("kind", ""))) return out;
        JSONArray arr = root.optJSONArray("suggestions");
        if (arr == null) return out;
        for (int i = 0; i < arr.length(); i++) {
            JSONObject o = arr.optJSONObject(i);
            if (o == null) return new ArrayList<>();
            String u = o.optString("utterance", "").trim();
            if (u.isEmpty() || u.length() > UTTERANCE_MAX) return new ArrayList<>();
            if (!out.contains(u)) out.add(u);
            if (out.size() > SUGGESTIONS_MAX) return new ArrayList<>();
        }
        return out;
    }

    private AiSuggestPlanner() {
    }
}
